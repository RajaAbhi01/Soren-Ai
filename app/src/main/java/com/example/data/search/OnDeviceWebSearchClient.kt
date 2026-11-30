package com.example.data.search

import android.util.Log
import com.example.data.local.ChatMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class SearchMode {
    /** Autonomous Auto-Search ON by default: checks last 4 messages + prompt for people, brands, live info, or follow-ups. */
    AUTO,
    /** Explicit quick web search mode. */
    WEB_SEARCH,
    /** Force Deep Search (Globe toggle): always rewrites queries, searches multiple sources, and reads top 3 pages thoroughly. */
    DEEP_RESEARCH
}

enum class ResearchStage {
    IDLE,
    PLANNING,
    SEARCHING,
    READING_PAGES,
    SYNTHESIZING
}

data class WebSearchSnippet(
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String,
    val extractedExcerpt: String = ""
)

data class ResearchProgress(
    val stage: ResearchStage = ResearchStage.IDLE,
    val mode: SearchMode = SearchMode.AUTO,
    val plannedQueries: List<String> = emptyList(),
    val sourcesFoundCount: Int = 0,
    val readingDomains: List<String> = emptyList(),
    val sources: List<WebSearchSnippet> = emptyList()
)

data class ResearchDossier(
    val mode: SearchMode,
    val queriesUsed: List<String>,
    val sources: List<WebSearchSnippet>,
    val promptContext: String,
    val followUpSuggestions: List<String>
)

data class ParsedAssistantMessage(
    val cleanBody: String,
    val sources: List<WebSearchSnippet> = emptyList(),
    val followUps: List<String> = emptyList(),
    val isDeepResearch: Boolean = false
)

/**
 * Autonomous Context-Aware 100% Client-Side Deep Research Engine (Zero Central Server).
 *
 * 1. Auto-Search ON by default: inspects the last 4 chat messages + latest prompt to detect
 *    specific people, founders, brands/companies (e.g., "Abhishek Kumar OnyXplus"), websites,
 *    products, live news/prices, or conversational follow-ups ("search please", "find out").
 * 2. Context-Aware Standalone Query Rewriter: turns follow-ups into 1–2 crisp standalone queries
 *    using recent chat context — never searches literal phrases like "search please".
 * 3. Deep Multi-Page Reader: queries DuckDuckGo Lite + Wikipedia concurrently and reads clean
 *    article text (stripping nav/ads/scripts) from the top 2–3 relevant URLs on `Dispatchers.IO`.
 * 4. Grounded Synthesis Directive: forbids hallucination and forbids "no live internet" refusals.
 */
object OnDeviceWebSearchClient {

    private const val TAG = "SorenWebResearch"
    private const val DDG_LITE_URL = "https://lite.duckduckgo.com/lite/"
    private const val GOOGLE_NEWS_RSS_URL = "https://news.google.com/rss/search"
    private const val WIKI_OPENSEARCH_URL = "https://en.wikipedia.org/w/api.php"
    private const val WIKI_SUMMARY_URL = "https://en.wikipedia.org/api/rest_v1/page/summary/"

    private const val QUICK_MAX_RESULTS = 7
    private const val DEEP_MAX_RESULTS = 8
    private const val PAGES_TO_READ_AUTO = 3
    private const val PAGES_TO_READ_DEEP = 4
    private const val MAX_SNIPPET_CHARS = 220
    private const val MAX_PAGE_EXCERPT_CHARS = 680

    private val searchClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val pageReadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val followUpSearchCommandPattern = Regex(
        "\\b(search\\s+please|please\\s+search|search\\s+it|search\\s+this|search\\s+that|search\\s+online|search\\s+web|find\\s+out|check\\s+online|look\\s+it\\s+up|look\\s+up|google\\s+it|verify\\s+(?:it|this|online)|check\\s+again|more\\s+details\\s+online|search\\s+karo|dhundho|pata\\s+karo)\\b",
        RegexOption.IGNORE_CASE
    )

    private val bareFollowUpPhrasePattern = Regex(
        "^(please\\s+)?(search|check|find\\s+out|look\\s+up|look\\s+it\\s+up|verify|confirm|tell\\s+me\\s+more|more\\s+info|who\\s+is\\s+(?:he|she|they|that)|what\\s+is\\s+(?:it|that))(\\s+(please|online|now|again|about\\s+(?:him|her|them|it|that)))?[?.!\\s]*$",
        RegexOption.IGNORE_CASE
    )

    private val directLiveIntentPatterns: List<Regex> = listOf(
        Regex("\\b(news|headline|headlines|breaking|trending|election|who won|score|scores|match result)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(weather|temperature|forecast|rain today|aqi|humidity)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(price of|live price|stock price|share price|bitcoin|btc|eth|ethereum|gold price|silver price|exchange rate|usd to|inr to|nifty|sensex|crypto|market cap)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(who is|who was|founder of|co-founder|cofounder|ceo of|owner of|startup|company|brand|website|official site|linkedin|github|instagram|profile|biography|net worth|release date|launch date|specs|specifications|review of)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b[a-z0-9-]+\\.(com|in|org|net|ai|io|co|app|dev|edu|gov)\\b", RegexOption.IGNORE_CASE)
    )

    private val temporalLiveIntentPatterns: List<Regex> = listOf(
        Regex("\\b(latest|today|yesterday|tonight|right now|currently|recent|recently|2025|2026|2027|this week|this month|this year|schedule|upcoming|update|updates|happening)\\b", RegexOption.IGNORE_CASE)
    )

