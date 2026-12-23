package com.example.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater

data class PdfPageText(
    val pageNumber: Int,
    val text: String,
)

data class PdfExtractionResult(
    val totalPages: Int,
    val pages: List<PdfPageText>,
    val truncated: Boolean = false,
) {
    val pagesWithText: Int
        get() = pages.count { it.text.isNotBlank() }

    val hasReadableText: Boolean
        get() = pages.any { it.text.length >= MIN_READABLE_CHARS }

    fun formatAsDocumentText(maxChars: Int = Int.MAX_VALUE): String {
        if (pages.isEmpty()) return ""
        val sb = StringBuilder()
        for (page in pages) {
            if (page.text.isBlank()) continue
            val header = if (totalPages > 1) "--- Page ${page.pageNumber} of $totalPages ---\n" else ""
            val section = if (sb.isEmpty()) "$header${page.text}" else "\n\n$header${page.text}"
            if (sb.length + section.length > maxChars) {
                val remaining = maxChars - sb.length
                if (remaining > header.length + 16) {
                    sb.append(section.take(remaining))
                }
                break
            }
            sb.append(section)
        }
        return sb.toString().trim()
    }

    companion object {
        private const val MIN_READABLE_CHARS = 12
    }
}

/**
 * Pure-Kotlin, zero-dependency, file-backed PDF text extractor.
 *
 * Memory-safe for large (up to 100 MB) image-heavy PDFs:
 * - Indexes indirect object byte offsets by streaming through the file without loading the
 *   whole PDF into Java heap.
 * - Never reads or decompresses `/Subtype /Image` streams.
 * - Supports classic and `/ObjStm` compressed objects, `/FlateDecode`, `/ASCII85Decode`, and
 *   `/ASCIIHexDecode` filter pipelines, `/ToUnicode` CMaps (`bfchar`/`bfrange`), Form XObjects,
 *   and WinAnsi fallback decoding.
 */
object PdfTextExtractor {

    private const val MAX_STREAM_DECOMPRESSED_BYTES = 4 * 1024 * 1024 // 4 MiB per content/CMap stream
    private const val MAX_SCAN_FILE_BYTES = 128L * 1024L * 1024L
    private const val MAX_INDEXED_OBJECTS = 200_000
    private const val MAX_XOBJECT_DEPTH = 4
    private const val SCAN_CHUNK_SIZE = 64 * 1024

