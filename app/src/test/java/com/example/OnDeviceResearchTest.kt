package com.example

import com.example.data.llm.SorenOutputSanitizer
import com.example.data.local.ChatMessage
import com.example.data.local.PersonalMemoryExtractor
import com.example.data.search.OnDeviceWebSearchClient
import com.example.data.search.ResearchMessageFormatter
import com.example.data.search.SearchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceResearchTest {

    @Test
    fun resolveEffectiveMode_autoDetectsPeopleBrandsFollowUpsAndDeepResearch() {
        assertEquals(
            SearchMode.WEB_SEARCH,
            OnDeviceWebSearchClient.resolveEffectiveMode(SearchMode.AUTO, "What is the weather in Tokyo today?")
        )
        assertEquals(
            SearchMode.WEB_SEARCH,
            OnDeviceWebSearchClient.resolveEffectiveMode(SearchMode.AUTO, "Abhishek Kumar OnyXplus")
        )
        assertEquals(
            SearchMode.WEB_SEARCH,
            OnDeviceWebSearchClient.resolveEffectiveMode(SearchMode.AUTO, "search please")
        )
        assertEquals(
            SearchMode.DEEP_RESEARCH,
            OnDeviceWebSearchClient.resolveEffectiveMode(SearchMode.AUTO, "Compare OLED vs Mini-LED pros and cons")
        )
        assertEquals(
            SearchMode.AUTO,
            OnDeviceWebSearchClient.resolveEffectiveMode(SearchMode.AUTO, "I am feeling a little overwhelmed tonight")
        )
        assertEquals(
            SearchMode.DEEP_RESEARCH,
            OnDeviceWebSearchClient.resolveEffectiveMode(SearchMode.DEEP_RESEARCH, "Hello friend")
        )
    }

    @Test
    fun rewriteStandaloneQueries_usesRecentChatContextAndNeverSearchesSearchPlease() {
        val recentHistory = listOf(
            ChatMessage(
                id = "1",
                sessionId = "s1",
                role = "user",
                content = "Do you know Abhishek Kumar OnyXplus?",
                attachmentName = null,
                attachmentMimeType = null,
                createdAtMillis = 1L
            ),
            ChatMessage(
                id = "2",
                sessionId = "s1",
                role = "model",
                content = "Let me check what I can find.",
                attachmentName = null,
                attachmentMimeType = null,
                createdAtMillis = 2L
            )
        )

        val rewritten = OnDeviceWebSearchClient.rewriteStandaloneQueries(
            rawPrompt = "search please",
            recentHistory = recentHistory,
            isDeepResearch = false
        )
        assertTrue(rewritten.isNotEmpty())
        assertTrue(rewritten.first().contains("Abhishek Kumar OnyXplus", ignoreCase = true))
        assertFalse(rewritten.any { it.equals("search please", ignoreCase = true) })
    }

    @Test
    fun buildFanOutQueries_generatesThreeDistinctMultiAngleQueries() {
        val quickQueries = OnDeviceWebSearchClient.buildFanOutQueries("Bitcoin price today", isDeepResearch = false)
        assertEquals(3, quickQueries.size)
        assertEquals(3, quickQueries.distinct().size)
        assertEquals("Bitcoin price today", quickQueries.first())

        val deepQueries = OnDeviceWebSearchClient.buildFanOutQueries("Compare Snapdragon vs Dimensity", isDeepResearch = true)
        assertEquals(3, deepQueries.size)
        assertEquals(3, deepQueries.distinct().size)
        assertTrue(deepQueries[1].contains("comparison", ignoreCase = true))
    }

    @Test
    fun extractDomain_stripsWwwAndMobilePrefixes() {
        assertEquals("en.wikipedia.org", OnDeviceWebSearchClient.extractDomain("https://en.wikipedia.org/wiki/AI"))
        assertEquals("reuters.com", OnDeviceWebSearchClient.extractDomain("https://www.reuters.com/world/"))
        assertEquals("bbc.com", OnDeviceWebSearchClient.extractDomain("https://m.bbc.com/news"))
    }

    @Test
    fun researchMessageFormatter_handlesPlainMessagesWithoutMetadata() {
        val plain = "I am always here to listen whenever you want to talk."
        val parsed = ResearchMessageFormatter.parse(plain)
        assertEquals(plain, parsed.cleanBody)
        assertTrue(parsed.sources.isEmpty())
        assertTrue(parsed.followUps.isEmpty())
        assertFalse(parsed.isDeepResearch)
    }

    @Test
    fun personalMemoryExtractor_extractsNamePreferencesAndExplicitNotes() {
        val extracted = PersonalMemoryExtractor.extractFromUserPrompt(
            "My name is Aarav and I love playing cricket. Remember that I prefer short replies."
        )
        assertTrue(extracted.any { it.category == "Name" && it.fact.contains("Aarav") })
        assertTrue(extracted.any { it.category == "Note" && it.fact.contains("short replies", ignoreCase = true) })
    }

    @Test
    fun systemInstruction_usesUnifiedPersonalAssistantAndForbidsNoInternetRefusal() {
        val assistantPrompt = SorenOutputSanitizer.buildSystemInstruction(
            activeRbtModel = "RBT Core"
        )
        assertTrue(assistantPrompt.contains("Personal AI Assistant", ignoreCase = true))
        assertTrue(assistantPrompt.contains("NEVER say 'I don't have access to the live internet'", ignoreCase = true))
    }
}
