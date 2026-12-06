package dev.legato.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageCheckTest {
    // Stands in for the platform's language identifier.
    private val portuguese = setOf("teste", "sim", "uh", "dois", "três", "oi", "tchau")
    private var asked = 0
    private fun share(text: String, language: String): Double {
        asked += 1
        val words = text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        return if (language == "pt" && words.any { it in portuguese }) 0.9 else 0.01
    }

    private fun check(
        text: String, seconds: Double = 1.0, confidence: Float = 0.8f, vocabulary: List<String> = emptyList(),
    ) = LanguageCheck.soundsLikeAnotherLanguage(text, "pt", seconds, confidence, vocabulary, ::share)

    @Test fun flagsShortClipsHeardInAnotherLanguage() {
        assertTrue(check("says she"))
        assertTrue(check("Verlobte sie."))
        assertTrue(check("Fold you see here."))
    }

    @Test fun keepsShortPortuguese() {
        assertFalse(check("Teste."))
        assertFalse(check("Sim.", confidence = 0.5f))
        assertFalse(check("Uh, dois, três."))
    }

    @Test fun neverJudgesASingleWordOrNumber() {
        for (text in listOf("Oi.", "Tchau.", "Ok", "Show.", "Commit.", "Netflix.", "123.", "42")) {
            assertFalse(text, check(text, confidence = 0.5f))
        }
        assertTrue(asked == 0)
    }

    @Test fun trustsLongOrConfidentOrKnownText() {
        assertFalse(check("says she", seconds = 4.0))
        assertFalse(check("says she", confidence = 0.95f))
        assertFalse(check("GitHub", vocabulary = listOf("GitHub")))
        assertFalse(check("open git hub", vocabulary = listOf("", "GitHub")))
        assertFalse(LanguageCheck.soundsLikeAnotherLanguage("says she", "auto", 1.0, 0.5f, emptyList(), ::share))
        assertTrue(asked == 0)
    }
}
