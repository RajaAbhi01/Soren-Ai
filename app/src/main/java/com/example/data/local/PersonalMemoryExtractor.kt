package com.example.data.local

/**
 * 100% On-Device Self-Learning User Observation Engine.
 *
 * Silently observes every real conversation turn strictly on-device (zero network calls):
 * 1. Explicit personal facts: Name, Location, Work/Study, Preferences, Goals, "Remember that..." notes.
 * 2. Silent behavioral observations:
 *    - Language style (Hindi Devanagari, Hinglish, or English).
 *    - Response format preferences (concise, step-by-step, bullet points, detailed, simple).
 *    - Recurring interests & focus domains (Android/Dev, AI/Tech, Business/Startups, Finance, Study, Health, etc.).
 */
object PersonalMemoryExtractor {

    data class ExtractedMemory(
        val category: String,
        val fact: String
    )

    private val namePatterns = listOf(
        Regex("\\b(?:my name is|call me|i am called|mera naam)\\s+([A-Za-z][A-Za-z.'-]*(?:\\s+[A-Za-z][A-Za-z.'-]*)?)(?=\\s+(?:and|but|who|from|in|hai)\\b|[,.!?]|$)", RegexOption.IGNORE_CASE)
    )

    private val workPatterns = listOf(
        Regex("\\b(?:i work as|i am a|i'm a|i work at|my job is|i study|i am studying)\\s+([A-Za-z0-9][A-Za-z0-9 &.,'/-]{2,56})(?:[,.!?]|$)", RegexOption.IGNORE_CASE)
    )

    private val preferencePatterns = listOf(
        Regex("\\b(?:i really love|i love|i really like|i prefer|my favorite|my favourite|i enjoy)\\s+([A-Za-z0-9][A-Za-z0-9 ,&'/-]{2,64})(?:[.!?]|$)", RegexOption.IGNORE_CASE)
    )

    private val goalPatterns = listOf(
        Regex("\\b(?:my goal is|i want to become|i am building|i'm building|i am working on|i'm working on)\\s+([A-Za-z0-9][A-Za-z0-9 ,&'/-]{3,80})(?:[.!?]|$)", RegexOption.IGNORE_CASE)
    )

    private val explicitRememberPattern = Regex(
        "\\b(?:remember that|please remember|don't forget that|note that|yaad rakhna)\\s+(.{4,140})$",
        RegexOption.IGNORE_CASE
    )

    private val hinglishCuePattern = Regex(
        "\\b(kaise|kya|haan|nahi|theek|acha|achha|bhai|bhaiya|karo|batao|chahiye|mera|meri|mere|tum|aap|yaar|samjhao|dhundho|pata|kholo|mein|hain|hai)\\b",
        RegexOption.IGNORE_CASE
    )

    private val interestDetectors: List<Pair<Regex, String>> = listOf(
        Regex("\\b(android|kotlin|compose|apk|aab|flutter|coding|programming|developer|github|app\\s+dev|software)\\b", RegexOption.IGNORE_CASE) to
            "Interested in software & Android app development",
        Regex("\\b(ai|llm|machine learning|chatgpt|gemini|model|neural|prompt|automation|tech)\\b", RegexOption.IGNORE_CASE) to
            "Interested in AI & emerging technology",
        Regex("\\b(startup|founder|business|marketing|saas|brand|company|entrepreneur|revenue|product)\\b", RegexOption.IGNORE_CASE) to
            "Interested in startups, founders & business strategy",
        Regex("\\b(stock|nifty|sensex|crypto|bitcoin|invest|finance|trading|mutual fund|budget)\\b", RegexOption.IGNORE_CASE) to
            "Interested in finance & investing",
        Regex("\\b(exam|upsc|jee|neet|college|study|notes|syllabus|homework|assignment|research)\\b", RegexOption.IGNORE_CASE) to
            "Uses Soren Ai for studying & research",
        Regex("\\b(workout|gym|diet|fitness|protein|running|sleep|meditation|health)\\b", RegexOption.IGNORE_CASE) to
            "Interested in fitness & personal wellness",
        Regex("\\b(cricket|football|gaming|esports|music|movies|anime|travel)\\b", RegexOption.IGNORE_CASE) to
            "Interested in sports, media & lifestyle"
    )

    private val ignoredRoleWords = setOf(
        "bit", "little", "lot", "tired", "sad", "happy", "stressed", "anxious", "confused",
        "fan", "person", "guy", "girl", "feeling", "looking", "trying", "having", "going"
    )

