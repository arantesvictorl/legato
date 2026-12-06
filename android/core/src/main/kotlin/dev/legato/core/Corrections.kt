package dev.legato.core

/** Spots the user fixing a word Legato typed, which is the surest sign of a term worth learning. */
object Corrections {
    /** The words the model wrote and what the user typed over them. */
    data class Correction(val heard: String, val typed: String)

    /**
     * Compares a text field right after a dictation was inserted ([before]) with the same field
     * later ([after]). Returns the words the model wrote and what the user typed over them, when
     * that one edit sits inside the dictation, is a few words long, is spelled like what it
     * replaced, and turns it into something that is not ordinary language ([isWord]).
     */
    fun find(pasted: String, before: String, after: String, isWord: (String) -> Boolean): Correction? {
        val dictation = pasted.trim()
        if (dictation.isEmpty()) return null
        val lower = before.lastIndexOf(dictation)
        if (lower < 0) return null
        val upper = lower + dictation.length

        var start = 0
        while (start < before.length && start < after.length && before[start] == after[start]) start += 1
        var tail = 0
        while (tail < before.length - start && tail < after.length - start &&
            before[before.length - 1 - tail] == after[after.length - 1 - tail]
        ) tail += 1
        // Widen the edit to whole words. Both sides share the text around it, so they widen alike.
        while (start > 0 && before[start - 1].isLetterOrDigit()) start -= 1
        while (tail > 0 && before[before.length - tail].isLetterOrDigit()) tail -= 1

        if (start < lower || before.length - tail > upper) return null

        val heard = before.substring(start, before.length - tail).trimBlanks()
        val typed = after.substring(start, after.length - tail).trimBlanks()
        val heardWords = heard.split(" ").count { it.isNotEmpty() }
        val typedWords = typed.split(" ").count { it.isNotEmpty() }
        if (heardWords !in 1..3 || typedWords !in 1..3 || typed.any { it == '\n' || it == '\r' }) return null
        val a = TextProcessor.normalize(heard)
        val b = TextProcessor.normalize(typed)
        if (a == b || b.length < 3) return null
        // A rewrite, not a respelling: "contabu" to "Contabo" counts, "isso" to "aquilo" does not.
        val distance = TextProcessor.levenshtein(a, b).toDouble() / maxOf(a.length, b.length)
        if (distance > 0.6) return null
        val words = TextProcessor.splitWords(typed).map { it.lowercase() }
        if (words.isEmpty() || words.all(isWord)) return null
        return Correction(heard, typed)
    }
}
