package dev.legato.core

/**
 * A word or two gives the speech model little to tell languages apart, and now and then it
 * answers a Portuguese "teste" with "says she". Inserting that is worse than asking again.
 */
object LanguageCheck {
    /**
     * True when a short, low-confidence phrase reads as some other language than the one
     * being dictated. Vocabulary terms count as expected, since they are often English names.
     *
     * [languageShare] is the platform's language identifier: given the text and a language code
     * ("pt", "en"), how likely the text is in that language, from 0 to 1. It is only asked when
     * everything else already points to a doubtful phrase.
     */
    fun soundsLikeAnotherLanguage(
        text: String,
        expected: String,
        durationSeconds: Double,
        confidence: Float,
        vocabulary: List<String>,
        languageShare: (text: String, language: String) -> Double,
    ): Boolean {
        if (expected == "auto" || durationSeconds >= 2 || confidence >= 0.9f) return false
        val key = TextProcessor.normalize(text)
        // One word says too little about its language: "Oi", "Ok", "Commit" and "42" all score
        // as foreign. The drift it guards against comes out as a short phrase ("says she").
        if (letterRuns(text) < 2) return false
        val known = vocabulary.any {
            val term = TextProcessor.normalize(it)
            term.isNotEmpty() && key.contains(term)
        }
        if (known) return false
        return languageShare(text, expected) < 0.1
    }

    private fun letterRuns(text: String): Int {
        var runs = 0
        var inside = false
        for (c in text) {
            val letter = c.isLetter()
            if (letter && !inside) runs += 1
            inside = letter
        }
        return runs
    }
}
