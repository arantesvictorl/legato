package dev.legato.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CorrectionsTest {
    private val words = setOf("o", "servidor", "da", "caiu", "de", "novo", "isso", "aquilo", "fala", "com", "a")
    private fun find(pasted: String, before: String, after: String) =
        Corrections.find(pasted, before, after) { it in words }

    @Test fun learnsATermTypedOverAMishearing() {
        val pasted = "O servidor da contabu caiu de novo. "
        val found = find(pasted, "Oi! $pasted", "Oi! O servidor da Contabo caiu de novo. ")
        assertEquals(Corrections.Correction("contabu", "Contabo"), found)
    }

    @Test fun learnsAPartialRetype() {
        // Only the last letters were retyped; the whole word is what counts.
        val found = find("fala com a vertex", "fala com a vertex", "fala com a Vertyx")
        assertEquals("vertex", found?.heard)
        assertEquals("Vertyx", found?.typed)
    }

    @Test fun ignoresOrdinaryRewordingAndEditsOutsideTheDictation() {
        assertNull(find("isso caiu", "isso caiu", "aquilo caiu"))
        assertNull(find("o servidor caiu", "Contabu: o servidor caiu", "Contabo: o servidor caiu"))
        assertNull(find("o servidor caiu", "o servidor caiu", "o servidor caiu de novo"))
        assertNull(find("o servidor caiu", "o servidor caiu", ""))
        assertNull(find("", "abc", "abd"))
        assertNull(find("o servidor caiu", "outra coisa", "outra coisa aqui"))
        assertNull(find("fala com a vertex", "fala com a vertex", "fala com a vertex"))
    }
}
