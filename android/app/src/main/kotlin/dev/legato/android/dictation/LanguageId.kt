package dev.legato.android.dictation

import android.content.Context
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage

/** The system's language identifier, for the check that holds back a clip heard in the wrong language. */
internal class LanguageId(context: Context) {
    private val context = context.applicationContext

    /**
     * How likely [text] is written in [language] ("pt", "en"), from 0 to 1.
     * Answers 1 whenever the system has no clear opinion, so a phone without a language
     * model never holds a dictation back. Blocking: call it off the main thread.
     */
    fun share(text: String, language: String): Double {
        try {
            val manager = context.getSystemService(TextClassificationManager::class.java) ?: return 1.0
            val detected = manager.textClassifier.detectLanguage(TextLanguage.Request.Builder(text).build())
            var expected = 0f
            var other = 0f
            for (index in 0 until detected.localeHypothesisCount) {
                val locale = detected.getLocale(index)
                val score = detected.getConfidenceScore(locale)
                if (locale.language == language) expected = maxOf(expected, score) else other = maxOf(other, score)
            }
            // Only a confident vote for some other language counts as evidence.
            return if (other >= CONFIDENT) expected.toDouble() else 1.0
        } catch (_: Throwable) {
            return 1.0
        }
    }

    private companion object {
        const val CONFIDENT = 0.7f
    }
}
