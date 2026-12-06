package dev.legato.core

import java.text.Normalizer
import java.util.UUID
import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
data class Replacement(
    val id: String = UUID.randomUUID().toString(),
    val from: String,
    val to: String,
)

/**
 * Cleans up a raw transcript: fixes vocabulary terms the model nearly got right,
 * then applies the user's literal replacements.
 */
object TextProcessor {
    fun process(
        raw: String, vocabulary: List<String>, replacements: List<Replacement>, trailingSpace: Boolean,
    ): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""
        text = correctVocabulary(text, vocabulary)
        text = applyReplacements(text, replacements)
        return if (trailingSpace) "$text " else text
    }

    /** Whole-word, case-insensitive literal replacement. */
    fun applyReplacements(text: String, replacements: List<Replacement>): String {
        var result = text
        for (item in replacements) {
            val from = item.from.trimBlanks()
            if (from.isEmpty()) continue
            result = wholeWord(from).replace(result) { item.to }
        }
        return result
    }

    /**
     * A vocabulary term that a second listen to the audio found where the transcript has [heard].
     * [margin] is the listener's own comparison: the term's score minus the score of the
     * transcribed words. It is not a pure sound measure; the ordinary-word check in
     * [applyAcousticMatches] is what keeps it honest.
     */
    data class AcousticMatch(val heard: String, val term: String, val margin: Float)

    /**
     * Puts the matched terms into the text, except where the transcript holds ordinary words
     * ([isWord]), a name the model spelled on purpose (a capital inside a word, as in "GitHub",
     * or a name the dictionary knows, as in "Artur"), or a weak match. A real word heard clearly
     * is more often right than a term that happens to sound close: "pensou" must not become
     * "Pensy", "GitHub" must not become "GitLab", nor "o Artur" become "OAuth".
     */
    fun applyAcousticMatches(
        matches: List<AcousticMatch>, text: String, minMargin: Float = 1f, isWord: (String) -> Boolean,
    ): String {
        var result = text
        // The matches come listed by strength, not position, so each one is looked up
        // in the whole text. A repeated mishearing is fixed one occurrence per match, in order.
        for (match in matches) {
            if (match.margin < minMargin) continue
            val heard = match.heard.trim { it.isWhitespace() || it.isPunctuation() }
            val spelled = splitWords(heard)
            val words = spelled.map { it.lowercase() }
            if (words.isEmpty() || words.all(isWord)) continue
            val deliberateName = spelled.any { word ->
                word.zipWithNext().any { (a, b) -> a.isLowerCase() && b.isUpperCase() }
            }
            if (deliberateName) continue
            // A known name is a capitalized word the dictionary accepts only capitalized. Words the
            // term keeps, like "Code" in "Claude Code", are not being replaced and do not count.
            val kept = match.term.lowercase().split(" ").filter { it.isNotEmpty() }.toSet()
            val knownName = spelled.zip(words).any { (word, lower) ->
                lower !in kept && word.first().isUpperCase() && word.drop(1) == lower.drop(1) &&
                    isWord(word) && !isWord(lower)
            }
            if (knownName) continue
            val found = wholeWord(heard).find(result) ?: continue
            result = result.replaceRange(found.range, match.term)
        }
        return result
    }

    /**
     * Replaces words that are within a small edit distance of a vocabulary term with the term,
     * spelled and cased the way the user wrote it. "cloud code" does not become "Claude Code";
     * "claud code" does.
     */
    fun correctVocabulary(text: String, terms: List<String>, tolerance: Double = 0.2): String {
        val cleaned = terms.map { it.trimBlanks() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return text
        // Longer terms first so "Claude Code" wins over "Claude".
        val targets = cleaned.sortedByDescending { it.length }.map { term ->
            Target(term, normalize(term), term.split(" ").count { it.isNotEmpty() })
        }
        val words = text.split(" ").filter { it.isNotEmpty() }.map { Word.parse(it) }.toMutableList()
        var index = 0
        while (index < words.size) {
            for (target in targets) {
                // Try the term's own word count first, then one word fewer or more, and keep the closest.
                var bestSize = 0
                var bestScore = Double.MAX_VALUE
                for (size in intArrayOf(target.words, target.words - 1, target.words + 1)) {
                    if (size < 1 || index + size > words.size) continue
                    val window = words.subList(index, index + size)
                    // Punctuation inside the window means it spans two phrases.
                    if (window.dropLast(1).any { it.trailing.isNotEmpty() } ||
                        window.drop(1).any { it.leading.isNotEmpty() }
                    ) continue
                    val key = normalize(window.joinToString("") { it.core })
                    if (key.isEmpty()) continue
                    val score = distance(key, target.key) ?: continue
                    if (score > tolerance) continue
                    // If the match is as good without the first word, that word is a neighbour:
                    // leave it for the next position.
                    if (size > 1) {
                        val inner = distance(normalize(window.drop(1).joinToString("") { it.core }), target.key)
                        if (inner != null && inner <= score) continue
                    }
                    if (bestSize == 0 || score < bestScore) {
                        bestSize = size
                        bestScore = score
                    }
                }
                if (bestSize > 0) {
                    val merged = Word(words[index].leading, target.term, words[index + bestSize - 1].trailing)
                    repeat(bestSize) { words.removeAt(index) }
                    words.add(index, merged)
                    break
                }
            }
            index += 1
        }
        return words.joinToString(" ") { it.text }
    }

    private class Target(val term: String, val key: String, val words: Int)

    private class Word(val leading: String, val core: String, val trailing: String) {
        val text: String get() = leading + core + trailing

        companion object {
            fun parse(raw: String): Word {
                val lead = raw.takeWhile { !it.isLetterOrDigit() }
                val rest = raw.drop(lead.length)
                val trail = rest.takeLastWhile { !it.isLetterOrDigit() }
                return Word(lead, rest.dropLast(trail.length), trail)
            }
        }
    }

    /** Lowercased, without accents, letters and digits only. */
    fun normalize(value: String): String {
        val folded = Normalizer.normalize(value, Normalizer.Form.NFD)
        val out = StringBuilder(folded.length)
        for (c in folded) {
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            if (c.isLetterOrDigit()) out.append(c.lowercaseChar())
        }
        return out.toString()
    }

    /** Edit distance as a share of the longer string, or null when the two are not comparable. */
    private fun distance(a: String, b: String): Double? {
        if (a == b) return 0.0
        val longest = maxOf(a.length, b.length)
        // Short terms only match exactly: one edit on a four-letter word is a different word.
        if (longest < 5 || abs(a.length - b.length) > 2) return null
        return levenshtein(a, b).toDouble() / longest
    }

    fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    /** The runs of letters and digits in [text]. */
    internal fun splitWords(text: String): List<String> {
        val words = ArrayList<String>()
        val current = StringBuilder()
        for (c in text) {
            if (c.isLetterOrDigit()) {
                current.append(c)
            } else if (current.isNotEmpty()) {
                words.add(current.toString())
                current.setLength(0)
            }
        }
        if (current.isNotEmpty()) words.add(current.toString())
        return words
    }

    private fun wholeWord(literal: String): Regex = Regex(
        "(?<![\\p{L}\\p{N}])" + Regex.escape(literal) + "(?![\\p{L}\\p{N}])",
        // On the JVM this option folds case for accented letters too.
        RegexOption.IGNORE_CASE,
    )

    private fun Char.isPunctuation(): Boolean = when (Character.getType(this).toByte()) {
        Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
        Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION -> true
        else -> false
    }
}

/** Trims spaces and tabs but keeps line breaks. */
internal fun String.trimBlanks(): String = trim { it.isWhitespace() && it != '\n' && it != '\r' }