    fun extractPages(
        file: File,
        startPage: Int = 1,
        endPage: Int = Int.MAX_VALUE,
        maxTotalChars: Int = 250_000,
    ): PdfExtractionResult {
        if (!file.exists() || !file.isFile || file.length() <= 0L || file.length() > MAX_SCAN_FILE_BYTES) {
            return PdfExtractionResult(totalPages = 0, pages = emptyList())
        }
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val doc = PdfDocumentIndex(raf)
                doc.buildIndex()
                val pageObjNums = doc.collectPageObjectNumbers()
                val totalPages = pageObjNums.size
                if (totalPages == 0) {
                    return@use PdfExtractionResult(totalPages = 0, pages = emptyList())
                }
                val fromIdx = (startPage - 1).coerceIn(0, totalPages - 1)
                val toIdx = (endPage - 1).coerceIn(fromIdx, totalPages - 1)
                val results = mutableListOf<PdfPageText>()
                var accumulatedChars = 0
                var truncated = false
                for (i in fromIdx..toIdx) {
                    if (accumulatedChars >= maxTotalChars) {
                        truncated = true
                        break
                    }
                    val remaining = maxTotalChars - accumulatedChars
                    val rawText = doc.extractPageText(pageObjNums[i], remaining)
                    val cleaned = normalizeExtractedText(rawText)
                    if (cleaned.length >= remaining && remaining > 0) {
                        truncated = true
                    }
                    accumulatedChars += cleaned.length
                    results += PdfPageText(pageNumber = i + 1, text = cleaned)
                }
                PdfExtractionResult(totalPages = totalPages, pages = results, truncated = truncated)
            }
        }.getOrElse {
            PdfExtractionResult(totalPages = 0, pages = emptyList())
        }
    }

    fun extractPageCount(file: File): Int {
        if (!file.exists() || !file.isFile || file.length() <= 0L || file.length() > MAX_SCAN_FILE_BYTES) {
            return 0
        }
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val doc = PdfDocumentIndex(raf)
                doc.buildIndex()
                doc.collectPageObjectNumbers().size
            }
        }.getOrDefault(0)
    }

    private class ObjEntry(
        val objNum: Int,
        val headerText: String,
        val streamOffset: Long = -1L,
        val streamLength: Long = -1L,
    )

    private class FontCMap(
        val byteLengths: IntArray,
        val map: Map<Int, String>,
    ) {
        fun decode(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            val sb = StringBuilder(bytes.size)
            var i = 0
            while (i < bytes.size) {
                var matched: String? = null
                var consumed = 1
                for (len in byteLengths) {
                    if (i + len <= bytes.size) {
                        var code = 0
                        for (k in 0 until len) {
                            code = (code shl 8) or (bytes[i + k].toInt() and 0xFF)
                        }
                        val mapped = map[code]
                        if (mapped != null) {
                            matched = mapped
                            consumed = len
                            break
                        }
                    }
                }
                if (matched != null) {
                    sb.append(matched)
                } else {
                    val b = bytes[i].toInt() and 0xFF
                    if (b in 0x20..0x7E) sb.append(b.toChar())
                    else if (b in 0x80..0xFF) sb.append(decodeWinAnsiByte(b))
                }
                i += consumed
            }
            return sb.toString()
        }
    }

    private class PdfDocumentIndex(private val raf: RandomAccessFile) {
        private val fileLength = raf.length()
        private val objects = HashMap<Int, ObjEntry>(256)
        private val cmapCache = HashMap<Int, FontCMap?>()
        private val parentMap = HashMap<Int, Int>()

        fun buildIndex() {
            scanTopLevelObjects()
            expandObjectStreams()
        }

        private fun scanTopLevelObjects() {
            var pos = 0L
            val buf = ByteArray(SCAN_CHUNK_SIZE)
            var carry = ByteArray(0)
            var carryStartOffset = 0L

            while (pos < fileLength && objects.size < MAX_INDEXED_OBJECTS) {
                raf.seek(pos)
                val read = raf.read(buf)
                if (read <= 0) break

                val combined = if (carry.isEmpty()) {
                    buf.copyOf(read)
                } else {
                    ByteArray(carry.size + read).also {
                        System.arraycopy(carry, 0, it, 0, carry.size)
                        System.arraycopy(buf, 0, it, carry.size, read)
                    }
                }
                val baseOffset = if (carry.isEmpty()) pos else carryStartOffset
                var scanIdx = 0
                var jumpedTo = -1L

                while (scanIdx < combined.size && objects.size < MAX_INDEXED_OBJECTS) {
                    val objHeader = matchObjHeader(combined, scanIdx)
                    if (objHeader == null) {
                        scanIdx++
                        continue
                    }
                    val (objNum, bodyStartInCombined) = objHeader
                    val absBodyStart = baseOffset + bodyStartInCombined
                    val parsed = parseObjectAt(objNum, absBodyStart)
                    if (parsed != null) {
                        objects[objNum] = parsed.first
                        val nextAbs = parsed.second
                        if (nextAbs > baseOffset + combined.size) {
                            jumpedTo = nextAbs
                            break
                        } else {
                            scanIdx = (nextAbs - baseOffset).toInt().coerceAtLeast(scanIdx + 1)
                        }
                    } else {
                        scanIdx = bodyStartInCombined.coerceAtLeast(scanIdx + 1)
                    }
                }

                if (jumpedTo >= 0L) {
                    pos = jumpedTo
                    carry = ByteArray(0)
                    carryStartOffset = pos
                } else {
                    pos += read
                    val tailKeep = minOf(32, combined.size)
                    carry = combined.copyOfRange(combined.size - tailKeep, combined.size)
                    carryStartOffset = baseOffset + (combined.size - tailKeep)
                }
            }
        }

        private fun matchObjHeader(data: ByteArray, start: Int): Pair<Int, Int>? {
            if (start > 0) {
                val prev = data[start - 1].toInt() and 0xFF
                if (prev != '\n'.code && prev != '\r'.code && prev != ' '.code && prev != '\t'.code) {
                    return null
                }
            }
            var i = start
            if (i >= data.size || data[i] !in '0'.code.toByte()..'9'.code.toByte()) return null
            var num = 0L
            while (i < data.size && data[i] in '0'.code.toByte()..'9'.code.toByte()) {
                num = num * 10 + (data[i] - '0'.code.toByte())
                if (num > 10_000_000L) return null
                i++
            }
            if (num <= 0L || i >= data.size || !isPdfWhitespace(data[i])) return null
            while (i < data.size && isPdfWhitespace(data[i])) i++
            if (i >= data.size || data[i] !in '0'.code.toByte()..'9'.code.toByte()) return null
            while (i < data.size && data[i] in '0'.code.toByte()..'9'.code.toByte()) i++
            if (i >= data.size || !isPdfWhitespace(data[i])) return null
            while (i < data.size && isPdfWhitespace(data[i])) i++
            if (i + 3 > data.size) return null
            if (data[i] != 'o'.code.toByte() || data[i + 1] != 'b'.code.toByte() || data[i + 2] != 'j'.code.toByte()) {
                return null
            }
            val after = i + 3
            if (after < data.size) {
                val ch = data[after].toInt() and 0xFF
                if (!isPdfWhitespace(data[after]) && ch != '<'.code && ch != '['.code && ch != '/'.code && ch != '('.code) {
                    return null
                }
            }
            return num.toInt() to after
        }

        private fun parseObjectAt(objNum: Int, absBodyStart: Long): Pair<ObjEntry, Long>? {
            val headerProbeLen = minOf(16 * 1024L, fileLength - absBodyStart).toInt()
            if (headerProbeLen <= 0) return null
            val probe = ByteArray(headerProbeLen)
            raf.seek(absBodyStart)
            val actuallyRead = raf.read(probe)
            if (actuallyRead <= 0) return null
            val probeStr = String(probe, 0, actuallyRead, StandardCharsets.ISO_8859_1)

            val endObjIdx = findKeywordIndex(probeStr, "endobj")
            val streamIdx = findKeywordIndex(probeStr, "stream")

            if (streamIdx >= 0 && (endObjIdx < 0 || streamIdx < endObjIdx)) {
                val headerText = probeStr.substring(0, streamIdx).trim()
                var sOffset = streamIdx + 6
                if (sOffset < actuallyRead && probe[sOffset] == '\r'.code.toByte()) sOffset++
                if (sOffset < actuallyRead && probe[sOffset] == '\n'.code.toByte()) sOffset++
                val absStreamStart = absBodyStart + sOffset

                val directLen = extractDirectStreamLength(headerText)
                val (streamLen, nextAbs) = if (directLen != null && directLen >= 0L && absStreamStart + directLen <= fileLength) {
                    val afterStream = absStreamStart + directLen
                    val endPos = findEndObjAfter(afterStream)
                    directLen to endPos
                } else {
                    val endStreamPos = findBytesForward(absStreamStart, ENDSTREAM_BYTES)
                    if (endStreamPos >= absStreamStart) {
                        var len = endStreamPos - absStreamStart
                        if (len > 0 && readSingleByte(endStreamPos - 1) == '\n'.code) len--
                        if (len > 0 && readSingleByte(absStreamStart + len - 1) == '\r'.code) len--
                        val endPos = findEndObjAfter(endStreamPos + ENDSTREAM_BYTES.size)
                        len to endPos
                    } else {
                        return null
                    }
                }
                return ObjEntry(objNum, headerText, absStreamStart, streamLen) to nextAbs
            }

            if (endObjIdx >= 0) {
                val headerText = probeStr.substring(0, endObjIdx).trim()
                return ObjEntry(objNum, headerText) to (absBodyStart + endObjIdx + 6)
            }

            val endObjAbs = findBytesForward(absBodyStart, ENDOBJ_BYTES, maxScanBytes = 256 * 1024L)
            if (endObjAbs > absBodyStart) {
                val len = (endObjAbs - absBodyStart).toInt().coerceAtMost(256 * 1024)
                val bodyBytes = ByteArray(len)
                raf.seek(absBodyStart)
                raf.readFully(bodyBytes)
                return ObjEntry(objNum, String(bodyBytes, StandardCharsets.ISO_8859_1).trim()) to (endObjAbs + 6)
            }
            return null
        }

        private fun readSingleByte(offset: Long): Int {
            if (offset < 0 || offset >= fileLength) return -1
            raf.seek(offset)
            return raf.read()
        }

        private fun findEndObjAfter(startOffset: Long): Long {
            val found = findBytesForward(startOffset, ENDOBJ_BYTES, maxScanBytes = 256L)
            return if (found >= startOffset) found + ENDOBJ_BYTES.size else startOffset
        }

        private fun findBytesForward(startOffset: Long, needle: ByteArray, maxScanBytes: Long = Long.MAX_VALUE): Long {
            var pos = startOffset
            val endLimit = if (maxScanBytes == Long.MAX_VALUE) fileLength else minOf(fileLength, startOffset + maxScanBytes)
            val buf = ByteArray(SCAN_CHUNK_SIZE)
            val overlap = needle.size - 1
            var prevTail = ByteArray(0)
            while (pos < endLimit) {
                raf.seek(pos)
                val toRead = minOf(buf.size.toLong(), endLimit - pos).toInt()
                val read = raf.read(buf, 0, toRead)
                if (read <= 0) break
                val combined = if (prevTail.isEmpty()) {
                    buf
                } else {
                    ByteArray(prevTail.size + read).also {
                        System.arraycopy(prevTail, 0, it, 0, prevTail.size)
                        System.arraycopy(buf, 0, it, prevTail.size, read)
                    }
                }
                val searchLen = if (prevTail.isEmpty()) read else prevTail.size + read
                val idx = indexOfBytes(combined, searchLen, needle)
                if (idx >= 0) {
                    return (pos - prevTail.size) + idx
                }
                val keep = minOf(overlap, searchLen)
                prevTail = combined.copyOfRange(searchLen - keep, searchLen)
                pos += read
            }
            return -1L
        }

        private fun indexOfBytes(haystack: ByteArray, length: Int, needle: ByteArray): Int {
            val limit = length - needle.size
            if (limit < 0) return -1
            val first = needle[0]
            outer@ for (i in 0..limit) {
                if (haystack[i] != first) continue
                for (j in 1 until needle.size) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }

        private fun expandObjectStreams() {
            val objStms = objects.values.filter {
                it.streamOffset >= 0 && REGEX_TYPE_OBJSTM.containsMatchIn(it.headerText)
            }
            for (stm in objStms) {
                val n = extractIntField(stm.headerText, "N") ?: continue
                val first = extractIntField(stm.headerText, "First") ?: continue
                if (n <= 0 || n > 10_000 || first <= 0) continue
                val decoded = decodeObjectStreamBytes(stm) ?: continue
                if (first >= decoded.size) continue
                val headerPart = String(decoded, 0, first, StandardCharsets.ISO_8859_1)
                val tokens = headerPart.trim().split(REGEX_WHITESPACE).filter { it.isNotEmpty() }
                if (tokens.size < n * 2) continue
                val pairs = mutableListOf<Pair<Int, Int>>()
                for (i in 0 until n) {
                    val oNum = tokens[i * 2].toIntOrNull() ?: continue
                    val relOff = tokens[i * 2 + 1].toIntOrNull() ?: continue
                    pairs += oNum to relOff
                }
                for (i in pairs.indices) {
                    val (oNum, relOff) = pairs[i]
                    val start = first + relOff
                    val end = if (i + 1 < pairs.size) first + pairs[i + 1].second else decoded.size
                    if (start in 0 until end && end <= decoded.size && !objects.containsKey(oNum)) {
                        val body = String(decoded, start, end - start, StandardCharsets.ISO_8859_1).trim()
                        objects[oNum] = ObjEntry(oNum, body)
                    }
                }
            }
        }

        fun collectPageObjectNumbers(): List<Int> {
            val catalog = objects.values.firstOrNull { REGEX_TYPE_CATALOG.containsMatchIn(it.headerText) }
            val pagesRootNum = catalog?.let { extractRefField(it.headerText, "Pages") }
                ?: objects.values.firstOrNull {
                    REGEX_TYPE_PAGES.containsMatchIn(it.headerText) && !it.headerText.contains("/Parent")
                }?.objNum

            if (pagesRootNum != null) {
                val ordered = mutableListOf<Int>()
                val visited = mutableSetOf<Int>()
                collectPagesRecursive(pagesRootNum, ordered, visited)
                if (ordered.isNotEmpty()) return ordered
            }

            return objects.values
                .filter { isPageObject(it.headerText) }
                .sortedBy { it.objNum }
                .map { it.objNum }
        }

        private fun collectPagesRecursive(nodeNum: Int, out: MutableList<Int>, visited: MutableSet<Int>) {
            if (!visited.add(nodeNum)) return
            val entry = objects[nodeNum] ?: return
            val kids = extractRefArrayField(entry.headerText, "Kids")
            if (kids.isNotEmpty()) {
                for (kid in kids) {
                    parentMap[kid] = nodeNum
                    collectPagesRecursive(kid, out, visited)
                }
            } else if (isPageObject(entry.headerText)) {
                out += nodeNum
            }
        }

        fun extractPageText(pageObjNum: Int, maxChars: Int): String {
            val pageEntry = objects[pageObjNum] ?: return ""
            val resourcesDict = resolvePageResources(pageObjNum)
            val fontCmaps = resolveFontCMaps(resourcesDict)
            val xObjects = resolveXObjectRefs(resourcesDict)

            val contentRefs = resolvePageContentRefs(pageEntry.headerText)
            if (contentRefs.isEmpty()) return ""

            val combinedStreams = ByteArrayOutputStream()
            for (ref in contentRefs) {
                val obj = objects[ref] ?: continue
                if (obj.streamOffset < 0) continue
                val bytes = decodeObjectStreamBytes(obj) ?: continue
                if (combinedStreams.size() + bytes.size > MAX_STREAM_DECOMPRESSED_BYTES) {
                    val allow = (MAX_STREAM_DECOMPRESSED_BYTES - combinedStreams.size()).coerceAtLeast(0)
                    if (allow > 0) combinedStreams.write(bytes, 0, allow)
                    break
                }
                combinedStreams.write(bytes)
                combinedStreams.write('\n'.code)
            }
            val streamBytes = combinedStreams.toByteArray()
            if (streamBytes.isEmpty()) return ""

            val out = StringBuilder()
            interpretContentStream(
                data = streamBytes,
                fontCmaps = fontCmaps,
                xObjects = xObjects,
                out = out,
                maxChars = maxChars,
                depth = 0,
            )
            return out.toString()
        }

        private fun resolvePageResources(pageObjNum: Int): String {
            var current: Int? = pageObjNum
            val visited = mutableSetOf<Int>()
            while (current != null && visited.add(current)) {
                val entry = objects[current] ?: break
                val direct = extractDictField(entry.headerText, "Resources")
                if (direct != null) return direct
                val ref = extractRefField(entry.headerText, "Resources")
                if (ref != null) {
                    objects[ref]?.headerText?.let { return it }
                }
                current = extractRefField(entry.headerText, "Parent") ?: parentMap[current]
            }
            return ""
        }

        private fun resolveFontCMaps(resourcesDict: String): Map<String, FontCMap?> {
            if (resourcesDict.isEmpty()) return emptyMap()
            val fontDictText = extractDictField(resourcesDict, "Font")
                ?: extractRefField(resourcesDict, "Font")?.let { objects[it]?.headerText }
                ?: return emptyMap()

            val result = HashMap<String, FontCMap?>()
            for (match in REGEX_NAME_REF_PAIR.findAll(fontDictText)) {
                val fontName = match.groupValues[1]
                val fontObjNum = match.groupValues[2].toIntOrNull() ?: continue
                result[fontName] = getOrLoadFontCMap(fontObjNum)
            }
            return result
        }

        private fun resolveXObjectRefs(resourcesDict: String): Map<String, Int> {
            if (resourcesDict.isEmpty()) return emptyMap()
            val xObjText = extractDictField(resourcesDict, "XObject")
                ?: extractRefField(resourcesDict, "XObject")?.let { objects[it]?.headerText }
                ?: return emptyMap()

            val result = HashMap<String, Int>()
            for (match in REGEX_NAME_REF_PAIR.findAll(xObjText)) {
                val name = match.groupValues[1]
                val objNum = match.groupValues[2].toIntOrNull() ?: continue
                result[name] = objNum
            }
            return result
        }

        private fun getOrLoadFontCMap(fontObjNum: Int): FontCMap? {
            if (cmapCache.containsKey(fontObjNum)) return cmapCache[fontObjNum]
            val fontEntry = objects[fontObjNum]
            if (fontEntry == null) {
                cmapCache[fontObjNum] = null
                return null
            }
            val toUnicodeRef = extractRefField(fontEntry.headerText, "ToUnicode")
            val cmap = if (toUnicodeRef != null) {
                val cmapObj = objects[toUnicodeRef]
                val cmapBytes = cmapObj?.let { decodeObjectStreamBytes(it) }
                cmapBytes?.let { parseToUnicodeCMap(String(it, StandardCharsets.ISO_8859_1)) }
            } else {
                null
            }
            cmapCache[fontObjNum] = cmap
            return cmap
        }

        private fun resolvePageContentRefs(pageHeader: String): List<Int> {
            val arrayRefs = extractRefArrayField(pageHeader, "Contents")
            if (arrayRefs.isNotEmpty()) return arrayRefs
            val single = extractRefField(pageHeader, "Contents")
            return if (single != null) listOf(single) else emptyList()
        }

        private fun decodeObjectStreamBytes(entry: ObjEntry): ByteArray? {
            if (entry.streamOffset < 0 || entry.streamLength <= 0L) return null
            if (REGEX_SUBTYPE_IMAGE.containsMatchIn(entry.headerText)) return null
            if (entry.streamLength > MAX_STREAM_DECOMPRESSED_BYTES * 2L) return null

            val raw = ByteArray(entry.streamLength.toInt())
            raf.seek(entry.streamOffset)
            raf.readFully(raw)

            val filters = extractFilters(entry.headerText)
            var current = raw
            for (filter in filters) {
                current = when (filter) {
                    "ASCII85Decode", "A85" -> decodeAscii85(current) ?: return null
                    "ASCIIHexDecode", "AHx" -> decodeAsciiHex(current)
                    "FlateDecode", "Fl" -> inflateBounded(current, MAX_STREAM_DECOMPRESSED_BYTES) ?: return null
                    else -> return null
                }
            }
            return current
        }

        private fun interpretContentStream(
            data: ByteArray,
            fontCmaps: Map<String, FontCMap?>,
            xObjects: Map<String, Int>,
            out: StringBuilder,
            maxChars: Int,
            depth: Int,
        ) {
            val tokens = tokenizeContentStream(data)
            val operandStack = mutableListOf<PdfToken>()
            var inText = false
            var currentFont: String? = null
            var lastTextY: Double? = null
            var curTmY = 0.0
            var curTmX = 0.0

            fun appendDecodedString(bytes: ByteArray) {
                if (out.length >= maxChars) return
                val cmap = currentFont?.let { fontCmaps[it] }
                val text = cmap?.decode(bytes) ?: decodeWinAnsiBytes(bytes)
                if (text.isNotEmpty()) {
                    out.append(text)
                }
            }

            fun ensureLineBreak(paragraphGap: Boolean = false) {
                if (out.isEmpty() || out.length >= maxChars) return
                if (!out.endsWith("\n")) {
                    out.append('\n')
                }
                if (paragraphGap && !out.endsWith("\n\n")) {
                    out.append('\n')
                }
            }

            for (token in tokens) {
                if (out.length >= maxChars) break
                if (token !is PdfToken.Op) {
                    operandStack += token
                    continue
                }
                when (token.name) {
                    "BT" -> {
                        inText = true
                        curTmX = 0.0
                        curTmY = 0.0
                        lastTextY = null
                    }
                    "ET" -> {
                        inText = false
                        if (out.isNotEmpty() && !out.endsWith("\n") && !out.endsWith(" ")) {
                            out.append('\n')
                        }
                    }
                    "Tf" -> {
                        if (operandStack.size >= 2) {
                            val nameTok = operandStack[operandStack.size - 2]
                            if (nameTok is PdfToken.Name) {
                                currentFont = nameTok.value
                            }
                        }
                    }
                    "Td", "TD" -> {
                        if (inText && operandStack.size >= 2) {
                            val tx = (operandStack[operandStack.size - 2] as? PdfToken.Num)?.value ?: 0.0
                            val ty = (operandStack[operandStack.size - 1] as? PdfToken.Num)?.value ?: 0.0
                            curTmX += tx
                            curTmY += ty
                            val prevY = lastTextY
                            if (prevY != null && kotlin.math.abs(curTmY - prevY) > 2.0) {
                                ensureLineBreak(paragraphGap = kotlin.math.abs(curTmY - prevY) > 24.0)
                            }
                            lastTextY = curTmY
                        }
                    }
                    "Tm" -> {
                        if (inText && operandStack.size >= 6) {
                            val newX = (operandStack[operandStack.size - 2] as? PdfToken.Num)?.value ?: curTmX
                            val newY = (operandStack[operandStack.size - 1] as? PdfToken.Num)?.value ?: curTmY
                            val prevY = lastTextY
                            if (prevY != null && kotlin.math.abs(newY - prevY) > 2.0) {
                                ensureLineBreak(paragraphGap = kotlin.math.abs(newY - prevY) > 24.0)
                            }
                            curTmX = newX
                            curTmY = newY
                            lastTextY = curTmY
                        }
                    }
                    "T*" -> {
                        if (inText) ensureLineBreak()
                    }
                    "Tj" -> {
                        if (inText && operandStack.isNotEmpty()) {
                            val str = operandStack.last() as? PdfToken.Bytes
                            if (str != null) appendDecodedString(str.value)
                        }
                    }
                    "'" -> {
                        if (inText && operandStack.isNotEmpty()) {
                            ensureLineBreak()
                            val str = operandStack.last() as? PdfToken.Bytes
                            if (str != null) appendDecodedString(str.value)
                        }
                    }
                    "\"" -> {
                        if (inText && operandStack.isNotEmpty()) {
                            ensureLineBreak()
                            val str = operandStack.last() as? PdfToken.Bytes
                            if (str != null) appendDecodedString(str.value)
                        }
                    }
                    "TJ" -> {
                        if (inText && operandStack.isNotEmpty()) {
                            val arr = operandStack.last() as? PdfToken.Arr
                            if (arr != null) {
                                for (item in arr.items) {
                                    when (item) {
                                        is PdfToken.Bytes -> appendDecodedString(item.value)
                                        is PdfToken.Num -> {
                                            if (item.value < -180.0 && out.isNotEmpty() && !out.last().isWhitespace()) {
                                                out.append(' ')
                                            }
                                        }
                                        else -> {}
                                    }
                                    if (out.length >= maxChars) break
                                }
                            }
                        }
                    }
                    "Do" -> {
                        if (depth < MAX_XOBJECT_DEPTH && operandStack.isNotEmpty()) {
                            val nameTok = operandStack.last() as? PdfToken.Name
                            val xObjNum = nameTok?.value?.let { xObjects[it] }
                            val xObj = xObjNum?.let { objects[it] }
                            if (xObj != null && REGEX_SUBTYPE_FORM.containsMatchIn(xObj.headerText)) {
                                val formBytes = decodeObjectStreamBytes(xObj)
                                if (formBytes != null && formBytes.isNotEmpty()) {
                                    val formRes = extractDictField(xObj.headerText, "Resources")
                                        ?: extractRefField(xObj.headerText, "Resources")?.let { objects[it]?.headerText }
                                        ?: ""
                                    val mergedFonts = if (formRes.isNotEmpty()) {
                                        fontCmaps + resolveFontCMaps(formRes)
                                    } else {
                                        fontCmaps
                                    }
                                    val mergedXObjs = if (formRes.isNotEmpty()) {
                                        xObjects + resolveXObjectRefs(formRes)
                                    } else {
                                        xObjects
                                    }
                                    interpretContentStream(
                                        data = formBytes,
                                        fontCmaps = mergedFonts,
                                        xObjects = mergedXObjs,
                                        out = out,
                                        maxChars = maxChars,
                                        depth = depth + 1,
                                    )
                                }
                            }
                        }
                    }
                }
                operandStack.clear()
            }
        }
    }

    private sealed class PdfToken {
        class Op(val name: String) : PdfToken()
        class Name(val value: String) : PdfToken()
        class Num(val value: Double) : PdfToken()
        class Bytes(val value: ByteArray) : PdfToken()
        class Arr(val items: List<PdfToken>) : PdfToken()
    }

    private fun tokenizeContentStream(data: ByteArray): List<PdfToken> {
        val tokens = mutableListOf<PdfToken>()
        val len = data.size
        var i = 0

        fun readOne(): PdfToken? {
            while (i < len) {
                val c = data[i].toInt() and 0xFF
                if (isPdfWhitespace(data[i])) {
                    i++
                } else if (c == '%'.code) {
                    while (i < len && data[i] != '\n'.code.toByte() && data[i] != '\r'.code.toByte()) i++
                } else {
                    break
                }
            }
            if (i >= len) return null
            val ch = data[i].toInt() and 0xFF
            return when (ch) {
                '('.code -> PdfToken.Bytes(readLiteralString(data, i).also { i = it.second }.first)
                '<'.code -> {
                    if (i + 1 < len && data[i + 1] == '<'.code.toByte()) {
                        i += 2
                        var depth = 1
                        while (i < len && depth > 0) {
                            if (i + 1 < len && data[i] == '<'.code.toByte() && data[i + 1] == '<'.code.toByte()) {
                                depth++; i += 2
                            } else if (i + 1 < len && data[i] == '>'.code.toByte() && data[i + 1] == '>'.code.toByte()) {
                                depth--; i += 2
                            } else {
                                i++
                            }
                        }
                        PdfToken.Op("__DICT__")
                    } else {
                        val (bytes, nextIdx) = readHexString(data, i)
                        i = nextIdx
                        PdfToken.Bytes(bytes)
                    }
                }
                '['.code -> {
                    i++
                    val items = mutableListOf<PdfToken>()
                    while (i < len) {
                        while (i < len && isPdfWhitespace(data[i])) i++
                        if (i >= len) break
                        if (data[i] == ']'.code.toByte()) {
                            i++
                            break
                        }
                        val sub = readOne() ?: break
                        items += sub
                    }
                    PdfToken.Arr(items)
                }
                ']'.code -> {
                    i++
                    PdfToken.Op("]")
                }
                '/'.code -> {
                    i++
                    val start = i
                    while (i < len && !isPdfDelimiterOrSpace(data[i])) i++
                    PdfToken.Name(String(data, start, i - start, StandardCharsets.ISO_8859_1))
                }
                else -> {
                    val start = i
                    while (i < len && !isPdfDelimiterOrSpace(data[i])) i++
                    val word = String(data, start, i - start, StandardCharsets.ISO_8859_1)
                    val asNum = word.toDoubleOrNull()
                    if (asNum != null) PdfToken.Num(asNum) else PdfToken.Op(word)
                }
            }
        }

        while (i < len) {
            val tok = readOne() ?: break
            tokens += tok
        }
        return tokens
    }

    private fun readLiteralString(data: ByteArray, startIdx: Int): Pair<ByteArray, Int> {
        val out = ByteArrayOutputStream()
        var i = startIdx + 1
        var parenDepth = 1
        while (i < data.size && parenDepth > 0) {
            val b = data[i].toInt() and 0xFF
            when (b) {
                '\\'.code -> {
                    i++
                    if (i >= data.size) break
                    val esc = data[i].toInt() and 0xFF
                    when (esc) {
                        'n'.code -> { out.write('\n'.code); i++ }
                        'r'.code -> { out.write('\r'.code); i++ }
                        't'.code -> { out.write('\t'.code); i++ }
                        'b'.code -> { out.write('\b'.code); i++ }
                        'f'.code -> { out.write(0x0C); i++ }
                        '\r'.code -> {
                            i++
                            if (i < data.size && data[i] == '\n'.code.toByte()) i++
                        }
                        '\n'.code -> i++
                        in '0'.code..'7'.code -> {
                            var oct = esc - '0'.code
                            i++
                            repeat(2) {
                                if (i < data.size) {
                                    val d = data[i].toInt() and 0xFF
                                    if (d in '0'.code..'7'.code) {
                                        oct = (oct shl 3) or (d - '0'.code)
                                        i++
                                    }
                                }
                            }
                            out.write(oct and 0xFF)
                        }
                        else -> { out.write(esc); i++ }
                    }
                }
                '('.code -> {
                    parenDepth++
                    out.write(b)
                    i++
                }
                ')'.code -> {
                    parenDepth--
                    if (parenDepth > 0) out.write(b)
                    i++
                }
                else -> {
                    out.write(b)
                    i++
                }
            }
        }
        return out.toByteArray() to i
    }

    private fun readHexString(data: ByteArray, startIdx: Int): Pair<ByteArray, Int> {
        val out = ByteArrayOutputStream()
        var i = startIdx + 1
        var highNibble = -1
        while (i < data.size) {
            val c = data[i].toInt() and 0xFF
            i++
            if (c == '>'.code) break
            val nib = hexValue(c)
            if (nib < 0) continue
            if (highNibble < 0) {
                highNibble = nib
            } else {
                out.write((highNibble shl 4) or nib)
                highNibble = -1
            }
        }
        if (highNibble >= 0) {
            out.write(highNibble shl 4)
        }
        return out.toByteArray() to i
    }

    private fun parseToUnicodeCMap(cmapText: String): FontCMap? {
        val mapping = HashMap<Int, String>(256)
        val lengths = mutableSetOf<Int>()

        for (block in REGEX_BFCHAR_BLOCK.findAll(cmapText)) {
            for (pair in REGEX_BFCHAR_ENTRY.findAll(block.groupValues[1])) {
                val srcHex = pair.groupValues[1]
                val dstHex = pair.groupValues[2]
                val srcCode = srcHex.toIntOrNull(16) ?: continue
                val dstStr = decodeHexUnicode(dstHex)
                if (dstStr.isNotEmpty() && dstStr != "\u0000") {
                    mapping[srcCode] = dstStr
                    lengths += (srcHex.length + 1) / 2
                }
            }
        }

        for (block in REGEX_BFRANGE_BLOCK.findAll(cmapText)) {
            val body = block.groupValues[1]
            for (entry in REGEX_BFRANGE_SCALAR.findAll(body)) {
                val startHex = entry.groupValues[1]
                val endHex = entry.groupValues[2]
                val dstHex = entry.groupValues[3]
                val start = startHex.toIntOrNull(16) ?: continue
                val end = endHex.toIntOrNull(16) ?: continue
                if (end < start || end - start > 4096) continue
                val dstBytes = hexStringToBytes(dstHex)
                if (dstBytes.isEmpty()) continue
                val srcLen = (startHex.length + 1) / 2
                lengths += srcLen
                val cur = dstBytes.copyOf()
                for (code in start..end) {
                    val str = decodeUtf16BeBytes(cur)
                    if (str.isNotEmpty() && str != "\u0000") {
                        mapping[code] = str
                    }
                    incrementBigEndian(cur)
                }
            }
            for (entry in REGEX_BFRANGE_ARRAY.findAll(body)) {
                val startHex = entry.groupValues[1]
                val endHex = entry.groupValues[2]
                val arrayBody = entry.groupValues[3]
                val start = startHex.toIntOrNull(16) ?: continue
                val end = endHex.toIntOrNull(16) ?: continue
                if (end < start || end - start > 4096) continue
                val srcLen = (startHex.length + 1) / 2
                lengths += srcLen
                val dsts = REGEX_HEX_TOKEN.findAll(arrayBody).map { it.groupValues[1] }.toList()
                for ((idx, dstHex) in dsts.withIndex()) {
                    val code = start + idx
                    if (code > end) break
                    val str = decodeHexUnicode(dstHex)
                    if (str.isNotEmpty() && str != "\u0000") {
                        mapping[code] = str
                    }
                }
            }
        }

        if (mapping.isEmpty()) return null
        val sortedLengths = lengths.filter { it in 1..4 }.sortedDescending().toIntArray()
            .let { if (it.isEmpty()) intArrayOf(2, 1) else it }
        return FontCMap(sortedLengths, mapping)
    }

    private fun decodeHexUnicode(hex: String): String {
        val bytes = hexStringToBytes(hex)
        return decodeUtf16BeBytes(bytes)
    }

    private fun decodeUtf16BeBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return if (bytes.size == 1) {
            val v = bytes[0].toInt() and 0xFF
            if (v == 0) "" else v.toChar().toString()
        } else {
            String(bytes, StandardCharsets.UTF_16BE).replace("\u0000", "")
        }
    }

    private fun incrementBigEndian(bytes: ByteArray) {
        for (i in bytes.size - 1 downTo 0) {
            val next = (bytes[i].toInt() and 0xFF) + 1
            bytes[i] = (next and 0xFF).toByte()
            if (next <= 0xFF) break
        }
    }

    private fun hexStringToBytes(hex: String): ByteArray {
        val clean = hex.filter { hexValue(it.code) >= 0 }
        if (clean.isEmpty()) return ByteArray(0)
        val padded = if (clean.length % 2 == 1) "${clean}0" else clean
        val out = ByteArray(padded.length / 2)
        for (i in out.indices) {
            val hi = hexValue(padded[i * 2].code)
            val lo = hexValue(padded[i * 2 + 1].code)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun decodeAscii85(input: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        var tuple = 0L
        var count = 0
        var i = 0
        while (i < input.size) {
            val c = input[i].toInt() and 0xFF
            i++
            if (c <= ' '.code) continue
            if (c == '~'.code) break
            if (c == 'z'.code && count == 0) {
                out.write(0); out.write(0); out.write(0); out.write(0)
                continue
            }
            if (c < '!'.code || c > 'u'.code) return null
            tuple = tuple * 85L + (c - '!'.code)
            count++
            if (count == 5) {
                out.write(((tuple ushr 24) and 0xFF).toInt())
                out.write(((tuple ushr 16) and 0xFF).toInt())
                out.write(((tuple ushr 8) and 0xFF).toInt())
                out.write((tuple and 0xFF).toInt())
                tuple = 0L
                count = 0
            }
        }
        if (count > 1) {
            val pad = 5 - count
            repeat(pad) { tuple = tuple * 85L + 84L }
            val bytesToEmit = count - 1
            for (b in 0 until bytesToEmit) {
                val shift = 24 - (b * 8)
                out.write(((tuple ushr shift) and 0xFF).toInt())
            }
        }
        return out.toByteArray()
    }

    private fun decodeAsciiHex(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var hi = -1
        for (raw in input) {
            val c = raw.toInt() and 0xFF
            if (c == '>'.code) break
            val nib = hexValue(c)
            if (nib < 0) continue
            if (hi < 0) {
                hi = nib
            } else {
                out.write((hi shl 4) or nib)
                hi = -1
            }
        }
        if (hi >= 0) out.write(hi shl 4)
        return out.toByteArray()
    }

    private fun inflateBounded(input: ByteArray, maxBytes: Int): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    total += n
                    if (total > maxBytes) {
                        out.write(buf, 0, n - (total - maxBytes))
                        break
                    }
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            out.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun extractDirectStreamLength(header: String): Long? {
        val m = REGEX_LENGTH.find(header) ?: return null
        val afterIdx = m.range.last + 1
        val tail = header.substring(afterIdx).trimStart()
        if (REGEX_INDIRECT_TAIL.containsMatchIn(tail)) return null
        return m.groupValues[1].toLongOrNull()
    }

    private fun extractIntField(header: String, name: String): Int? {
        val regex = Regex("/$name\\s+(\\d+)(?!\\s+\\d+\\s+R\\b)")
        return regex.find(header)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun extractRefField(header: String, name: String): Int? {
        val regex = Regex("/$name\\s+(\\d+)\\s+\\d+\\s+R\\b")
        return regex.find(header)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun extractRefArrayField(header: String, name: String): List<Int> {
        val regex = Regex("/$name\\s*\\[([^\\]]*)]")
        val match = regex.find(header) ?: return emptyList()
        return REGEX_OBJ_REF.findAll(match.groupValues[1])
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .toList()
    }

    private fun extractDictField(header: String, name: String): String? {
        val marker = Regex("/$name\\s*<<")
        val m = marker.find(header) ?: return null
        val start = m.range.last - 1
        var i = start + 2
        var depth = 1
        while (i < header.length && depth > 0) {
            if (i + 1 < header.length && header[i] == '<' && header[i + 1] == '<') {
                depth++; i += 2
            } else if (i + 1 < header.length && header[i] == '>' && header[i + 1] == '>') {
                depth--; i += 2
            } else {
                i++
            }
        }
        return if (depth == 0) header.substring(start, i) else null
    }

    private fun extractFilters(header: String): List<String> {
        val arrayMatch = REGEX_FILTER_ARRAY.find(header)
        if (arrayMatch != null) {
            return REGEX_PDF_NAME.findAll(arrayMatch.groupValues[1])
                .map { it.groupValues[1] }
                .toList()
        }
        val singleMatch = REGEX_FILTER_SINGLE.find(header)
        return if (singleMatch != null) listOf(singleMatch.groupValues[1]) else emptyList()
    }

    private fun isPageObject(header: String): Boolean =
        REGEX_TYPE_PAGE_ONLY.containsMatchIn(header)

    private fun findKeywordIndex(text: String, keyword: String): Int {
        var idx = text.indexOf(keyword)
        while (idx >= 0) {
            val beforeOk = idx == 0 || isWordBoundary(text[idx - 1])
            val afterIdx = idx + keyword.length
            val afterOk = afterIdx == text.length || isWordBoundary(text[afterIdx])
            if (beforeOk && afterOk) return idx
            idx = text.indexOf(keyword, idx + 1)
        }
        return -1
    }

    private fun isWordBoundary(ch: Char): Boolean =
        ch.isWhitespace() || ch == '>' || ch == '<' || ch == ']' || ch == '[' || ch == ')' || ch == '(' || ch == '/'

    private fun isPdfWhitespace(b: Byte): Boolean =
        when (b.toInt() and 0xFF) {
            0x00, 0x09, 0x0A, 0x0C, 0x0D, 0x20 -> true
            else -> false
        }

    private fun isPdfDelimiterOrSpace(b: Byte): Boolean =
        isPdfWhitespace(b) || when (b.toInt() and 0xFF) {
            '('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '{'.code, '}'.code, '/'.code, '%'.code -> true
            else -> false
        }

    private fun hexValue(c: Int): Int = when (c) {
        in '0'.code..'9'.code -> c - '0'.code
        in 'a'.code..'f'.code -> c - 'a'.code + 10
        in 'A'.code..'F'.code -> c - 'A'.code + 10
        else -> -1
    }

    private fun decodeWinAnsiBytes(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size)
        for (raw in bytes) {
            val b = raw.toInt() and 0xFF
            if (b == 0) continue
            sb.append(decodeWinAnsiByte(b))
        }
        return sb.toString()
    }

    private fun decodeWinAnsiByte(b: Int): Char = when (b) {
        0x80 -> '€'
        0x82 -> '‚'
        0x83 -> 'ƒ'
        0x84 -> '„'
        0x85 -> '…'
        0x86 -> '†'
        0x87 -> '‡'
        0x88 -> 'ˆ'
        0x89 -> '‰'
        0x8A -> 'Š'
        0x8B -> '‹'
        0x8C -> 'Œ'
        0x8E -> 'Ž'
        0x91 -> '‘'
        0x92 -> '’'
        0x93 -> '“'
        0x94 -> '”'
        0x95 -> '•'
        0x96 -> '–'
        0x97 -> '—'
        0x98 -> '˜'
        0x99 -> '™'
        0x9A -> 'š'
        0x9B -> '›'
        0x9C -> 'œ'
        0x9E -> 'ž'
        0x9F -> 'Ÿ'
        else -> b.toChar()
    }

    private fun normalizeExtractedText(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace("\u0000", "")
            .replace("\uFB01", "fi")
            .replace("\uFB02", "fl")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(REGEX_SPACES_BEFORE_NL, "\n")
            .replace(REGEX_MULTI_SPACES, " ")
            .replace(REGEX_MULTI_NEWLINES, "\n\n")
            .trim()
    }

    private val ENDSTREAM_BYTES = "endstream".toByteArray(StandardCharsets.ISO_8859_1)
    private val ENDOBJ_BYTES = "endobj".toByteArray(StandardCharsets.ISO_8859_1)

    private val REGEX_TYPE_OBJSTM = Regex("/Type\\s*/ObjStm\\b")
    private val REGEX_TYPE_CATALOG = Regex("/Type\\s*/Catalog\\b")
    private val REGEX_TYPE_PAGES = Regex("/Type\\s*/Pages\\b")
    private val REGEX_TYPE_PAGE_ONLY = Regex("/Type\\s*/Page\\b(?!s)")
    private val REGEX_SUBTYPE_IMAGE = Regex("/Subtype\\s*/Image\\b")
    private val REGEX_SUBTYPE_FORM = Regex("/Subtype\\s*/Form\\b")
    private val REGEX_LENGTH = Regex("/Length\\s+(\\d+)")
    private val REGEX_INDIRECT_TAIL = Regex("^\\d+\\s+R\\b")
    private val REGEX_OBJ_REF = Regex("(\\d+)\\s+\\d+\\s+R\\b")
    private val REGEX_NAME_REF_PAIR = Regex("/([A-Za-z0-9._+-]+)\\s+(\\d+)\\s+\\d+\\s+R\\b")
    private val REGEX_FILTER_ARRAY = Regex("/Filter\\s*\\[([^\\]]+)]")
    private val REGEX_FILTER_SINGLE = Regex("/Filter\\s*/([A-Za-z0-9]+)")
    private val REGEX_PDF_NAME = Regex("/([A-Za-z0-9]+)")
    private val REGEX_WHITESPACE = Regex("\\s+")
    private val REGEX_BFCHAR_BLOCK = Regex("beginbfchar(.*?)endbfchar", RegexOption.DOT_MATCHES_ALL)
    private val REGEX_BFCHAR_ENTRY = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>")
    private val REGEX_BFRANGE_BLOCK = Regex("beginbfrange(.*?)endbfrange", RegexOption.DOT_MATCHES_ALL)
    private val REGEX_BFRANGE_SCALAR = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>")
    private val REGEX_BFRANGE_ARRAY = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>\\s*\\[([^\\]]+)]")
    private val REGEX_HEX_TOKEN = Regex("<([0-9A-Fa-f]+)>")
    private val REGEX_SPACES_BEFORE_NL = Regex("[ \\t]+\\n")
    private val REGEX_MULTI_SPACES = Regex("[ \\t]{2,}")
    private val REGEX_MULTI_NEWLINES = Regex("\\n{3,}")
}
