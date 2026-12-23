package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

@JsonClass(generateAdapter = true)
internal data class StudioSectionPayload(
    val heading: String = "",
    val points: List<String> = emptyList(),
)

@JsonClass(generateAdapter = true)
internal data class StudioResponsePayload(
    val title: String = "",
    val overview: String = "",
    val sections: List<StudioSectionPayload> = emptyList(),
    val takeawaysOrQuestions: List<String> = emptyList(),
    val citedSources: List<String> = emptyList(),
)

enum class NotebookStudioMode(
    val wireName: String,
    val label: String,
    val noteKind: String,
) {
    BRIEFING("briefing", "Briefing Doc", "BRIEFING"),
    STUDY_GUIDE("study_guide", "Study Guide", "STUDY_GUIDE"),
    ACTION_PLAN("action_plan", "Action Plan", "ACTION_PLAN"),
}

data class NotebookSourceInput(
    val id: String,
    val title: String,
    val sourceType: String,
    val content: String,
)

sealed interface NotebookStreamEvent {
    data object Loading : NotebookStreamEvent
    data class Streaming(val text: String) : NotebookStreamEvent
    data class Success(val text: String) : NotebookStreamEvent
    data class Error(val message: String) : NotebookStreamEvent
}

data class NotebookStudioResult(
    val title: String,
    val formattedMarkdown: String,
)

interface GeminiNotebookGateway {
    fun askNotebookStream(
        notebookTitle: String,
        notebookDescription: String,
        sources: List<NotebookSourceInput>,
        question: String,
        existingNotes: List<String> = emptyList(),
    ): Flow<NotebookStreamEvent>

    suspend fun askNotebookOnce(
        notebookTitle: String,
        notebookDescription: String,
        sources: List<NotebookSourceInput>,
        question: String,
        existingNotes: List<String> = emptyList(),
    ): Result<String>

    suspend fun generateStudioGuide(
        notebookTitle: String,
        notebookDescription: String,
        sources: List<NotebookSourceInput>,
        mode: NotebookStudioMode,
    ): Result<NotebookStudioResult>

    /**
     * Fallback audio transcription used ONLY when native provider `input_audio` is rejected
     * or the audio file exceeds the 12 MiB native inline limit (supports up to 18 MiB).
     */
    suspend fun transcribeAudio(
        audioBytes: ByteArray,
        mimeType: String,
    ): Result<String> = Result.failure(
        UnsupportedOperationException("Audio transcription fallback is unavailable.")
    )
}

/**
 * Gemini Notebook gateway powered by Firebase AI Logic (`Firebase.ai`).
 * - Primary model: `gemini-4-hydrogen` with `ThinkingLevel.LOW`.
 * - Automatic transient failover: `gemini-3.5-flash-lite` with `ThinkingLevel.MINIMAL`.
 * - Split timeouts: 25s primary, 35s fallback (total <= 60s).
 * - Never falls back on 400, 401, 403/App Check errors, or CancellationException.
 */
class FirebaseGeminiNotebookGateway : GeminiNotebookGateway {

    private fun createQaModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content {
                text(
                    "You are Gemini Notebook Assistant inside Mama Companion. " +
                        "Answer questions strictly using the provided notebook sources and notes. " +
                        "Always cite sources inline using [Source: <title>]. " +
                        "If the sources do not contain enough evidence to answer, state clearly what is missing without inventing facts."
                )
            },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val primaryQaModel: GenerativeModel by lazy {
        createQaModel(modelName = PRIMARY_MODEL, level = ThinkingLevel.LOW)
    }

    private val fallbackQaModel: GenerativeModel by lazy {
        createQaModel(modelName = FALLBACK_MODEL, level = ThinkingLevel.MINIMAL)
    }

