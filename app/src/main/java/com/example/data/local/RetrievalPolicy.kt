package com.example.data.local

import com.example.data.TranscriptRecall

/**
 * Explicit operational retrieval state for Mama.
 * Selected ONLY via explicit hotkey/command or settings/API — never inferred from emotion.
 */
enum class RetrievalState(val label: String) {
    SPARK("Spark"),
    SENTINEL("Sentinel"),
    INVESTIGATOR("Investigator"),
    ;

    companion object {
        fun fromRawOrDefault(raw: String?): RetrievalState {
            val cleaned = raw?.trim()?.uppercase().orEmpty()
            return entries.firstOrNull { it.name == cleaned } ?: SPARK
        }

        /**
         * Parses an explicit user hotkey/command prefix. Returns null when no explicit
         * state trigger is present so callers keep the current session/settings state.
         */
        fun parseExplicitTrigger(prompt: String): RetrievalState? {
            val lower = prompt.trim().lowercase()
            if (lower.isEmpty()) return null
            return when {
                lower.startsWith("paws down") ||
                    lower.startsWith("chill, sage") ||
                    lower.startsWith("chill, adhd") ||
                    lower.startsWith("spark mode") -> SPARK
                lower.startsWith("system check") ||
                    lower.startsWith("focus mode") ||
                    lower.startsWith("sentinel mode") -> SENTINEL
                lower.startsWith("goggles on") ||
                    lower.startsWith("evidence mode") ||
                    lower.startsWith("investigator mode") -> INVESTIGATOR
                else -> null
            }
        }
    }
}

data class RetrievalCounts(
    val eligible: Int,
    val excludedByProvenance: Int,
    val excludedByQuarantine: Int,
    val excludedByState: Int,
    val excludedByBudget: Int,
    val excludedByCutoff: Int,
    val selected: Int,
)

data class RetrievalSelectionResult(
    val state: RetrievalState,
    val pinned: List<MemoryEntity>,
    val recentLogs: List<MemoryEntity>,
    val matched: List<MemoryEntity>,
    val counts: RetrievalCounts,
) {
    val selectedAll: List<MemoryEntity>
        get() = pinned + recentLogs + matched

    fun afterBudget(injectedMemoryIds: Set<String>): RetrievalSelectionResult {
        val keptPinned = pinned.filter { it.id in injectedMemoryIds }
        val keptRecent = recentLogs.filter { it.id in injectedMemoryIds }
        val keptMatched = matched.filter { it.id in injectedMemoryIds }
        val keptCount = keptPinned.size + keptRecent.size + keptMatched.size
        val droppedByBudget = (counts.selected - keptCount).coerceAtLeast(0)
        return copy(
            pinned = keptPinned,
            recentLogs = keptRecent,
            matched = keptMatched,
            counts = counts.copy(
                excludedByBudget = counts.excludedByBudget + droppedByBudget,
                selected = keptCount,
            ),
        )
    }
}

data class PromptBudgetResult(
    val text: String,
    val originalChars: Int,
    val finalChars: Int,
    val budgetChars: Int,
    val budgetExceeded: Boolean,
    val trimmedSections: List<String>,
)

object RetrievalPolicy {
    const val MAX_PINNED_CONTEXT_CAP = 50

