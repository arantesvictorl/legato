package dev.legato.android.a11y

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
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
        return if (deep) searchFocused(root) else null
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

    private fun insertNow(text: String): Boolean {
        val node = focusedField(deep = true)
        if (node == null) {
            Log.i(TAG, "insert: no focused field")
            return false
        }
        try {
            node.refresh()
        } catch (_: Throwable) {
        }
        if (node.isPassword) return false
        val setsText = supports(node, AccessibilityNodeInfo.ACTION_SET_TEXT)
        val pastes = supports(node, AccessibilityNodeInfo.ACTION_PASTE)
        if (!node.isEditable && !setsText && !pastes) {
            Log.i(TAG, "insert: ${node.className} in ${node.packageName} is not editable")
            return false
        }

        val current = currentText(node)
        // Setting the text rewrites the whole field. In a long document that is a lot to
        // get wrong (and drops its formatting), so there the paste goes first.
        if (current.length <= MAX_REWRITE && splice(node, current, text)) return true
        val pasted = paste(node, text)
        Log.i(TAG, "insert: ${node.className} editable=${node.isEditable} setText=$setsText paste=$pastes pasted=$pasted")
        return pasted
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
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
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
        }
        return pasted
    }

    /** Last resort for apps whose focus the system cannot find: look for a focused editable node. */
    private fun searchFocused(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_SEARCH) {
            val node = queue.removeFirst()
            visited += 1
            if (node.isFocused && node.isEditable) return node
            for (index in 0 until node.childCount) {
                val child = try {
                    node.getChild(index)
                } catch (_: Throwable) {
                    null
                }
                if (child != null) queue.add(child)
            }
        }
        return null
    }

    companion object {
        private const val TAG = "Legato"
        private const val INSERT_TIMEOUT_SECONDS = 3L
        private const val RESTORE_CLIP_MS = 700L
        private const val MAX_REWRITE = 4000
        private const val MAX_SEARCH = 600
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