    private val studioSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string(description = "Concise title for the generated notebook guide"),
                "overview" to Schema.string(description = "Clear synthesis grounded strictly in the notebook sources"),
                "sections" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "heading" to Schema.string(description = "Section heading"),
                            "points" to Schema.array(
                                items = Schema.string(),
                                description = "Bullet points with [Source: <title>] citations",
                            ),
                        ),
                    ),
                    description = "Structured breakdown sections",
                ),
                "takeawaysOrQuestions" to Schema.array(
                    items = Schema.string(),
                    description = "Key takeaways, study questions, or concrete next actions depending on mode",
                ),
                "citedSources" to Schema.array(
                    items = Schema.string(),
                    description = "Titles of notebook sources referenced",
                ),
            ),
            optionalProperties = listOf("citedSources"),
        )
    }

    private fun createStudioModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content {
                text(
                    "You synthesize personal research notebooks strictly from provided sources. " +
                        "Return structured JSON matching the schema and cite source titles accurately."
                )
            },
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = studioSchema
                maxOutputTokens = STUDIO_MAX_OUTPUT_TOKENS
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val primaryStudioModel: GenerativeModel by lazy {
        createStudioModel(modelName = PRIMARY_MODEL, level = ThinkingLevel.LOW)
    }

    private val fallbackStudioModel: GenerativeModel by lazy {
        createStudioModel(modelName = FALLBACK_MODEL, level = ThinkingLevel.MINIMAL)
    }

    private fun createTranscriptionModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content {
                text(
                    "You are an accurate speech-to-text transcriber. " +
                        "Transcribe the spoken words in the provided audio faithfully with natural punctuation. " +
                        "Preserve the speaker's language. Return ONLY the verbatim transcript without quotes, timestamps, or commentary. " +
                        "If there is no discernible speech, briefly describe the audio content in one sentence."
                )
            },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val fastTranscriberModel: GenerativeModel by lazy {
        createTranscriptionModel(modelName = FALLBACK_MODEL, level = ThinkingLevel.MINIMAL)
    }

    private val backupTranscriberModel: GenerativeModel by lazy {
        createTranscriptionModel(modelName = PRIMARY_MODEL, level = ThinkingLevel.LOW)
    }

    override suspend fun transcribeAudio(
        audioBytes: ByteArray,
        mimeType: String,
    ): Result<String> {
        if (audioBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Audio payload is empty."))
        }
        if (audioBytes.size > MAX_TRANSCRIPTION_INLINE_BYTES) {
            return Result.failure(
                IllegalArgumentException("Audio exceeds the 18 MB transcription fallback limit.")
            )
        }
        val normalizedMime = mimeType.trim()
            .takeIf { it.startsWith("audio/", ignoreCase = true) }
            ?: "audio/mpeg"
        val audioContent = content("user") {
            inlineData(audioBytes, normalizedMime)
            text("Transcribe the spoken words in this audio recording.")
        }
        return try {
            val transcript = runWithFallback(fastTranscriberModel, backupTranscriberModel) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(audioContent).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                    }
                }
                accumulated.toString().trim()
            }
            if (transcript.isBlank()) {
                Result.failure(IllegalStateException("Transcription fallback returned empty text."))
            } else {
                Result.success(transcript)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Audio transcription fallback timed out", e)
            Result.failure(IllegalStateException("Audio transcription timed out."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Audio transcription fallback failed", e)
            Result.failure(e)
        }
    }

    override fun askNotebookStream(
        notebookTitle: String,
        notebookDescription: String,
        sources: List<NotebookSourceInput>,
        question: String,
        existingNotes: List<String>,
    ): Flow<NotebookStreamEvent> = flow {
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isEmpty()) {
            emit(NotebookStreamEvent.Error("Enter a question for Gemini to answer from this notebook."))
            return@flow
        }
        if (sources.isEmpty() && existingNotes.isEmpty()) {
            emit(NotebookStreamEvent.Error("Add at least one source (Document, Memory, Journal, or Note) to this notebook first."))
            return@flow
        }
        emit(NotebookStreamEvent.Loading)
        val prompt = buildQaPrompt(
            notebookTitle = notebookTitle,
            notebookDescription = notebookDescription,
            sources = sources,
            question = trimmedQuestion,
            existingNotes = existingNotes,
        )
        try {
            val fullText = runWithFallback(primaryQaModel, fallbackQaModel) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        emit(NotebookStreamEvent.Streaming(accumulated.toString()))
                    }
                }
                accumulated.toString().trim()
            }
            if (fullText.isNotBlank()) {
                emit(NotebookStreamEvent.Success(fullText))
            } else {
                emit(NotebookStreamEvent.Error("Gemini returned an empty response."))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini Notebook streaming timed out after fallback attempt", e)
            emit(NotebookStreamEvent.Error("Gemini request timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Notebook streaming failed", e)
            emit(NotebookStreamEvent.Error(e.localizedMessage ?: "Gemini Notebook query failed."))
        }
    }

    override suspend fun askNotebookOnce(
        notebookTitle: String,
        notebookDescription: String,
        sources: List<NotebookSourceInput>,
        question: String,
        existingNotes: List<String>,
    ): Result<String> {
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isEmpty()) {
            return Result.failure(IllegalArgumentException("Notebook question cannot be empty."))
        }
        if (sources.isEmpty() && existingNotes.isEmpty()) {
            return Result.failure(IllegalStateException("Notebook '$notebookTitle' has no sources yet."))
        }
        val prompt = buildQaPrompt(
            notebookTitle = notebookTitle,
            notebookDescription = notebookDescription,
            sources = sources,
            question = trimmedQuestion,
            existingNotes = existingNotes,
        )
        return try {
            val fullText = runWithFallback(primaryQaModel, fallbackQaModel) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                    }
                }
                accumulated.toString().trim()
            }
            if (fullText.isBlank()) {
                Result.failure(IllegalStateException("Gemini returned an empty response."))
            } else {
                Result.success(fullText)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini Notebook unary query timed out", e)
            Result.failure(IllegalStateException("Gemini Notebook query timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Notebook unary query failed", e)
            Result.failure(e)
        }
    }

    override suspend fun generateStudioGuide(
        notebookTitle: String,
        notebookDescription: String,
        sources: List<NotebookSourceInput>,
        mode: NotebookStudioMode,
    ): Result<NotebookStudioResult> {
        if (sources.isEmpty()) {
            return Result.failure(IllegalStateException("Add at least one source before generating a ${mode.label}."))
        }
        val prompt = buildStudioPrompt(
            notebookTitle = notebookTitle,
            notebookDescription = notebookDescription,
            sources = sources,
            mode = mode,
        )
        return try {
            val rawJson = runWithFallback(primaryStudioModel, fallbackStudioModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString().trim()
            }
            if (rawJson.isBlank()) {
                return Result.failure(IllegalStateException("Gemini returned empty JSON for ${mode.label}."))
            }
            Result.success(parseStudioJson(rawJson, mode))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini Studio generation timed out", e)
            Result.failure(IllegalStateException("Studio generation timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Studio generation failed", e)
            Result.failure(e)
        }
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    companion object {
        private const val TAG = "GeminiNotebook"
        const val PRIMARY_MODEL = "gemini-4-hydrogen"
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
        private const val STUDIO_MAX_OUTPUT_TOKENS = 8192
        private const val MAX_TOTAL_SOURCE_CHARS = 180_000
        const val MAX_TRANSCRIPTION_INLINE_BYTES = 18 * 1024 * 1024

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
        )

        internal fun isTransientAiFailure(e: Exception): Boolean {
            if (e is RequestTimeoutException || e is QuotaExceededException) {
                return true
            }
            if (e is ServerException) {
                val message = e.message.orEmpty().lowercase()
                if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                    return false
                }
                return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                    TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
            }
            return false
        }

        internal fun buildQaPrompt(
            notebookTitle: String,
            notebookDescription: String,
            sources: List<NotebookSourceInput>,
            question: String,
            existingNotes: List<String>,
        ): String = buildString {
            appendLine("Notebook: $notebookTitle")
            if (notebookDescription.isNotBlank()) {
                appendLine("Purpose: $notebookDescription")
            }
            appendLine()
            appendSourcesBlock(sources)
            if (existingNotes.isNotEmpty()) {
                appendLine()
                appendLine("=== EXISTING NOTEBOOK NOTES ===")
                existingNotes.take(8).forEachIndexed { idx, note ->
                    appendLine("[Note ${idx + 1}] ${note.take(2_500)}")
                }
            }
            appendLine()
            appendLine("=== USER QUESTION ===")
            appendLine(question)
            append("Cite supporting source titles inline like [Source: Title].")
        }

        internal fun buildStudioPrompt(
            notebookTitle: String,
            notebookDescription: String,
            sources: List<NotebookSourceInput>,
            mode: NotebookStudioMode,
        ): String = buildString {
            val directive = when (mode) {
                NotebookStudioMode.BRIEFING ->
                    "Generate an executive Briefing Doc summarizing core themes, key evidence, and open questions from the sources."
                NotebookStudioMode.STUDY_GUIDE ->
                    "Generate a structured Study Guide with core concepts, definitions/explanations, and self-test study questions from the sources."
                NotebookStudioMode.ACTION_PLAN ->
                    "Generate a practical Action Plan extracting goals, prioritized next steps, and concrete checklists grounded in the sources."
            }
            appendLine("Notebook: $notebookTitle")
            if (notebookDescription.isNotBlank()) {
                appendLine("Purpose: $notebookDescription")
            }
            appendLine("Task: $directive")
            appendLine()
            appendSourcesBlock(sources)
        }

        private fun StringBuilder.appendSourcesBlock(sources: List<NotebookSourceInput>) {
            appendLine("=== NOTEBOOK SOURCES (${sources.size}) ===")
            var remainingBudget = MAX_TOTAL_SOURCE_CHARS
            sources.forEachIndexed { index, src ->
                if (remainingBudget <= 0) return@forEachIndexed
                val cleanBody = src.content.trim()
                val slice = if (cleanBody.length > remainingBudget) {
                    cleanBody.take(remainingBudget) + "\n… [source truncated at prompt budget]"
                } else {
                    cleanBody
                }
                remainingBudget -= cleanBody.length.coerceAtMost(remainingBudget)
                appendLine("--- Source ${index + 1}: ${src.title} (${src.sourceType}) ---")
                appendLine(slice)
                appendLine()
            }
        }

        private val moshi: Moshi = Moshi.Builder().build()
        private val studioPayloadAdapter = StudioResponsePayloadJsonAdapter(moshi)

        internal fun parseStudioJson(rawJson: String, mode: NotebookStudioMode): NotebookStudioResult {
            val payload = studioPayloadAdapter.fromJson(rawJson)
                ?: return NotebookStudioResult(title = mode.label, formattedMarkdown = rawJson)
            val title = payload.title.trim().ifEmpty { mode.label }
            val overview = payload.overview.trim()

            val formatted = buildString {
                if (overview.isNotEmpty()) {
                    appendLine(overview)
                    appendLine()
                }
                payload.sections.forEach { sec ->
                    val heading = sec.heading.trim()
                    if (heading.isNotEmpty()) {
                        appendLine("## $heading")
                    }
                    sec.points.forEach { rawPoint ->
                        val point = rawPoint.trim()
                        if (point.isNotEmpty()) {
                            appendLine("- $point")
                        }
                    }
                    appendLine()
                }
                val cleanTakeaways = payload.takeawaysOrQuestions.map { it.trim() }.filter { it.isNotEmpty() }
                if (cleanTakeaways.isNotEmpty()) {
                    val label = when (mode) {
                        NotebookStudioMode.BRIEFING -> "Open Questions & Key Takeaways"
                        NotebookStudioMode.STUDY_GUIDE -> "Study Questions"
                        NotebookStudioMode.ACTION_PLAN -> "Priority Next Steps"
                    }
                    appendLine("## $label")
                    cleanTakeaways.forEachIndexed { i, item ->
                        appendLine("${i + 1}. $item")
                    }
                    appendLine()
                }
                val cites = payload.citedSources.map { it.trim() }.filter { it.isNotEmpty() }
                if (cites.isNotEmpty()) {
                    appendLine("Sources: ${cites.joinToString(", ")}")
                }
            }.trim()

            return NotebookStudioResult(
                title = title,
                formattedMarkdown = formatted.ifEmpty { rawJson },
            )
        }
    }
}