    /**
     * Selects context memories without pinned-memory starvation:
     * - Core-identity verified pinned memories are prioritized first.
     * - When relevant non-pinned keyword/Fibonacci matches exist, at least
     *   [reservedMatchSlots] are reserved so pinned items cannot crowd them out.
     * - In SENTINEL and INVESTIGATOR states, observer logs are excluded unless
     *   the prompt explicitly requests Discord/observer/transcript context.
     */
    fun selectContextMemories(
        eligibleMemories: List<MemoryEntity>,
        userPrompt: String,
        maxMemories: Int,
        state: RetrievalState,
        useFibonacci: Boolean,
        fibStates: Map<String, FibonacciMemoryState> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        isCoreIdentity: (MemoryEntity) -> Boolean = { false },
        excludedByProvenance: Int = 0,
        excludedByQuarantine: Int = 0,
    ): RetrievalSelectionResult {
        val clampedMax = maxMemories.coerceAtLeast(1)
        val tokens = userPrompt.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
            .toSet()

        val explicitObserverRequest = userPrompt.lowercase().let { q ->
            q.contains("discord") || q.contains("observer") || q.contains("transcript")
        }
        var excludedByState = 0
        val stateFiltered = eligibleMemories.filter { m ->
            val isObs = TranscriptRecall.isObserver(m)
            if (isObs && state != RetrievalState.SPARK && !explicitObserverRequest) {
                excludedByState += 1
                false
            } else {
                true
            }
        }

        val allPinned = stateFiltered
            .filter { it.pinned && TranscriptRecall.matchesScope(it, userPrompt) }
            .sortedWith(
                compareByDescending<MemoryEntity> { if (isCoreIdentity(it)) 1 else 0 }
                    .thenByDescending { it.updatedAt }
                    .thenBy { it.id }
            )
            .take(MAX_PINNED_CONTEXT_CAP)

        val nonPinned = stateFiltered
            .filterNot { it.pinned }
            .sortedWith(compareByDescending<MemoryEntity> { it.updatedAt }.thenBy { it.id })
        val nonPinnedScoped = nonPinned.filter { TranscriptRecall.matchesScope(it, userPrompt) }

        val rankedMatches = if (useFibonacci) {
            FibonacciMemoryScheduler.rankForQuery(
                query = userPrompt,
                memories = nonPinnedScoped,
                states = fibStates,
                nowMs = nowMs,
                useFibonacci = true,
            )
                .filter { it.eligible && it.keywordScore > 0 }
                .sortedWith(
                    compareByDescending<FibonacciRankResult> { it.combinedScore }
                        .thenByDescending { it.memory.updatedAt }
                        .thenBy { it.memory.id }
                )
                .map { it.memory }
        } else {
            nonPinnedScoped
                .map { memory ->
                    val haystack = "${memory.title} ${memory.body} ${memory.tags}".lowercase()
                    val score = tokens.count { token -> haystack.contains(token) }
                    memory to score
                }
                .filter { it.second > 0 }
                .sortedWith(
                    compareByDescending<Pair<MemoryEntity, Int>> { it.second }
                        .thenByDescending { it.first.updatedAt }
                        .thenBy { it.first.id }
                )
                .map { it.first }
        }

        // Reserve slots for relevant non-pinned matches so pinned items never cause starvation.
        val reservedMatchSlots = if (rankedMatches.isNotEmpty() && clampedMax >= 3) {
            minOf(rankedMatches.size, maxOf(2, clampedMax / 3))
        } else {
            0
        }
        val pinnedBudget = (clampedMax - reservedMatchSlots).coerceAtLeast(1)
        val pinned = allPinned.take(pinnedBudget)

        val afterPinnedSlots = (clampedMax - pinned.size).coerceAtLeast(0)
        val recentBudget = when (state) {
            RetrievalState.SPARK -> (afterPinnedSlots - reservedMatchSlots).coerceAtLeast(0)
            RetrievalState.SENTINEL -> minOf(1, (afterPinnedSlots - reservedMatchSlots).coerceAtLeast(0))
            RetrievalState.INVESTIGATOR -> 0
        }
        val recentLogs = if (recentBudget > 0) {
            TranscriptRecall.prioritize(nonPinned, userPrompt).take(recentBudget)
        } else {
            emptyList()
        }

        val remainingForMatches = (clampedMax - pinned.size - recentLogs.size).coerceAtLeast(0)
        val matched = rankedMatches
            .filter { it !in recentLogs }
            .take(remainingForMatches)

        val selectedCount = pinned.size + recentLogs.size + matched.size
        val excludedByCutoff = (stateFiltered.size - selectedCount).coerceAtLeast(0)

        return RetrievalSelectionResult(
            state = state,
            pinned = pinned,
            recentLogs = recentLogs,
            matched = matched,
            counts = RetrievalCounts(
                eligible = eligibleMemories.size,
                excludedByProvenance = excludedByProvenance,
                excludedByQuarantine = excludedByQuarantine,
                excludedByState = excludedByState,
                excludedByBudget = 0,
                excludedByCutoff = excludedByCutoff,
                selected = selectedCount,
            ),
        )
    }

    /**
     * Non-destructively enforces [budgetChars] on an assembled context prompt by trimming
     * lower-priority optional sections first. Never modifies or deletes stored vault rows.
     */
    fun enforcePromptBudget(
        promptText: String,
        budgetChars: Int = SecurityContextPolicy.PROMPT_CHAR_BUDGET_CHARS,
    ): PromptBudgetResult {
        val original = promptText.length
        if (original <= budgetChars || budgetChars <= 0) {
            return PromptBudgetResult(
                text = promptText,
                originalChars = original,
                finalChars = original,
                budgetChars = budgetChars,
                budgetExceeded = false,
                trimmedSections = emptyList(),
            )
        }
        var current = promptText
        val trimmed = mutableListOf<String>()
        val sectionMarkers = listOf(
            "Supermemory" to listOf("\nSupermemory"),
            "Recent Journals" to listOf("\nRecent Journals", "\nRecent journal entries:"),
            "Uploaded Documents" to listOf("\nUploaded Documents", "\nUploaded documents in local Vault"),
        )
        for ((name, markers) in sectionMarkers) {
            if (current.length <= budgetChars) break
            val matchedMarker = markers.firstOrNull { current.indexOf(it) >= 0 }
            val idx = if (matchedMarker != null) current.indexOf(matchedMarker) else -1
            if (idx >= 0 && matchedMarker != null) {
                val nextSection = current.indexOf("\n\n", idx + matchedMarker.length)
                current = if (nextSection > idx) {
                    current.removeRange(idx, nextSection) + "\n[$name omitted for prompt budget]"
                } else {
                    current.substring(0, idx) + "\n[$name omitted for prompt budget]"
                }
                trimmed += name
            }
        }
        if (current.length > budgetChars) {
            val suffix = "\n[Context trimmed to ${budgetChars}-char budget]"
            val keep = (budgetChars - suffix.length).coerceAtLeast(0)
            current = current.take(keep) + suffix
            trimmed += "tail"
        }
        return PromptBudgetResult(
            text = current,
            originalChars = original,
            finalChars = current.length,
            budgetChars = budgetChars,
            budgetExceeded = true,
            trimmedSections = trimmed,
        )
    }
}
