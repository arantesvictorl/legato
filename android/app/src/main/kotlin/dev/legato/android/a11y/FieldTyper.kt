package dev.legato.android.a11y

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.text.InputType
import android.text.Spanned
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.annotation.RequiresApi
import dev.legato.android.R
import dev.legato.android.dictation.TextSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Finds the text field the user is in and types into it. */
internal class FieldTyper(private val service: AccessibilityService) {
    private val handler = Handler(Looper.getMainLooper())

    /**
     * The node that holds the keyboard focus, or null when the app does not expose one.
     * [deep] also walks the window's nodes when the system cannot name the focus; that is
     * slow, so it is kept for the moment of typing.
     */
    fun focusedField(deep: Boolean): AccessibilityNodeInfo? {
        try {
            service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
        } catch (_: Throwable) {
        }
        val root: AccessibilityNodeInfo? = try {
            service.rootInActiveWindow
        } catch (_: Throwable) {
            null
        }
        if (root == null) return null
        try {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
        } catch (_: Throwable) {
        }
        return if (deep) search(root, orOnlyField = false) else null
    }

    /** The app the focused field belongs to. */
    fun focusedPackage(): String? {
        focusedField(deep = false)?.packageName?.toString()?.let { return it }
        return try {
            service.rootInActiveWindow?.packageName?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Types [text] at the cursor of the focused field. Safe from any thread: off the main
     * thread it hops there and waits. False means nothing was typed.
     */
    fun insert(text: String): Boolean {
        if (text.isEmpty()) return true
        if (Looper.myLooper() == Looper.getMainLooper()) return insertNow(text)
        val done = CountDownLatch(1)
        val typed = AtomicBoolean(false)
        handler.post {
            try {
                typed.set(insertNow(text))
            } catch (_: Throwable) {
            } finally {
                done.countDown()
            }
        }
        return try {
            done.await(INSERT_TIMEOUT_SECONDS, TimeUnit.SECONDS) && typed.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /**
     * True when the field being typed into is a password. The keyboard's own description
     * of the field is asked first: it is right even when the app's focused node is a
     * container and not the field itself.
     */
    fun inPasswordField(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && editorIsPassword()) return true
        return focusedField(deep = false)?.isPassword == true
    }

    private fun insertNow(text: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            when (commit(text)) {
                Commit.TYPED -> return true
                Commit.PASSWORD -> return false
                Commit.NO_CONNECTION -> Unit
            }
        }

        val focus = focusedField(deep = true)
        if (focus != null) {
            try {
                focus.refresh()
            } catch (_: Throwable) {
            }
            if (focus.isPassword) return false
        }
        val node = if (focus != null && canType(focus)) focus else findField(focus)
        if (node == null) {
            if (focus == null) {
                Log.i(TAG, "insert: no focused field")
            } else {
                Log.i(TAG, "insert: ${focus.className} in ${focus.packageName} is not editable")
            }
            return false
        }
        if (node !== focus) {
            try {
                node.refresh()
            } catch (_: Throwable) {
            }
            if (node.isPassword) return false
        }
        val setsText = supports(node, AccessibilityNodeInfo.ACTION_SET_TEXT)
        val pastes = supports(node, AccessibilityNodeInfo.ACTION_PASTE)

        val current = currentText(node)
        // Setting the text rewrites the whole field as plain text, which would drop the
        // mentions, chips and formatting of a rich editor. So it is only for fields with
        // nothing to lose; everywhere else the paste, which the field does itself.
        val plain = current.isEmpty() || (current.length <= MAX_REWRITE && !isRich(node))
        if (plain && splice(node, current, text)) {
            Log.i(TAG, "insert: set text")
            return true
        }
        val pasted = paste(node, text)
        if (pasted) Log.i(TAG, "insert: paste")
        Log.i(TAG, "insert: ${node.className} editable=${node.isEditable} setText=$setsText paste=$pastes pasted=$pasted")
        return pasted
    }

    private enum class Commit { TYPED, PASSWORD, NO_CONNECTION }

    /**
     * Types through the field's own input connection, as a keyboard does: at the cursor,
     * keeping what is in the field, without the clipboard and without having to find the
     * field's node.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun commit(text: String): Commit {
        try {
            val input = service.inputMethod ?: return Commit.NO_CONNECTION
            if (!input.currentInputStarted) return Commit.NO_CONNECTION
            val connection = input.currentInputConnection ?: return Commit.NO_CONNECTION
            if (isPassword(input.currentInputEditorInfo)) return Commit.PASSWORD
            connection.commitText(text, 1, null)
            Log.i(TAG, "insert: typed through the input connection")
            return Commit.TYPED
        } catch (failure: Throwable) {
            Log.i(TAG, "insert: input connection failed: ${failure.javaClass.simpleName}")
            return Commit.NO_CONNECTION
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun editorIsPassword(): Boolean = try {
        val input = service.inputMethod
        input != null && input.currentInputStarted && isPassword(input.currentInputEditorInfo)
    } catch (_: Throwable) {
        false
    }

    private fun isPassword(editor: EditorInfo?): Boolean {
        val type = editor?.inputType ?: return false
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private fun canType(node: AccessibilityNodeInfo): Boolean =
        node.isEditable ||
            supports(node, AccessibilityNodeInfo.ACTION_SET_TEXT) ||
            supports(node, AccessibilityNodeInfo.ACTION_PASTE)

    /**
     * Some apps (Compose ones among them) report a container as the input focus. The real
     * field is then below it, or elsewhere in the window in front.
     */
    private fun findField(focus: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (focus != null) search(focus, orOnlyField = false)?.let { return it }
        val root = try {
            service.rootInActiveWindow
        } catch (_: Throwable) {
            null
        }
        return if (root == null) null else search(root, orOnlyField = true)
    }

    /** True when rewriting [node] as plain text would lose something. */
    private fun isRich(node: AccessibilityNodeInfo): Boolean {
        val content = node.text
        if (content is Spanned && content.getSpans(0, content.length, Any::class.java).isNotEmpty()) return true
        // Fields of a web page: rewriting replaces the whole editable element.
        try {
            if (node.extras?.containsKey(CHROME_ROLE) == true) return true
            var parent = node.parent
            var depth = 0
            while (parent != null && depth < MAX_PARENTS) {
                if (parent.className?.toString() == WEB_VIEW) return true
                parent = parent.parent
                depth += 1
            }
        } catch (_: Throwable) {
        }
        return false
    }

    private fun supports(node: AccessibilityNodeInfo, action: Int): Boolean = try {
        node.actionList.any { it.id == action }
    } catch (_: Throwable) {
        false
    }

    private fun currentText(node: AccessibilityNodeInfo): String {
        // An empty field reports its placeholder as its text.
        if (node.isShowingHintText) return ""
        return node.text?.toString() ?: ""
    }

    /** Rewrites the field with [text] in place of the selection and leaves the cursor after it. */
    private fun splice(node: AccessibilityNodeInfo, current: String, text: String): Boolean {
        val length = current.length
        var start = node.textSelectionStart
        var end = node.textSelectionEnd
        if (start < 0 || end < 0) {
            // No cursor reported: the text goes to the end.
            start = length
            end = length
        }
        if (start > end) {
            val swap = start
            start = end
            end = swap
        }
        start = start.coerceIn(0, length)
        end = end.coerceIn(0, length)

        val result = StringBuilder(length + text.length)
            .append(current, 0, start)
            .append(text)
            .append(current, end, length)
            .toString()
        val arguments = Bundle()
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, result)
        val set = try {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        } catch (_: Throwable) {
            false
        }
        if (!set) {
            Log.i(TAG, "insert: set text refused, selection ${node.textSelectionStart}..${node.textSelectionEnd}, ${length} chars")
            return false
        }

        // Fields put the cursor wherever they like after a rewrite; ask for it back.
        val cursor = start + text.length
        val selection = Bundle()
        selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
        selection.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        try {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
        } catch (_: Throwable) {
        }
        return true
    }

    private fun paste(node: AccessibilityNodeInfo, text: String): Boolean {
        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        // Android only lets the app in front read the clipboard, so this is usually null
        // and there is nothing to put back: the dictated text then stays on the clipboard.
        val previous = try {
            clipboard.primaryClip
        } catch (_: Throwable) {
            null
        }
        try {
            val label = service.getString(R.string.dictation_clip_label)
            val clip = ClipData.newPlainText(label, text)
            // Keeps the dictation out of the system's clipboard preview and keyboard histories.
            val extras = PersistableBundle()
            extras.putBoolean(EXTRA_IS_SENSITIVE, true)
            clip.description.extras = extras
            clipboard.setPrimaryClip(clip)
        } catch (_: Throwable) {
            return false
        }
        val pasted = try {
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Throwable) {
            false
        }
        if (pasted && previous != null) {
            // The app reads the clipboard a moment after the action; restoring sooner
            // would paste the old clip.
            handler.postDelayed({
                try {
                    clipboard.setPrimaryClip(previous)
                } catch (_: Throwable) {
                }
            }, RESTORE_CLIP_MS)
        } else if (pasted && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            // What the user had copied is gone; say so. From Android 13 the system shows
            // its own notice when the clipboard changes.
            try {
                Toast.makeText(service, R.string.typed_with_clipboard, Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {
            }
        }
        return pasted
    }

    /**
     * For apps whose focus the system cannot name or names wrongly: the focused editable
     * node under [root]. With [orOnlyField], failing that, the only field there is.
     */
    private fun search(root: AccessibilityNodeInfo, orOnlyField: Boolean): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var only: AccessibilityNodeInfo? = null
        var fields = 0
        while (queue.isNotEmpty() && visited < MAX_SEARCH) {
            val node = queue.removeFirst()
            visited += 1
            if (node.isEditable) {
                if (node.isFocused) return node
                if (orOnlyField && supports(node, AccessibilityNodeInfo.ACTION_SET_TEXT)) {
                    fields += 1
                    only = node
                }
            }
            for (index in 0 until node.childCount) {
                val child = try {
                    node.getChild(index)
                } catch (_: Throwable) {
                    null
                }
                if (child != null) queue.add(child)
            }
        }
        // Cut short, there may be more fields than were seen.
        return if (fields == 1 && queue.isEmpty()) only else null
    }

    companion object {
        private const val TAG = "Legato"
        private const val INSERT_TIMEOUT_SECONDS = 3L
        private const val RESTORE_CLIP_MS = 700L
        private const val MAX_REWRITE = 4000
        private const val MAX_SEARCH = 600
        private const val MAX_PARENTS = 40
        private const val WEB_VIEW = "android.webkit.WebView"
        private const val CHROME_ROLE = "AccessibilityNodeInfo.chromeRole"
        // ClipDescription.EXTRA_IS_SENSITIVE, which only has a name from API 33.
        private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}

/**
 * The field in front, for one dictation. The package is fixed when the recording starts,
 * since that is the app the user was talking to; the field itself is looked up only when
 * the text arrives, because the node seen at the start may be gone by then.
 */
internal class FieldSink(private val typer: FieldTyper, override val packageName: String?) : TextSink {
    override fun insert(text: String): Boolean = typer.insert(text)
}

/** The field in front, whenever it is asked. Used for retries, which have no recording start. */
internal class LiveFieldSink(private val typer: FieldTyper) : TextSink {
    override val packageName: String? get() = typer.focusedPackage()
    override fun insert(text: String): Boolean = typer.insert(text)
}