    private val personalEmotionalPattern = Regex(
        "\\b(i am|i'm|im|feeling|felt|my day|my mood|overwhelmed|stressed|anxious|sad|lonely|tired|depressed|happy|excited|vent|talk to me|good morning|good night|hello|hey soren|hi soren|thank you|thanks|how are you)\\b",
        RegexOption.IGNORE_CASE
    )

    private val deepResearchIntentPatterns: List<Regex> = listOf(
        Regex("\\b(deep\\s+research|deep\\s+dive|research\\s+about|research\\s+on|thorough\\s+analysis|comprehensive\\s+guide|comprehensive\\s+analysis)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(compare|comparison|versus|vs\\.?|pros\\s+and\\s+cons|trade[-\\s]?offs|in[-\\s]?depth|detailed\\s+breakdown|full\\s+report)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(best\\s+.*\\s+for|top\\s+\\d+\\s+.*\\s+(?:in|for|202\\d)|market\\s+analysis|scientific\\s+evidence|fact[-\\s]?check)\\b", RegexOption.IGNORE_CASE)
    )

    private val commonSentenceStartWords = setOf(
        "I", "Hi", "Hey", "Hello", "Please", "Can", "Could", "Would", "Will", "Do", "Does",
        "Did", "Is", "Are", "Was", "Were", "What", "Who", "Where", "When", "Why", "How",
        "Tell", "Show", "Give", "Make", "Write", "Explain", "Help", "Search", "Find", "Check",
        "Look", "Thanks", "Thank", "Yes", "No", "Okay", "Ok", "Sure", "Good", "My", "Your",
        "The", "This", "That", "It", "We", "You", "Soren", "Today", "Tonight", "Yesterday"
    )

    private val entityStopTokens = setOf(
        "I", "Me", "My", "You", "Your", "He", "She", "They", "We", "It", "This", "That",
        "The", "A", "An", "And", "Or", "But", "Of", "In", "On", "At", "To", "For", "With",
        "About", "From", "Is", "Are", "Was", "Were", "Please", "Search", "Find", "Check",
        "Online", "Soren", "AI", "Ai"
    )

    fun isFollowUpSearchCommand(prompt: String): Boolean {
        val cleaned = prompt.trim()
        if (cleaned.isEmpty()) return false
        return followUpSearchCommandPattern.containsMatchIn(cleaned) ||
            bareFollowUpPhrasePattern.matches(cleaned)
    }

    /**
     * Detects specific named entities (people, founders, brands like "Abhishek Kumar OnyXplus",
     * CamelCase products, or proper-noun phrases) that deserve live verification.
     */
    fun containsSpecificEntityCue(prompt: String): Boolean {
        val cleaned = prompt.trim()
        if (cleaned.length < 4) return false

        // 1. Mixed-case brand/product tokens like OnyXplus, OpenAI, YouTube, GitHub, iPhone
        if (Regex("\\b[A-Za-z]*[a-z][A-Z][A-Za-z0-9]*\\b").containsMatchIn(cleaned)) {
            return true
        }

        // 2. Two or more consecutive capitalized words anywhere (e.g., "Abhishek Kumar", "Elon Musk")
        val multiCapMatches = Regex("\\b([A-Z][a-zA-Z0-9]{1,}(?:\\s+[A-Z][a-zA-Z0-9]{1,})+)\\b")
            .findAll(cleaned)
            .map { it.groupValues[1] }
            .toList()
        if (multiCapMatches.any { phrase ->
                val parts = phrase.split(Regex("\\s+"))
                !phrase.equals("Soren AI", ignoreCase = true) &&
                    parts.count { it !in entityStopTokens } >= 2
            }
        ) {
            return true
        }

        // 3. Mid-sentence capitalized proper noun (excluding common English words and "I")
        val tokens = cleaned.split(Regex("\\s+"))
        for (idx in 1 until tokens.size) {
            val rawToken = tokens[idx].trim(',', '.', '?', '!', ':', ';', '"', '\'', '(', ')')
            if (rawToken.length >= 3 &&
                rawToken[0].isUpperCase() &&
                rawToken.any { it.isLowerCase() } &&
                rawToken !in entityStopTokens &&
                rawToken !in commonSentenceStartWords
            ) {
                return true
            }
        }

        return false
    }

