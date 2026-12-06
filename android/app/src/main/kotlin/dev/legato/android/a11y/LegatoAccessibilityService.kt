package dev.legato.android.a11y

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import dev.legato.android.Graph
import dev.legato.android.audio.Recorder
import dev.legato.android.ui.pill.PillState
import dev.legato.core.EngineKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Shows the Legato bubble while a keyboard is open and types the dictated text into the
 * field in front. Tap the bubble to dictate hands-free, hold it to talk while holding,
 * drag it to move it.
 *
 * The recording runs in this process. The system keeps an enabled accessibility service
 * bound with its capabilities, so the microphone works from here without a foreground
 * service or a notification.
 */
class LegatoAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val imeBounds = Rect()
    private var scope: CoroutineScope? = null
    private var overlay: BubbleOverlay? = null
    private var typer: FieldTyper? = null
    private var defaultSink: LiveFieldSink? = null
    private var updateAskedAt = -UPDATE_ASK_MS

    private val evaluateNow = Runnable { evaluate() }
    // The keyboard is still sliding when the first events arrive; look again once it has settled.
    private val evaluateSettled = Runnable { evaluate() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Graph.init(application)
        val fields = FieldTyper(this)
        val sink = LiveFieldSink(fields)
        typer = fields
        defaultSink = sink
        Graph.dictation.sink = sink
        overlay = BubbleOverlay(this, host, Graph.dictation.pill, Graph.dictation.levels)

        val running = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = running
        // Both only ask for a fresh look; the decision is made in one place, off their stack.
        running.launch { Graph.settings.flow.collect { requestEvaluate(0) } }
        running.launch { Graph.dictation.pill.collect { requestEvaluate(0) } }

        connectedState.value = true
        requestEvaluate(0)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                requestEvaluate(DEBOUNCE_MS)
                handler.removeCallbacks(evaluateSettled)
                handler.postDelayed(evaluateSettled, SETTLE_MS)
            }
            else -> Unit
        }
    }

    override fun onInterrupt() {
        // Nothing is spoken or vibrated by this service, so there is nothing to interrupt.
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onScreenChanged()
        requestEvaluate(DEBOUNCE_MS)
        handler.removeCallbacks(evaluateSettled)
        handler.postDelayed(evaluateSettled, SETTLE_MS)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutDown()
        super.onDestroy()
    }

    private fun shutDown() {
        connectedState.value = false
        handler.removeCallbacks(evaluateNow)
        handler.removeCallbacks(evaluateSettled)
        scope?.cancel()
        scope = null
        val sink = defaultSink
        if (sink != null) {
            // Without the service there is no bubble to stop a recording, and nowhere to type.
            try {
                Graph.dictation.cancel()
                if (Graph.dictation.sink === sink) Graph.dictation.sink = null
            } catch (_: Throwable) {
            }
        }
        overlay?.destroy()
        overlay = null
        typer = null
        defaultSink = null
    }

    // Keyboard

    private fun requestEvaluate(delayMs: Long) {
        handler.removeCallbacks(evaluateNow)
        handler.postDelayed(evaluateNow, delayMs)
    }

    /** Decides, from what is on screen right now, whether the bubble or the pill shows and where. */
    private fun evaluate() {
        val window = overlay ?: return
        val settings = Graph.settings.current
        val keyboard = keyboardBounds()
        // A password is not something to say out loud, and the field would not show it anyway.
        val bubble = keyboard != null && settings.bubbleEnabled && typer?.inPasswordField() != true
        // The pill outlives the keyboard: a dictation in progress is shown until it ends.
        val pillShown = Graph.dictation.pill.value !is PillState.Hidden

        window.setPlacement(settings.bubbleSide, settings.bubbleOffset)
        // Without a keyboard the last known edge stays, so a pill on screen does not jump.
        if (keyboard != null || !window.isShowing) window.setKeyboard(keyboard)
        window.update(visible = bubble || pillShown, bubble = bubble)
    }

    /** Where the soft keyboard is, in screen pixels, or null when none is open. */
    private fun keyboardBounds(): Rect? {
        val list = try {
            windows
        } catch (_: Throwable) {
            null
        }
        if (list == null) return null
        for (window in list) {
            if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            window.getBoundsInScreen(imeBounds)
            if (!imeBounds.isEmpty) return imeBounds
        }
        return null
    }

    // Bubble

    /** What a touch on the bubble or the pill does. */
    private val host = object : OverlayHost {
        override fun isBusy(): Boolean = Graph.dictation.isRecording

        override fun canClose(): Boolean = when (Graph.dictation.pill.value) {
            is PillState.Recording, is PillState.Failed, is PillState.Notice -> true
            is PillState.Hidden, is PillState.Working -> false
        }

        override fun onTap() {
            val dictation = Graph.dictation
            when (val pill = dictation.pill.value) {
                // While an earlier dictation is still being transcribed, the next one can start.
                is PillState.Hidden, is PillState.Working -> begin(handsFree = true)
                is PillState.Recording -> dictation.stop()
                is PillState.Failed -> when {
                    // These are fixed in the app, not by trying again.
                    pill.opensApp || !Recorder.hasPermission(this@LegatoAccessibilityService) || modelMissing() -> {
                        dictation.dismiss()
                        openApp()
                    }
                    // Only the failure on screen is retried, never an older one.
                    pill.retryId != null -> dictation.retry(pill.retryId)
                    else -> dictation.dismiss()
                }
                is PillState.Notice -> dictation.dismiss()
            }
        }

        override fun onClose() {
            val dictation = Graph.dictation
            if (dictation.isRecording) dictation.cancel() else dictation.dismiss()
        }

        override fun onHoldStart() {
            begin(handsFree = false)
        }

        override fun onHoldEnd() {
            Graph.dictation.stop()
        }

        override fun onMoved(side: String, offset: Float) {
            Graph.settings.update { it.copy(bubbleSide = side, bubbleOffset = offset) }
        }
    }

    /**
     * Starts a recording aimed at the app in front. Without the microphone permission or a
     * speech model the controller says so in the pill, and a tap on that opens Legato.
     */
    private fun begin(handsFree: Boolean) {
        val fields = typer ?: return
        Graph.dictation.start(handsFree, FieldSink(fields, fields.focusedPackage()))
        // This process can live for weeks without the app being opened, so the look for a
        // new release starts here too. The updater spaces its own checks; the hour keeps a
        // pending update from being asked about on every dictation.
        val now = SystemClock.elapsedRealtime()
        if (now - updateAskedAt >= UPDATE_ASK_MS) {
            updateAskedAt = now
            Graph.updater.check(force = false)
        }
    }

    private fun modelMissing(): Boolean {
        val settings = Graph.settings.current
        return settings.engine == EngineKind.LOCAL && !Graph.models.isDownloaded(settings.localModel)
    }

    private fun openApp() {
        try {
            val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val DEBOUNCE_MS = 60L
        private const val SETTLE_MS = 400L
        private const val UPDATE_ASK_MS = 60L * 60 * 1000

        private val connectedState = MutableStateFlow(false)

        /** True while the system has the service running in this process. */
        val connected: StateFlow<Boolean> = connectedState.asStateFlow()

        /** True when the user has switched the service on in the system's accessibility settings. */
        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, LegatoAccessibilityService::class.java)
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
        }

        /** Opens the system screen where the service is switched on. */
        fun settingsIntent(): Intent =
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
