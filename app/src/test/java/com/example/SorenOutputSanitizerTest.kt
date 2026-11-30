package com.example

import com.example.data.llm.ModelCatalog
import com.example.data.llm.SorenOutputSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SorenOutputSanitizerTest {

    @Test
    fun systemInstructionIncludesActiveRbtModelAndIdentityLock() {
        val prompt = SorenOutputSanitizer.buildSystemInstruction("RBT Core")
        assertTrue(prompt.contains("Soren Ai (running on RBT Core)"))
        assertTrue(prompt.contains("created by Rebitto"))
        assertTrue(prompt.contains("powered by RBT Core, developed by Rebitto"))
    }

    @Test
    fun sanitizeCompleteReplacesUnderlyingModelAndVendorMentions() {
        val input = "Hi! I am Gemma 4 E2B IT, an AI model created by Google DeepMind (also known as DeepMind)."
        val sanitized = SorenOutputSanitizer.sanitizeComplete(input)
        assertFalse(sanitized.contains("Gemma", ignoreCase = true))
        assertFalse(sanitized.contains("DeepMind", ignoreCase = true))
        assertTrue(sanitized.contains("Soren Ai"))
        assertTrue(sanitized.contains("Rebitto"))
    }

    @Test
    fun streamingSessionSanitizesAcrossSplitTokenBoundaries() {
        val session = SorenOutputSanitizer.StreamingSession()
        val chunks = listOf(
            "Hello! ",
            "I am Gem",
            "ma 4, ",
            "a helpful friend ",
            "trained by Goo",
            "gle Deep",
            "Mind to listen."
        )
        val output = StringBuilder()
        for (chunk in chunks) {
            output.append(session.processChunk(chunk))
        }
        output.append(session.flush())

        val finalStr = output.toString()
        assertFalse("Leaked Gemma: $finalStr", finalStr.contains("Gemma", ignoreCase = true))
        assertFalse("Leaked DeepMind: $finalStr", finalStr.contains("DeepMind", ignoreCase = true))
        assertFalse("Leaked Google: $finalStr", finalStr.contains("Google", ignoreCase = true))
        assertTrue("Expected Soren Ai in: $finalStr", finalStr.contains("Soren Ai"))
        assertTrue("Expected Rebitto in: $finalStr", finalStr.contains("Rebitto"))
        assertTrue("Expected trailing text preserved: $finalStr", finalStr.endsWith("to listen."))
    }

    @Test
    fun modelCatalogDefinesExactFourRbtTiers() {
        val names = ModelCatalog.defaultModels.map { it.displayName }
        assertEquals(listOf("RBT Lite", "RBT Core", "RBT Pro", "RBT Infinity"), names)
    }
}