    /**
     * Full Self-Learning Observation pass executed after every user message on `Dispatchers.IO`.
     * Combines explicit personal facts with silent language-style, response-style, and topic observations.
     */
    fun observeTurn(
        rawPrompt: String,
        existingMemories: List<UserMemory> = emptyList()
    ): List<ExtractedMemory> {
        val text = rawPrompt.replace(Regex("\\s+"), " ").trim()
        if (text.length < 3) return emptyList()

        val found = mutableListOf<ExtractedMemory>()

        // 1. Explicit personal facts (Name, Location, Work, Preference, Goal, Remember-that)
        found.addAll(extractFromUserPrompt(text))

        // 2. Silent Language Style Observation
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        val hasHinglish = hinglishCuePattern.containsMatchIn(text)
        when {
            hasDevanagari -> found.add(
                ExtractedMemory("Language Style", "Communicates comfortably in Hindi (Devanagari)")
            )
            hasHinglish -> found.add(
                ExtractedMemory("Language Style", "Prefers natural Hinglish (Hindi + English mix)")
            )
            text.length >= 16 && existingMemories.none { it.category.equals("Language Style", ignoreCase = true) } -> {
                found.add(
                    ExtractedMemory("Language Style", "Communicates primarily in English")
                )
            }
        }

        // 3. Silent Response Format / Style Observation
        val lower = text.lowercase()
        when {
            Regex("\\b(short|brief|concise|tldr|quick|in short|bullet|points)\\b").containsMatchIn(lower) -> {
                found.add(ExtractedMemory("Response Style", "Prefers concise, bulleted answers"))
            }
            Regex("\\b(step by step|step-by-step|detailed|in depth|deep dive|thorough|explain clearly)\\b").containsMatchIn(lower) -> {
                found.add(ExtractedMemory("Response Style", "Prefers detailed, step-by-step breakdowns"))
            }
            Regex("\\b(simple|easy|like i'm 5|beginner|hindi mein)\\b").containsMatchIn(lower) -> {
                found.add(ExtractedMemory("Response Style", "Prefers simple, jargon-free explanations"))
            }
        }

        // 4. Silent Topic & Interest Observation
        for ((regex, interestFact) in interestDetectors) {
            if (regex.containsMatchIn(text)) {
                found.add(ExtractedMemory("Interest", interestFact))
                break
            }
        }

        return found.distinctBy { "${it.category.lowercase()}|${it.fact.lowercase()}" }.take(4)
    }

    fun extractFromUserPrompt(rawPrompt: String): List<ExtractedMemory> {
        val text = rawPrompt.replace(Regex("\\s+"), " ").trim()
        if (text.length < 6 || text.endsWith("?")) return emptyList()

        val found = mutableListOf<ExtractedMemory>()

        // 1. Explicit "remember that ..." always wins
        explicitRememberPattern.find(text)?.let { match ->
            val fact = match.groupValues[1].trim().trimEnd('.', '!', '?')
            if (fact.length >= 4) {
                found.add(ExtractedMemory(category = "Note", fact = fact))
            }
        }

        // 2. User Name
        for (pattern in namePatterns) {
            val match = pattern.find(text) ?: continue
            val name = match.groupValues[1].trim().trimEnd('.', ',', '!', '?')
            if (name.length in 2..28 && !name.contains("soren", ignoreCase = true)) {
                found.add(ExtractedMemory(category = "Name", fact = "User's name is $name"))
                break
            }
        }

        // 3. Location
        if (Regex("\\b(live in|from|stay in)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            Regex("\\b(?:i live in|i'm from|i am from|i stay in)\\s+([A-Za-z][A-Za-z ,'-]{2,36})(?:[,.!?]|$)", RegexOption.IGNORE_CASE)
                .find(text)
                ?.let { match ->
                    val place = match.groupValues[1].trim().trimEnd('.', ',', '!', '?')
                    if (place.length >= 2) {
                        found.add(ExtractedMemory(category = "Location", fact = "Lives in / from $place"))
                    }
                }
        }

        // 4. Work / Studies
        for (pattern in workPatterns) {
            val match = pattern.find(text) ?: continue
            val role = match.groupValues[1].trim().trimEnd('.', ',', '!', '?')
            val firstWord = role.substringBefore(' ').lowercase()
            if (role.length >= 3 && firstWord !in ignoredRoleWords) {
                found.add(ExtractedMemory(category = "Work & Study", fact = "Work/study: $role"))
                break
            }
        }

        // 5. Preferences / Interests
        for (pattern in preferencePatterns) {
            val match = pattern.find(text) ?: continue
            val pref = match.groupValues[1].trim().trimEnd('.', ',', '!', '?')
            if (pref.length >= 3 && !pref.startsWith("you", ignoreCase = true)) {
                found.add(ExtractedMemory(category = "Preference", fact = "Likes/prefers $pref"))
                break
            }
        }

        // 6. Goals / Projects
        for (pattern in goalPatterns) {
            val match = pattern.find(text) ?: continue
            val goal = match.groupValues[1].trim().trimEnd('.', ',', '!', '?')
            if (goal.length >= 4) {
                found.add(ExtractedMemory(category = "Goal", fact = "Working on / goal: $goal"))
                break
            }
        }

        return found.distinctBy { it.fact.lowercase() }.take(3)
    }

    /**
     * Formats stored memories into a compact private block for the local LLM system prompt.
     */
    fun formatForSystemPrompt(memories: List<UserMemory>): String {
        if (memories.isEmpty()) return ""
        val lines = memories.take(12).joinToString(separator = "\n") { "- [${it.category}] ${it.fact}" }
        return "\n[PRIVATE ON-DEVICE PERSONAL MEMORY ABOUT THIS USER — adapt naturally without announcing it]:\n$lines"
    }
}
