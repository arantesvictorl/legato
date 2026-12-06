package dev.legato.android.dictation

/** Where dictated text goes: the focused text field of whatever app is in front. */
interface TextSink {
    /** Package name of the app that holds the focused field, when known. */
    val packageName: String?

    /**
     * Types [text] at the cursor. Returns false when there was no field to type into;
     * the text then goes to the clipboard instead. Called on the main thread.
     */
    fun insert(text: String): Boolean
}
