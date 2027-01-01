package com.example.data.local

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

enum class Provenance {
    VERIFIED,
    PRESENTED_UNVERIFIED,
    LORE,
    TRANSCRIPT,
    LEGACY_UNREVIEWED;

    companion object {
        fun parseOrLegacy(raw: String?): Provenance =
            entries.firstOrNull { it.name == raw } ?: LEGACY_UNREVIEWED
    }
}

sealed interface EligibilityDecision {
    data class IncludeAsFact(val allowlistOverride: Boolean = false) : EligibilityDecision
    data object IncludeAsLabeledTranscript : EligibilityDecision
    data class Exclude(val reason: String) : EligibilityDecision
}

data class TruncatedText(
    val text: String,
    val originalChars: Int,
    val shownChars: Int,
    val truncated: Boolean,
)

interface AuditArchiveWriter {
    /**
     * Atomically writes [lines] to [dir]/[fileName] (temp file -> fsync -> atomic rename).
     * Returns `true` ONLY when the renamed archive is durably on disk.
     */
    fun writeCompressedJsonl(dir: File, fileName: String, lines: List<String>): Boolean
}

object AtomicGzipArchiveWriter : AuditArchiveWriter {
    override fun writeCompressedJsonl(dir: File, fileName: String, lines: List<String>): Boolean {
        if (lines.isEmpty()) return true
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) return false
            val target = File(dir, fileName)
            val tmp = File(dir, "$fileName.tmp")
            FileOutputStream(tmp).use { fos ->
                val gzip = GZIPOutputStream(fos)
                val writer = gzip.bufferedWriter(Charsets.UTF_8)
                for (line in lines) {
                    writer.write(line)
                    writer.newLine()
                }
                writer.flush()
                gzip.finish()
                fos.fd.sync()
                writer.close()
            }
            if (!tmp.exists() || tmp.length() == 0L) {
                tmp.delete()
                return false
            }
            if (!verifyGzipLineCount(tmp, lines.size)) {
                tmp.delete()
                return false
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            verifyGzipLineCount(target, lines.size)
        }.getOrElse {
            runCatching { File(dir, "$fileName.tmp").delete() }
            false
        }
    }

    fun verifyGzipLineCount(file: File, expectedLines: Int): Boolean {
        if (!file.exists() || file.length() == 0L) return false
        return runCatching {
            var count = 0
            FileInputStream(file).use { fis ->
                GZIPInputStream(fis).bufferedReader(Charsets.UTF_8).useLines { seq ->
                    for (line in seq) {
                        if (line.isNotEmpty()) count += 1
                    }
                }
            }
            count >= expectedLines
        }.getOrElse { false }
    }
}

object SecurityContextPolicy {
    const val PROMPT_CHAR_BUDGET_CHARS = 12_000
    const val MAX_RETRIEVAL_MANIFEST_ROWS = 5_000
    const val MAX_MEMORY_PROMPT_BODY_CHARS = 600
    const val MAX_DIAGNOSTIC_LOG_ROWS = 100

    /**
     * Legacy-core allowlist defaults OFF (empty). Backed at runtime by
     * EncryptedSettingsManager (`legacy_core_allowlist`) so Darren can grant recall
     * exceptions without relabeling entries `VERIFIED` or recompiling.
     */
    private val legacyCoreAllowlistRef = java.util.concurrent.atomic.AtomicReference<Set<String>>(emptySet())

    val LEGACY_CORE_ALLOWLIST: Set<String>
        get() = legacyCoreAllowlistRef.get()

    fun parseAllowlistCsv(raw: String): Set<String> = raw
        .split(',', '\n', ';', ' ', '\t')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()

    fun setLegacyCoreAllowlist(ids: Set<String>) {
        legacyCoreAllowlistRef.set(ids.map { it.trim() }.filter { it.isNotEmpty() }.toSet())
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun evaluateEligibility(
        id: String,
        provenanceRaw: String?,
        isQuarantined: Boolean,
        legacyCoreAllowlist: Set<String> = LEGACY_CORE_ALLOWLIST,
    ): EligibilityDecision {
        if (isQuarantined) return EligibilityDecision.Exclude("QUARANTINED")
        return when (Provenance.parseOrLegacy(provenanceRaw)) {
            Provenance.VERIFIED -> EligibilityDecision.IncludeAsFact(allowlistOverride = false)
            Provenance.TRANSCRIPT -> EligibilityDecision.IncludeAsLabeledTranscript
            Provenance.LEGACY_UNREVIEWED -> {
                if (id in legacyCoreAllowlist) {
                    EligibilityDecision.IncludeAsFact(allowlistOverride = true)
                } else {
                    EligibilityDecision.Exclude("PROVENANCE_BLOCKED")
                }
            }
            Provenance.PRESENTED_UNVERIFIED,
            Provenance.LORE,
            -> EligibilityDecision.Exclude("PROVENANCE_BLOCKED")
        }
    }

    fun formatWithTruncationMarker(
        id: String,
        body: String,
        maxChars: Int = MAX_MEMORY_PROMPT_BODY_CHARS,
        allowFullBody: Boolean = false,
        readToolName: String = "memory_read",
    ): TruncatedText {
        val original = body.length
        if (allowFullBody || original <= maxChars) {
            return TruncatedText(
                text = body,
                originalChars = original,
                shownChars = original,
                truncated = false,
            )
        }
        val shown = body.take(maxChars)
        val marker = "\n[TRUNCATED id=$id original=$original chars shown=${shown.length} chars — call $readToolName($id) for full text]"
        return TruncatedText(
            text = shown + marker,
            originalChars = original,
            shownChars = shown.length,
            truncated = true,
        )
    }

    fun jsonEscape(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}