    fun shouldAutoSearch(prompt: String, recentHistory: List<ChatMessage> = emptyList()): Boolean {
        val cleaned = prompt.trim()
        if (cleaned.length < 3) return false

        // 1. Explicit conversational follow-up search commands ("search please", "find out", "check online")
        if (isFollowUpSearchCommand(cleaned)) return true

        // 2. Direct factual, profile, founder, company, domain, weather, price, or news queries
        if (directLiveIntentPatterns.any { it.containsMatchIn(cleaned) }) return true

        // 3. Specific people / brands / products (e.g., "Abhishek Kumar OnyXplus")
        if (containsSpecificEntityCue(cleaned)) {
            val looksPurelyPersonalGreeting = personalEmotionalPattern.containsMatchIn(cleaned) &&
                !cleaned.contains('?') &&
                cleaned.split(Regex("\\s+")).size <= 5
            if (!looksPurelyPersonalGreeting) return true
        }

        // 4. Temporal cues gated against personal/emotional check-ins
        val hasTemporalCue = temporalLiveIntentPatterns.any { it.containsMatchIn(cleaned) }
        if (hasTemporalCue) {
            if (personalEmotionalPattern.containsMatchIn(cleaned) && !cleaned.contains('?')) {
                return false
            }
            return cleaned.contains('?') ||
                Regex("^(what|who|when|where|which|how|is|are|did|does|tell me|show me|find|check)\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(cleaned) ||
                Regex("\\b(2025|2026|2027|latest|schedule|upcoming|updates)\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(cleaned)
        }

        // 5. Pronoun follow-up referencing a named entity mentioned in the last 4 messages
        val asksFollowUpPronoun = Regex(
            "\\b(who is (?:he|she|they)|what (?:does|did) (?:he|she|they|it) do|where is (?:he|she|it) from|tell me more about (?:him|her|them|it))\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(cleaned)
        if (asksFollowUpPronoun && recentHistory.takeLast(4).any {
                it.role == "user" && (containsSpecificEntityCue(it.content) || directLiveIntentPatterns.any { p -> p.containsMatchIn(it.content) })
            }
        ) {
            return true
        }

        return false
    }

    fun shouldAutoDeepResearch(prompt: String): Boolean {
        val cleaned = prompt.trim()
        if (cleaned.length < 10) return false
        return deepResearchIntentPatterns.any { it.containsMatchIn(cleaned) }
    }

    /**
     * Resolves the effective research mode over the user's selected mode + last 4 messages + prompt.
     * Globe toggle = `DEEP_RESEARCH` (Force Deep Search); `AUTO` = Autonomous Auto-Search ON by default.
     */
    fun resolveEffectiveMode(
        selectedMode: SearchMode,
        prompt: String,
        recentHistory: List<ChatMessage> = emptyList()
    ): SearchMode {
        return when (selectedMode) {
            SearchMode.DEEP_RESEARCH -> SearchMode.DEEP_RESEARCH
            SearchMode.WEB_SEARCH -> SearchMode.WEB_SEARCH
            SearchMode.AUTO -> when {
                shouldAutoDeepResearch(prompt) -> SearchMode.DEEP_RESEARCH
                shouldAutoSearch(prompt, recentHistory) -> SearchMode.WEB_SEARCH
                else -> SearchMode.AUTO
            }
        }
    }

    /**
     * Context-aware standalone query rewriter:
     * - Strips conversational meta-phrases ("search please", "find out", "check online", "who is").
     * - If the user sent a follow-up ("search please", "find out about him"), pulls the real entity
     *   or topic from the last 4 messages so Soren NEVER searches literal "search please".
     * - Produces 1–2 crisp standalone queries (up to 3 in Force Deep Search).
     */
    fun rewriteStandaloneQueries(
        rawPrompt: String,
        recentHistory: List<ChatMessage> = emptyList(),
        isDeepResearch: Boolean = false
    ): List<String> {
        val strippedPrompt = stripSearchFiller(rawPrompt)
        val needsContextBackfill = strippedPrompt.length < 3 ||
            bareFollowUpPhrasePattern.matches(rawPrompt.trim()) ||
            Regex("^(him|her|them|it|that|this|he|she|they|more|again|online|please)$", RegexOption.IGNORE_CASE)
                .matches(strippedPrompt)

        val coreTopic = if (needsContextBackfill) {
            extractSubjectFromRecentHistory(recentHistory).ifBlank { strippedPrompt.ifBlank { sanitizeQuery(rawPrompt) } }
        } else {
            // If prompt has a pronoun + extra detail (e.g. "his company" or "their founder"), merge with recent entity
            val hasDanglingPronoun = Regex("\\b(his|her|their|its|him|she|he)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(strippedPrompt)
            if (hasDanglingPronoun) {
                val contextSubject = extractSubjectFromRecentHistory(recentHistory)
                if (contextSubject.isNotBlank() && !strippedPrompt.contains(contextSubject, ignoreCase = true)) {
                    sanitizeQuery("$contextSubject ${strippedPrompt.replace(Regex("\\b(his|her|their|its|him|she|he)\\b", RegexOption.IGNORE_CASE), "")}")
                } else {
                    strippedPrompt
                }
            } else {
                strippedPrompt
            }
        }

        val cleanCore = sanitizeQuery(coreTopic)
        if (cleanCore.isBlank()) return emptyList()

        val queries = linkedSetOf(cleanCore)
        val lower = cleanCore.lowercase()

        // Always decompose into 3 distinct, high-signal angles for comprehensive multi-source coverage
        when {
            lower.contains(" vs ") || lower.contains(" versus ") || lower.contains("compare") -> {
                queries.add("$cleanCore comparison key differences")
                queries.add("$cleanCore pros cons benchmarks 2026")
            }
            lower.contains("best ") || lower.contains("top ") -> {
                queries.add("$cleanCore expert reviews 2026")
                queries.add("$cleanCore pros cons buying guide")
            }
            containsSpecificEntityCue(cleanCore) || lower.contains("founder") || lower.contains("ceo") || extractExplicitDomains(rawPrompt, recentHistory).isNotEmpty() -> {
                queries.add("$cleanCore official website founder about")
                queries.add("$cleanCore news profile products 2026")
            }
            else -> {
                queries.add("$cleanCore latest verified facts 2026")
                queries.add("$cleanCore overview details analysis")
            }
        }

        // Guarantee 3 distinct queries whenever possible
        if (queries.size < 3) {
            queries.add("$cleanCore official details overview")
        }
        if (queries.size < 3) {
            queries.add("$cleanCore latest news updates 2026")
        }

        return queries.take(3)
    }

    /** Extracts explicit domains mentioned in the prompt or last 4 messages (e.g., `onyxplus.in`). */
    fun extractExplicitDomains(
        rawPrompt: String,
        recentHistory: List<ChatMessage> = emptyList()
    ): List<String> {
        val domainRegex = Regex(
            "(?:https?://)?(?:www\\.)?([a-z0-9][a-z0-9-]{1,61}\\.(?:com|in|org|net|ai|io|co|app|dev|edu|gov|co\\.in))(?:/[^\\s]*)?",
            RegexOption.IGNORE_CASE
        )
        val combined = buildString {
            append(rawPrompt)
            append(' ')
            recentHistory.takeLast(4).forEach {
                append(it.content)
                append(' ')
            }
        }
        return domainRegex.findAll(combined)
            .map { it.groupValues[1].lowercase().trimEnd('.', ',', ')', ']') }
            .distinct()
            .take(2)
            .toList()
    }

    /** Backwards-compatible alias kept for unit tests. */
    fun buildFanOutQueries(rawPrompt: String, isDeepResearch: Boolean): List<String> {
        val queries = rewriteStandaloneQueries(rawPrompt, emptyList(), isDeepResearch)
        return if (!isDeepResearch) {
            queries.take(3)
        } else {
            queries.take(3)
        }
    }

    private fun extractSubjectFromRecentHistory(recentHistory: List<ChatMessage>): String {
        val recentUserMessages = recentHistory
            .takeLast(4)
            .filter { it.role == "user" }
            .asReversed()

        for (msg in recentUserMessages) {
            val cleaned = stripSearchFiller(msg.content)
            if (cleaned.length >= 3 && !bareFollowUpPhrasePattern.matches(msg.content.trim())) {
                return cleaned
            }
        }

        // Fallback to any recent message content if user messages were all short
        for (msg in recentHistory.takeLast(4).asReversed()) {
            val cleanBody = ResearchMessageFormatter.parse(msg.content).cleanBody
            val stripped = stripSearchFiller(cleanBody)
            if (stripped.length >= 4) return stripped.take(90)
        }
        return ""
    }

    private fun stripSearchFiller(raw: String): String {
        var text = sanitizeQuery(raw)
        val fillerPatterns = listOf(
            Regex("^(hey\\s+soren|hi\\s+soren|soren)[,:\\s]+", RegexOption.IGNORE_CASE),
            Regex("^(can\\s+you|could\\s+you|would\\s+you|please)\\s+", RegexOption.IGNORE_CASE),
            Regex("^(please\\s+)?(search\\s+online\\s+(?:for|about)?|search\\s+(?:for|about)?|find\\s+out\\s+(?:about)?|check\\s+online\\s+(?:for|about)?|look\\s+up|google|deep\\s+dive\\s+(?:into)?|research\\s+(?:on|about)?|tell\\s+me\\s+(?:everything\\s+)?about|who\\s+is|what\\s+is)\\s+", RegexOption.IGNORE_CASE),
            Regex("\\b(search\\s+please|please\\s+search|check\\s+online|search\\s+online|find\\s+out|please|online\\s+please)\\b", RegexOption.IGNORE_CASE)
        )
        repeat(2) {
            for (pattern in fillerPatterns) {
                text = pattern.replace(text, " ").replace(Regex("\\s+"), " ").trim()
            }
        }
        return text.trim(' ', '?', '!', '.', ',', ':', ';', '"', '\'')
    }

    /**
     * Executes the autonomous client-side Web Research pipeline strictly on `Dispatchers.IO`:
     * 1. Context-aware standalone query rewrite (1–3 queries).
     * 2. Parallel DuckDuckGo Lite + Wikipedia retrieval.
     * 3. Concurrent full-page article extraction from the top 2–3 relevant URLs (HTML/nav/ads stripped).
     * 4. Grounded synthesis prompt dossier (zero hallucination, zero "no internet" refusals).
     */
    suspend fun executeResearch(
        rawPrompt: String,
        mode: SearchMode,
        contextTokens: Int,
        recentHistory: List<ChatMessage> = emptyList(),
        onProgress: (ResearchProgress) -> Unit
    ): ResearchDossier = withContext(Dispatchers.IO) {
        val isDeep = mode == SearchMode.DEEP_RESEARCH
        val queries = rewriteStandaloneQueries(
            rawPrompt = rawPrompt,
            recentHistory = recentHistory,
            isDeepResearch = isDeep
        ).ifEmpty { listOf(sanitizeQuery(rawPrompt)) }

        // Stage 1: Planning standalone queries
        onProgress(
            ResearchProgress(
                stage = ResearchStage.PLANNING,
                mode = mode,
                plannedQueries = queries
            )
        )

        // Stage 2: Parallel multi-source retrieval (DuckDuckGo Lite + Wikipedia)
        onProgress(
            ResearchProgress(
                stage = ResearchStage.SEARCHING,
                mode = mode,
                plannedQueries = queries
            )
        )

        val primaryQuery = queries.first()
        val explicitDomains = extractExplicitDomains(rawPrompt, recentHistory)
        val wantsNewsBoost = isDeep || Regex(
            "\\b(news|headline|headlines|latest|today|breaking|trending|update|updates|2026|current|live)\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn("$rawPrompt $primaryQuery")

        val mergedSources = coroutineScope {
            val ddgDeferred = queries.map { q ->
                async(Dispatchers.IO) { searchDuckDuckGoLite(q) }
            }
            val wikiDeferred = async(Dispatchers.IO) { fetchWikipediaContext(primaryQuery) }
            val newsDeferred = if (wantsNewsBoost) {
                async(Dispatchers.IO) { searchGoogleNewsRss(primaryQuery) }
            } else {
                null
            }
            val directDomainDeferred = explicitDomains.map { domain ->
                async(Dispatchers.IO) { crawlDirectDomain(domain) }
            }

            val allResults = mutableListOf<WebSearchSnippet>()
            directDomainDeferred.awaitAll().forEach { allResults.addAll(it) }
            ddgDeferred.awaitAll().forEach { allResults.addAll(it) }
            newsDeferred?.await()?.let { allResults.addAll(it) }
            wikiDeferred.await()?.let { allResults.add(it) }

            // Fallback to Google News RSS if DDG returned very few sources on a live query
            if (allResults.size < 3 && newsDeferred == null) {
                allResults.addAll(searchGoogleNewsRss(primaryQuery))
            }

            rankAndDeduplicateSources(
                rawSources = allResults,
                query = primaryQuery,
                boostedDomains = explicitDomains.toSet(),
                maxCount = if (isDeep) DEEP_MAX_RESULTS else QUICK_MAX_RESULTS
            )
        }

        if (mergedSources.isEmpty()) {
            val noResultsPrompt = buildString {
                appendLine("[AUTONOMOUS WEB RESEARCH COMPLETED — 0 VERIFIED PUBLIC SOURCES FOUND for: \"$primaryQuery\"]")
                appendLine(
                    "State honestly and warmly that you searched the live web for \"$primaryQuery\" " +
                        "but could not find verified public details online right now. " +
                        "NEVER invent biography, company, or factual details, and NEVER claim you lack internet access."
                )
            }
            return@withContext ResearchDossier(
                mode = mode,
                queriesUsed = queries,
                sources = emptyList(),
                promptContext = noResultsPrompt,
                followUpSuggestions = emptyList()
            )
        }

        // Stage 3: Thoroughly read top 2–3 relevant web pages (stripping nav, ads, scripts, boilerplate)
        val pagesToReadCount = if (isDeep) PAGES_TO_READ_DEEP else PAGES_TO_READ_AUTO
        val candidatesToRead = mergedSources.take(pagesToReadCount)
        onProgress(
            ResearchProgress(
                stage = ResearchStage.READING_PAGES,
                mode = mode,
                plannedQueries = queries,
                sourcesFoundCount = mergedSources.size,
                readingDomains = candidatesToRead.map { it.domain }.distinct(),
                sources = mergedSources
            )
        )

        val enrichedSources = coroutineScope {
            mergedSources.mapIndexed { index, source ->
                if (index < pagesToReadCount && source.extractedExcerpt.isBlank()) {
                    async(Dispatchers.IO) {
                        val excerpt = fetchCleanPageExcerpt(source.url)
                        if (excerpt.isNotBlank()) source.copy(extractedExcerpt = excerpt) else source
                    }
                } else {
                    async { source }
                }
            }.awaitAll()
        }

        // Stage 4: Ready for local RBT grounded synthesis
        onProgress(
            ResearchProgress(
                stage = ResearchStage.SYNTHESIZING,
                mode = mode,
                plannedQueries = queries,
                sourcesFoundCount = enrichedSources.size,
                readingDomains = candidatesToRead.map { it.domain }.distinct(),
                sources = enrichedSources
            )
        )

        val maxContextChars = when {
            contextTokens >= 3072 -> 2_800
            contextTokens >= 1536 -> 1_900
            else -> 1_300
        }
        val promptContext = formatResearchDossierForPrompt(
            query = primaryQuery,
            isDeep = isDeep,
            sources = enrichedSources,
            maxTotalChars = maxContextChars
        )
        val followUps = buildFollowUpSuggestions(primaryQuery, isDeep)

        ResearchDossier(
            mode = mode,
            queriesUsed = queries,
            sources = enrichedSources,
            promptContext = promptContext,
            followUpSuggestions = followUps
        )
    }

    private fun buildFollowUpSuggestions(topicQuery: String, isDeep: Boolean): List<String> {
        val topic = sanitizeQuery(topicQuery)
            .replace(Regex("[?!.]+$"), "")
            .take(44)
            .trim()
        if (topic.isBlank()) return emptyList()
        return if (isDeep) {
            listOf(
                "Compare key pros & cons of $topic",
                "Latest 2026 updates on $topic",
                "Summarize $topic in 3 takeaways"
            )
        } else {
            listOf(
                "Deep research breakdown on $topic",
                "Explain $topic simply"
            )
        }
    }

    private fun formatResearchDossierForPrompt(
        query: String,
        isDeep: Boolean,
        sources: List<WebSearchSnippet>,
        maxTotalChars: Int
    ): String {
        if (sources.isEmpty()) return ""
        val builder = StringBuilder()
        if (isDeep) {
            builder.appendLine("[DEEP WEB RESEARCH DOSSIER — read live on-device for: \"$query\"]")
        } else {
            builder.appendLine("[LIVE WEB RESEARCH DOSSIER — read live on-device for: \"$query\"]")
        }

        sources.forEachIndexed { index, item ->
            val entry = buildString {
                appendLine("[${index + 1}] ${item.title} (${item.domain})")
                appendLine("URL: ${item.url}")
                appendLine("Snippet: ${item.snippet}")
                if (item.extractedExcerpt.isNotBlank()) {
                    appendLine("Extracted Page Text: ${item.extractedExcerpt}")
                }
            }
            if (builder.length + entry.length <= maxTotalChars) {
                builder.append(entry)
            }
        }

        builder.appendLine("[END RESEARCH DOSSIER]")
        builder.appendLine(
            "IMPORTANT RULES: Cross-verify facts across the retrieved sources above and structure your response cleanly with " +
                "clear headings, **bold lead-ins**, and concise bullets. Cite clickable markdown links like [Domain](URL) for key facts. " +
                "If the retrieved pages do not clearly verify a specific detail about \"$query\", state that honestly — NEVER fabricate facts, " +
                "and NEVER say you lack access to the internet or cannot look up profiles."
        )
        return builder.toString()
    }

    /**
     * Directly crawls an explicitly mentioned website (e.g., `onyxplus.in` + `/about`)
     * to capture authoritative primary-source page text alongside search results.
     */
    private fun crawlDirectDomain(domain: String): List<WebSearchSnippet> {
        val candidateUrls = listOf("https://$domain", "https://$domain/about")
        val collected = mutableListOf<WebSearchSnippet>()
        for (url in candidateUrls) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", MOBILE_USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .build()
                pageReadClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val contentType = resp.header("Content-Type").orEmpty()
                    if (!contentType.contains("text/html", ignoreCase = true) && contentType.isNotBlank()) return@use
                    val html = resp.body?.string()?.take(240_000) ?: return@use
                    val doc = Jsoup.parse(html, url)
                    val pageTitle = doc.title().trim().ifBlank { domain }
                    val metaDesc = doc.select("meta[name=description], meta[property=og:description]")
                        .firstOrNull()?.attr("content")?.trim().orEmpty()
                    doc.select("script, style, noscript, nav, footer, header, aside, form, iframe, svg").remove()
                    val bodyText = doc.select("main, article, section, p, h1, h2, h3")
                        .map { it.text().replace(Regex("\\s+"), " ").trim() }
                        .filter { it.length >= 25 }
                        .distinct()
                        .joinToString(" ")
                        .take(MAX_PAGE_EXCERPT_CHARS)
                    if (bodyText.isNotBlank() || metaDesc.isNotBlank()) {
                        collected.add(
                            WebSearchSnippet(
                                title = pageTitle.take(120),
                                url = resp.request.url.toString(),
                                domain = extractDomain(resp.request.url.toString()),
                                snippet = metaDesc.ifBlank { bodyText.take(MAX_SNIPPET_CHARS) },
                                extractedExcerpt = bodyText.ifBlank { metaDesc }
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                // Best-effort direct crawl; ignore unreachable subpaths like /about
            }
        }
        return collected
    }

    private fun rankAndDeduplicateSources(
        rawSources: List<WebSearchSnippet>,
        query: String,
        boostedDomains: Set<String> = emptySet(),
        maxCount: Int
    ): List<WebSearchSnippet> {
        val queryTokens = query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 }
            .toSet()

        val seenCanonicalUrls = HashSet<String>()
        val domainCounts = HashMap<String, Int>()
        val scored = mutableListOf<Pair<Int, WebSearchSnippet>>()

        for (item in rawSources) {
            val canonical = item.url.substringBefore('#').trimEnd('/').lowercase()
            if (!seenCanonicalUrls.add(canonical)) continue
            val currentDomainCount = domainCounts.getOrDefault(item.domain, 0)
            if (currentDomainCount >= 2) continue
            domainCounts[item.domain] = currentDomainCount + 1

            val haystack = "${item.title} ${item.snippet} ${item.domain}".lowercase()
            var score = queryTokens.count { haystack.contains(it) } * 4
            if (item.domain.lowercase() in boostedDomains) score += 20
            if (item.snippet.length >= 80) score += 2
            if (item.extractedExcerpt.isNotBlank()) score += 5
            if (item.domain.endsWith(".gov") || item.domain.endsWith(".edu") || item.domain.contains("wikipedia.org")) {
                score += 2
            }
            scored.add(score to item)
        }

        return scored
            .sortedByDescending { it.first }
            .take(maxCount)
            .map { it.second }
    }

    private fun searchDuckDuckGoLite(query: String): List<WebSearchSnippet> {
        val html = fetchDdgLitePost(query) ?: fetchDdgLiteGet(query) ?: return emptyList()
        return parseDuckDuckGoLiteHtml(html)
    }

    /**
     * Lightweight zero-auth live News RSS feed for breaking news, latest updates, and current events.
     */
    private fun searchGoogleNewsRss(query: String): List<WebSearchSnippet> {
        return try {
            val encoded = URLEncoder.encode(query.take(120), Charsets.UTF_8.name())
            val url = "$GOOGLE_NEWS_RSS_URL?q=$encoded&hl=en-IN&gl=IN&ceid=IN:en"
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", "application/rss+xml, application/xml, text/xml")
                .build()

            val xml = searchClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                resp.body?.string()?.take(180_000) ?: return emptyList()
            }
            val doc = Jsoup.parse(xml, "", org.jsoup.parser.Parser.xmlParser())
            val items = doc.select("item")
            val results = mutableListOf<WebSearchSnippet>()
            for (item in items) {
                if (results.size >= 4) break
                val rawTitle = item.selectFirst("title")?.text()?.trim().orEmpty()
                val link = item.selectFirst("link")?.text()?.trim().orEmpty()
                val sourceEl = item.selectFirst("source")
                val sourceName = sourceEl?.text()?.trim().orEmpty()
                val sourceUrl = sourceEl?.attr("url")?.trim().orEmpty()
                val pubDate = item.selectFirst("pubDate")?.text()?.trim()?.take(22).orEmpty()
                if (rawTitle.isBlank() || !link.startsWith("http")) continue
                val domain = if (sourceUrl.startsWith("http")) {
                    extractDomain(sourceUrl)
                } else {
                    sourceName.lowercase().replace(Regex("[^a-z0-9.-]"), "").ifBlank { "news.google.com" }
                }
                val snippetText = buildString {
                    if (sourceName.isNotBlank()) append("$sourceName: ")
                    append(rawTitle)
                    if (pubDate.isNotBlank()) append(" ($pubDate)")
                }.take(MAX_SNIPPET_CHARS)
                results.add(
                    WebSearchSnippet(
                        title = rawTitle.take(110),
                        url = link,
                        domain = domain,
                        snippet = snippetText,
                        extractedExcerpt = snippetText
                    )
                )
            }
            results
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchWikipediaContext(query: String): WebSearchSnippet? {
        return try {
            val encoded = URLEncoder.encode(query.take(100), Charsets.UTF_8.name())
            val searchUrl = "$WIKI_OPENSEARCH_URL?action=opensearch&search=$encoded&limit=1&namespace=0&format=json"
            val req = Request.Builder()
                .url(searchUrl)
                .get()
                .header("User-Agent", SOREN_RESEARCH_AGENT)
                .build()

            val hitTitle: String? = searchClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val arr = JSONArray(body)
                val titles = arr.optJSONArray(1)
                titles?.optString(0)?.takeIf { it.isNotBlank() }
            }
            if (hitTitle.isNullOrBlank()) return null

            val encodedTitle = URLEncoder.encode(hitTitle.replace(' ', '_'), Charsets.UTF_8.name())
            val summaryReq = Request.Builder()
                .url("$WIKI_SUMMARY_URL$encodedTitle")
                .get()
                .header("User-Agent", SOREN_RESEARCH_AGENT)
                .header("Accept", "application/json")
                .build()

            searchClient.newCall(summaryReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string() ?: return null)
                val extract = json.optString("extract").trim()
                if (extract.length < 40) return null
                val pageUrl = json.optJSONObject("content_urls")
                    ?.optJSONObject("desktop")
                    ?.optString("page")
                    ?.takeIf { it.startsWith("http") }
                    ?: "https://en.wikipedia.org/wiki/$encodedTitle"

                WebSearchSnippet(
                    title = "${json.optString("title", hitTitle)} — Wikipedia",
                    url = pageUrl,
                    domain = "en.wikipedia.org",
                    snippet = extract.take(MAX_SNIPPET_CHARS),
                    extractedExcerpt = extract.take(MAX_PAGE_EXCERPT_CHARS)
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetches a live web page directly from the phone and extracts clean readable article text
     * via Jsoup (stripping HTML boilerplate, nav, footer, ads, scripts, and cookie banners).
     */
    private fun fetchCleanPageExcerpt(url: String): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            val html = pageReadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return ""
                val contentType = resp.header("Content-Type").orEmpty()
                if (contentType.isNotBlank() && !contentType.contains("html", ignoreCase = true)) {
                    return ""
                }
                resp.body?.source()?.use { source ->
                    source.request(200_000L)
                    source.buffer.clone().readUtf8(minOf(source.buffer.size, 200_000L))
                }.orEmpty()
            }
            if (html.isBlank()) return ""

            val doc = Jsoup.parse(html, url)
            doc.select("script, style, noscript, nav, footer, header, aside, form, iframe, svg, .ad, .ads, .advertisement, [role=navigation], [role=banner]").remove()

            val container = doc.selectFirst("article")
                ?: doc.selectFirst("main")
                ?: doc.body()

            val paragraphs = container.select("p, li")
                .map { it.text().replace(Regex("\\s+"), " ").trim() }
                .filter {
                    it.length >= 40 &&
                        !it.startsWith("Cookie", ignoreCase = true) &&
                        !it.startsWith("Accept all", ignoreCase = true) &&
                        !it.startsWith("Sign in", ignoreCase = true)
                }

            val metaDesc = doc.selectFirst("meta[name=description], meta[property=og:description]")
                ?.attr("content")
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                .orEmpty()

            val combined = StringBuilder()
            if (metaDesc.length >= 35) {
                combined.append(metaDesc)
            }
            for (p in paragraphs) {
                if (combined.length + p.length + 1 > MAX_PAGE_EXCERPT_CHARS) {
                    val remaining = MAX_PAGE_EXCERPT_CHARS - combined.length
                    if (remaining > 60) {
                        if (combined.isNotEmpty()) combined.append(' ')
                        combined.append(p.take(remaining).trimEnd()).append('…')
                    }
                    break
                }
                if (combined.isNotEmpty()) combined.append(' ')
                combined.append(p)
            }
            combined.toString().trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun sanitizeQuery(raw: String): String {
        return raw.replace(Regex("\\s+"), " ").trim().take(160)
    }

    private fun fetchDdgLitePost(query: String): String? {
        return try {
            val formBody = FormBody.Builder()
                .add("q", query)
                .add("kl", "")
                .build()

            val request = Request.Builder()
                .url(DDG_LITE_URL)
                .post(formBody)
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            searchClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Web search POST HTTP ${response.code}")
                    null
                } else {
                    response.body?.string()
                }
            }
        } catch (_: Exception) {
            Log.w(TAG, "Web search POST failed")
            null
        }
    }

    private fun fetchDdgLiteGet(query: String): String? {
        return try {
            val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
            val request = Request.Builder()
                .url("$DDG_LITE_URL?q=$encoded")
                .get()
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            searchClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        } catch (_: Exception) {
            Log.w(TAG, "Web search GET failed")
            null
        }
    }

    private fun parseDuckDuckGoLiteHtml(html: String): List<WebSearchSnippet> {
        val doc = Jsoup.parse(html, DDG_LITE_URL)
        val results = mutableListOf<WebSearchSnippet>()
        val seenUrls = HashSet<String>()

        val linkElements = doc.select("a.result-link")
        val snippetElements = doc.select("td.result-snippet")

        for (i in 0 until linkElements.size) {
            if (results.size >= DEEP_MAX_RESULTS) break
            val linkEl = linkElements[i]
            val parentRow = linkEl.closest("tr")
            if (parentRow != null && parentRow.classNames().any { it.contains("ad", ignoreCase = true) }) {
                continue
            }

            val title = linkEl.text().trim()
            val rawHref = linkEl.attr("href").trim()
            val cleanUrl = unwrapDuckDuckGoUrl(rawHref)
            if (title.isBlank() || cleanUrl.isBlank() || !seenUrls.add(cleanUrl)) continue

            val adjacentSnippet = parentRow?.nextElementSibling()?.selectFirst("td.result-snippet")?.text()?.trim()
            val indexedSnippet = snippetElements.getOrNull(i)?.text()?.trim()
            val snippetText = (adjacentSnippet ?: indexedSnippet ?: title)
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_SNIPPET_CHARS)

            results.add(
                WebSearchSnippet(
                    title = title.take(110),
                    url = cleanUrl,
                    domain = extractDomain(cleanUrl),
                    snippet = snippetText
                )
            )
        }

        return results
    }

    fun extractDomain(url: String): String {
        return runCatching {
            val host = URI(url).host.orEmpty().lowercase()
            host.removePrefix("www.").removePrefix("m.")
        }.getOrDefault("web")
            .ifBlank { "web" }
    }

    private fun unwrapDuckDuckGoUrl(rawHref: String): String {
        if (rawHref.isBlank()) return ""
        val normalized = when {
            rawHref.startsWith("//") -> "https:$rawHref"
            rawHref.startsWith("/") -> "https://duckduckgo.com$rawHref"
            else -> rawHref
        }
        val uddgMarker = "uddg="
        val idx = normalized.indexOf(uddgMarker)
        if (idx != -1) {
            val start = idx + uddgMarker.length
            val end = normalized.indexOf('&', start).takeIf { it != -1 } ?: normalized.length
            val encoded = normalized.substring(start, end)
            return runCatching {
                URLDecoder.decode(encoded, Charsets.UTF_8.name())
            }.getOrDefault(normalized)
        }
        return if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
            normalized
        } else {
            ""
        }
    }

    private const val MOBILE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val SOREN_RESEARCH_AGENT =
        "SorenAI-OnDeviceResearch/1.0 (Android; Privacy-First Client)"
}

/**
 * Encodes and parses structured Source Cards & Follow-Up suggestions inside local encrypted
 * Room message payloads without altering the Room database schema.
 */
object ResearchMessageFormatter {
    private const val START_MARKER = "\n\n<<<SOREN_RESEARCH_META_V1\n"
    private const val END_MARKER = "\nSOREN_RESEARCH_META_V1>>>"

    fun attachMetadata(
        cleanReply: String,
        dossier: ResearchDossier?
    ): String {
        if (dossier == null || dossier.sources.isEmpty()) return cleanReply
        return try {
            val root = JSONObject().apply {
                put("deep", dossier.mode == SearchMode.DEEP_RESEARCH)
                val sourcesArr = JSONArray()
                dossier.sources.forEach { s ->
                    sourcesArr.put(
                        JSONObject().apply {
                            put("t", s.title)
                            put("u", s.url)
                            put("d", s.domain)
                            put("s", s.snippet)
                        }
                    )
                }
                put("sources", sourcesArr)
                val followArr = JSONArray()
                dossier.followUpSuggestions.forEach { followArr.put(it) }
                put("followUps", followArr)
            }
            cleanReply.trimEnd() + START_MARKER + root.toString() + END_MARKER
        } catch (_: Exception) {
            cleanReply
        }
    }

    fun parse(rawContent: String): ParsedAssistantMessage {
        val startIdx = rawContent.indexOf(START_MARKER)
        if (startIdx == -1) {
            return ParsedAssistantMessage(cleanBody = rawContent)
        }
        val cleanBody = rawContent.substring(0, startIdx).trimEnd()
        val jsonStart = startIdx + START_MARKER.length
        val endIdx = rawContent.indexOf(END_MARKER, jsonStart)
        if (endIdx == -1) {
            return ParsedAssistantMessage(cleanBody = cleanBody)
        }
        return try {
            val root = JSONObject(rawContent.substring(jsonStart, endIdx))
            val isDeep = root.optBoolean("deep", false)
            val sources = mutableListOf<WebSearchSnippet>()
            val sourcesArr = root.optJSONArray("sources")
            if (sourcesArr != null) {
                for (i in 0 until sourcesArr.length()) {
                    val obj = sourcesArr.getJSONObject(i)
                    val url = obj.optString("u")
                    if (url.startsWith("http")) {
                        sources.add(
                            WebSearchSnippet(
                                title = obj.optString("t"),
                                url = url,
                                domain = obj.optString("d").ifBlank { OnDeviceWebSearchClient.extractDomain(url) },
                                snippet = obj.optString("s")
                            )
                        )
                    }
                }
            }
            val followUps = mutableListOf<String>()
            val followArr = root.optJSONArray("followUps")
            if (followArr != null) {
                for (i in 0 until followArr.length()) {
                    val q = followArr.optString(i)
                    if (q.isNotBlank()) followUps.add(q)
                }
            }
            ParsedAssistantMessage(
                cleanBody = cleanBody,
                sources = sources,
                followUps = followUps,
                isDeepResearch = isDeep
            )
        } catch (_: Exception) {
            ParsedAssistantMessage(cleanBody = cleanBody)
        }
    }
}
