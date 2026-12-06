package dev.legato.core

import dev.legato.core.TextProcessor.AcousticMatch
import org.junit.Assert.assertEquals
import org.junit.Test

class TextProcessorTest {
    @Test fun fixesNearMissesOfVocabulary() {
        val text = TextProcessor.correctVocabulary("abre o claud code e o pensi.", listOf("Claude Code", "Pensy"))
        assertEquals("abre o Claude Code e o Pensy.", text)
    }

    @Test fun joinsSplitTerms() {
        assertEquals("sobe no GitHub", TextProcessor.correctVocabulary("sobe no git hub", listOf("GitHub")))
    }

    @Test fun leavesDifferentWordsAlone() {
        val text = "a cloud está cara, cláudio"
        assertEquals(text, TextProcessor.correctVocabulary(text, listOf("Claude")))
    }

    @Test fun doesNotMatchAcrossPunctuation() {
        val text = "falei com o git. Hub é outra coisa"
        assertEquals(text, TextProcessor.correctVocabulary(text, listOf("GitHub")))
    }

    @Test fun keepsPunctuationAroundATerm() {
        assertEquals("(Claude Code), ok", TextProcessor.correctVocabulary("(claud code), ok", listOf("Claude Code")))
        assertEquals("... --", TextProcessor.correctVocabulary("... --", listOf("Claude")))
    }

    @Test fun replacementsAreWholeWord() {
        val rules = listOf(Replacement(from = "pr", to = "pull request"))
        assertEquals(
            "abre um pull request para o projeto",
            TextProcessor.applyReplacements("abre um PR para o projeto", rules))
        assertEquals("sempre", TextProcessor.applyReplacements("sempre", rules))
    }

    @Test fun replacementsAreLiteral() {
        val rules = listOf(Replacement(from = "c++", to = "$1 \\x"), Replacement(from = "  ", to = "x"))
        assertEquals("uso $1 \\x aqui", TextProcessor.applyReplacements("uso C++ aqui", rules))
        val accents = listOf(Replacement(from = "ÉPICO", to = "epic"))
        assertEquals("um epic", TextProcessor.applyReplacements("um épico", accents))
    }

    @Test fun acousticMatchesFixNonWordsOnly() {
        val words = setOf("o", "servidor", "da", "caiu", "de", "novo", "pensou")
        val matches = listOf(
            AcousticMatch("contabu", "Contabo", 4.8f),
            AcousticMatch("caiu de", "Claude", 3f),
        )
        val text = TextProcessor.applyAcousticMatches(matches, "O servidor da contabu caiu de novo.") { it in words }
        assertEquals("O servidor da Contabo caiu de novo.", text)
    }

    @Test fun acousticMatchesNeedAClearMargin() {
        val matches = listOf(AcousticMatch("Pense", "Pensy", 0.2f))
        assertEquals("No canal da Pense.", TextProcessor.applyAcousticMatches(matches, "No canal da Pense.") { false })
    }

    @Test fun acousticMatchesKeepPunctuationAndOrder() {
        val matches = listOf(
            AcousticMatch("Cloud Code", "Claude Code", 6f),
            AcousticMatch("contáble.", "Contabo", 10f),
        )
        val text = TextProcessor.applyAcousticMatches(
            matches, "Fala com o Cloud Code sobre o deploy na contáble.") { false }
        assertEquals("Fala com o Claude Code sobre o deploy na Contabo.", text)
    }

    @Test fun acousticMatchesApplyInAnyOrder() {
        val matches = listOf(AcousticMatch("contabu", "Contabo", 5f), AcousticMatch("pensi", "Pensy", 5f))
        assertEquals("Pensy e Contabo", TextProcessor.applyAcousticMatches(matches, "pensi e contabu") { false })
    }

    @Test fun acousticMatchesLeaveDeliberateNamesAlone() {
        val matches = listOf(AcousticMatch("GitHub", "GitLab", 4f))
        assertEquals("Abre no GitHub.", TextProcessor.applyAcousticMatches(matches, "Abre no GitHub.") { false })
    }

    @Test fun acousticMatchesLeaveKnownNamesAlone() {
        // As the dictionary answers: names only capitalized, "Code" too, since it is English.
        val words = setOf("o", "e", "com", "Artur", "Code")
        val isWord = { word: String -> word in words }
        val artur = listOf(AcousticMatch("o Artur,", "OAuth", 5f))
        val text = "Falei com o Vitor, o Artur, e o Gustavo."
        assertEquals(text, TextProcessor.applyAcousticMatches(artur, text, isWord = isWord))
        val claude = listOf(AcousticMatch("Clobe Code", "Claude Code", 5f))
        assertEquals(
            "Abre o Claude Code.",
            TextProcessor.applyAcousticMatches(claude, "Abre o Clobe Code.", isWord = isWord))
    }

    @Test fun processTrimsAndAddsSpace() {
        assertEquals("oi tudo bem ", TextProcessor.process("  oi tudo bem \n", emptyList(), emptyList(), true))
        assertEquals("oi tudo bem", TextProcessor.process("  oi tudo bem \n", emptyList(), emptyList(), false))
        assertEquals("", TextProcessor.process("   ", emptyList(), emptyList(), true))
    }

    @Test fun normalizeFoldsAccentsAndCase() {
        assertEquals("joaocafe42", TextProcessor.normalize("João, Café-42!"))
        assertEquals(3, TextProcessor.levenshtein("kitten", "sitting"))
        assertEquals(4, TextProcessor.levenshtein("", "abcd"))
    }
}
