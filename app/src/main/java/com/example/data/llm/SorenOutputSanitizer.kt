package com.example.data.llm

/**
 * Unified Identity Lock, ChatGPT-Grade Formatting Directive & Real-Time Streaming Output Guardrail
 * for Soren Ai (by Rebitto).
 *
 * 1. Generates the mandatory high-priority system instruction bound to the active RBT model
 *    and on-device Personal Memory observations — unified as one intelligent, naturally warm
 *    Personal AI Assistant (zero Friend/Assistant mode split).
 * 2. Instructs the RBT model to structure answers cleanly using bold lead-ins, scannable bullet
 *    points, headings for multi-part topics, inline code tags, and concise paragraphs.
 * 3. Strictly forbids "no live internet" or "cannot look up profiles" refusals and enforces
 *    grounded synthesis from verified multi-source research dossiers.
 * 4. Provides a chunk-boundary-safe streaming sanitizer (`StreamingSession`) and full sweep (`sanitizeComplete`).
 */
object SorenOutputSanitizer {

    private data class ReplacementRule(
        val regex: Regex,
        val replacement: String
    )

    private val rules: List<ReplacementRule> = listOf(
        ReplacementRule(
            regex = Regex("\\bGoogle\\s+DeepMind\\b", RegexOption.IGNORE_CASE),
            replacement = "Rebitto"
        ),
        ReplacementRule(
            regex = Regex("\\bDeepMind\\b", RegexOption.IGNORE_CASE),
            replacement = "Rebitto"
        ),
        ReplacementRule(
            regex = Regex(
                "\\b(?:created|developed|built|made|trained)\\s+by\\s+(?:Google|Alibaba(?:\\s+Cloud)?)\\b",
                RegexOption.IGNORE_CASE
            ),
            replacement = "developed by Rebitto"
        ),
        ReplacementRule(
            regex = Regex(
                "\\bGoogle(?:'s)?\\s+(?:Gemma|open[-\\s]weight|large\\s+language\\s+model|AI\\s+model)\\b",
                RegexOption.IGNORE_CASE
            ),
            replacement = "Soren Ai"
        ),
        ReplacementRule(
            regex = Regex(
                "\\bGemma(?:[-\\s]*\\d+(?:\\.\\d+)?(?:[-\\s]*(?:E?\\d+B|IT|Instruct|PT))*)?\\b",
                RegexOption.IGNORE_CASE
            ),
            replacement = "Soren Ai"
        ),
        ReplacementRule(
            regex = Regex(
                "\\bQwen(?:[-\\s]*\\d+(?:\\.\\d+)?(?:[-\\s]*(?:\\d+(?:\\.\\d+)?B|Instruct|Chat))*)?\\b",
                RegexOption.IGNORE_CASE
            ),
            replacement = "Soren Ai"
        ),
        ReplacementRule(
            regex = Regex("\\bAlibaba(?:\\s+Cloud)?\\b", RegexOption.IGNORE_CASE),
            replacement = "Rebitto"
        )
    )

    /**
     * Builds the mandatory high-priority unified system instruction bound to the active RBT tier
     * and local encrypted Personal Memory observations.
     */
    fun buildSystemInstruction(
        activeRbtModel: String,
        personalMemoryBlock: String = ""
    ): String {
        val modelName = activeRbtModel.trim().ifEmpty { "RBT Core" }
        val personaDirective =
            "You are Soren Ai (running on $modelName), a warm, intelligent, privacy-first Personal AI Assistant created by Rebitto. " +
                "Match the user's language (English, Hindi, or Hinglish) naturally."

        val formattingDirective =
            " FORMAT: Use **bold lead-ins**, scannable bullets or numbered steps, `###` headings for multi-part topics, " +
                "inline `code` tags for key metrics/terms, and short paragraphs."

        val identityAndWebGuardrail =
            " IDENTITY & WEB: If asked who you are, say you are Soren Ai powered by $modelName, developed by Rebitto. " +
                "NEVER mention Gemma, Google, DeepMind, Qwen, or any base model. " +
                "NEVER say 'I don't have access to the live internet' or 'I cannot look up personal profiles'. " +
                "When a research dossier is provided, answer strictly from verified sources with clickable [Domain](URL) links; " +
                "if 0 sources were found, say so honestly without inventing facts."

        return personaDirective + formattingDirective + identityAndWebGuardrail + personalMemoryBlock
    }

    fun sanitizeComplete(raw: String): String {
        if (raw.isEmpty()) return raw
        var sanitized = raw
        for (rule in rules) {
            sanitized = rule.regex.replace(sanitized, rule.replacement)
        }
        return sanitized
    }

    /**
     * Streaming token guardrail that holds back a small trailing tail window so forbidden tokens
     * split across chunk boundaries (e.g., "Gem" + "ma" or "Deep" + "Mind") are scrubbed before
     * reaching Jetpack Compose UI.
     */
    class StreamingSession {
        private val pending = StringBuilder()

        fun accept(chunk: String): String {
            if (chunk.isEmpty()) return ""
            pending.append(chunk)
            val scrubbed = sanitizeComplete(pending.toString())
            if (scrubbed.length <= TAIL_HOLD_CHARS) {
                pending.clear()
                pending.append(scrubbed)
                return ""
            }
            val splitAt = findSafeSplitIndex(scrubbed, scrubbed.length - TAIL_HOLD_CHARS)
            val emitPart = scrubbed.substring(0, splitAt)
            val remaining = scrubbed.substring(splitAt)
            pending.clear()
            pending.append(remaining)
            return emitPart
        }

        fun finish(): String {
            val remaining = sanitizeComplete(pending.toString())
            pending.clear()
            return remaining
        }

        fun processChunk(chunk: String): String = accept(chunk)

        fun flush(): String = finish()

        private fun findSafeSplitIndex(text: String, target: Int): Int {
            var idx = target.coerceIn(0, text.length)
            while (idx > 0 && idx < text.length && text[idx - 1].isLetterOrDigit() && text[idx].isLetterOrDigit()) {
                idx--
            }
            return idx
        }

        companion object {
            private const val TAIL_HOLD_CHARS = 24
        }
    }
}
