package dev.legato.android.a11y

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.legato.android.ui.pill.PillState
import dev.legato.core.PressGesture
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/** What the overlay asks of the service that owns it. */
internal interface OverlayHost {
    /** True while a hold cannot start a recording (one is already running). */
    fun isBusy(): Boolean
    /** True while the ✕ next to the pill does something. */
    fun canClose(): Boolean
    fun onTap()
    fun onClose()
    fun onHoldStart()
    fun onHoldEnd()
    /** The user dropped the bubble somewhere else. [offset] is the share of the free height, 0 = top. */
    fun onMoved(side: String, offset: Float)
}

/**
 * The floating window with the bubble or the pill. An accessibility overlay needs no
 * "draw over other apps" permission, and being not focusable it leaves the keyboard and
 * the text field's focus alone. All methods are for the main thread.
 */
internal class BubbleOverlay(
    private val service: AccessibilityService,
    private val host: OverlayHost,
    private val pill: StateFlow<PillState>,
    private val levels: StateFlow<FloatArray>,
) {
    private val windows = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val density = service.resources.displayMetrics.density
    private val model = OverlayModel()
    // A finger resting for the hold wobbles more than the system's tap slop allows.
    private val gesture = PressGesture(slop = ViewConfiguration.get(service).scaledTouchSlop * 1.5f)

    private var root: OverlayRoot? = null
    private var compose: ComposeView? = null
    private var owner: OverlayLifecycleOwner? = null
    private val params = newParams()

    private val screen = Rect()
    private val insets = Rect()
    private var keyboardTop: Int? = null
    private var side = SIDE_RIGHT
    private var offset = 0.35f

    private var hiding = false
    /** The window is being dragged or is gliding to its edge: nothing else may place it. */
    private var moving = false
    private var downOnClose = false
    private var dragLeft = 0
    private var dragTop = 0
    private var glide: ValueAnimator? = null

    private val holdTick = Runnable { perform(gesture.tick(SystemClock.uptimeMillis(), busy())) }

    init {
        model.onPrimary = { host.onTap() }
        model.onClose = { if (host.canClose()) host.onClose() }
        readScreen()
    }

    val isShowing: Boolean get() = root != null && !hiding

    /** Where the bubble rests: the edge it hangs on and how far down the free height. */
    fun setPlacement(side: String, offset: Float) {
        // The drop already placed it; the settings echo must not fight the glide.
        if (moving) return
        this.side = if (side == SIDE_LEFT) SIDE_LEFT else SIDE_RIGHT
        this.offset = if (offset.isNaN()) 0.35f else offset.coerceIn(0f, 1f)
        model.onLeft = this.side == SIDE_LEFT
        place()
    }

    /** The keyboard's top edge in screen pixels, or null when no keyboard is open. */
    fun setKeyboardTop(top: Int?) {
        if (keyboardTop == top) return
        keyboardTop = top
        place()
    }

    /** The screen turned or changed size. */
    fun onScreenChanged() {
        readScreen()
        place()
    }

    /** [visible] shows or hides the window; [bubble] says whether the idle bubble is drawn in it. */
    fun update(visible: Boolean, bubble: Boolean) {
        model.bubbleVisible = bubble
        if (visible) show() else hide()
    }

    /** Takes the window down at once, for when the service goes away. */
    fun destroy() {
        remove()
    }

    // Window

    private fun newParams(): WindowManager.LayoutParams {
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        layout.gravity = Gravity.TOP or Gravity.RIGHT
        layout.title = "Legato"
        // Positions are in whole-screen pixels, so the window must not be shifted by the
        // system bars or a display cutout.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layout.fitInsetsTypes = 0
            layout.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            layout.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return layout
    }

    private fun show() {
        val existing = root
        if (existing != null) {
            if (hiding) {
                hiding = false
                existing.animate().cancel()
                existing.animate().alpha(1f).setDuration(FADE_MS).start()
            }
            return
        }
        // A fresh view tree each time: a composition whose window went away does not
        // reliably come back when the same view is attached again.
        val lifecycle = OverlayLifecycleOwner()
        val content = ComposeView(service)
        content.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        content.setContent { OverlayContent(model, pill, levels) }
        val container = OverlayRoot(service) { event -> onTouch(event) }
        container.setViewTreeLifecycleOwner(lifecycle)
        container.setViewTreeSavedStateRegistryOwner(lifecycle)
        container.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        container.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            // The resting height depends on the window's own height.
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) place()
        }
        container.alpha = 0f

        lifecycle.start()
        readScreen()
        moving = false
        applyResting(estimatedHeight())
        try {
            windows.addView(container, params)
        } catch (_: Throwable) {
            // The service lost its window token (it is being shut down).
            lifecycle.destroy()
            return
        }
        root = container
        compose = content
        owner = lifecycle
        hiding = false
        container.animate().alpha(1f).setDuration(FADE_MS).start()
    }

    private fun hide() {
        val view = root ?: return
        if (hiding) return
        hiding = true
        view.animate().cancel()
        view.animate().alpha(0f).setDuration(FADE_MS).withEndAction { if (hiding) remove() }.start()
    }

    private fun remove() {
        val view = root ?: return
        root = null
        hiding = false
        handler.removeCallbacks(holdTick)
        view.animate().cancel()
        stopGlide()
        moving = false
        // A finger that was holding the bubble will not get to lift: keep what was said.
        if (gesture.cancel() == PressGesture.Action.StopHold) host.onHoldEnd()
        model.pressed = false
        model.closeBounds = null
        try {
            compose?.disposeComposition()
        } catch (_: Throwable) {
        }
        try {
            windows.removeView(view)
        } catch (_: Throwable) {
        }
        owner?.destroy()
        compose = null
        owner = null
    }

    // Placement

    private fun readScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windows.currentWindowMetrics
            screen.set(metrics.bounds)
            val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            insets.set(bars.left, bars.top, bars.right, bars.bottom)
        } else {
            val size = Point()
            @Suppress("DEPRECATION")
            windows.defaultDisplay.getRealSize(size)
            screen.set(0, 0, size.x, size.y)
            insets.set(0, statusBarHeight(), 0, 0)
        }
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun statusBarHeight(): Int {
        val id = service.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) service.resources.getDimensionPixelSize(id) else (24 * density).roundToInt()
    }

    private fun estimatedHeight(): Int = ((BUBBLE_SIZE_DP + 2 * OVERLAY_PADDING_DP) * density).roundToInt()

    private fun topLimit(): Int = insets.top

    /** The lowest the window's bottom edge may go: the keyboard's top, or the screen's bottom bar. */
    private fun bottomLimit(): Int {
        val floor = screen.height() - insets.bottom
        val keyboard = keyboardTop ?: return floor
        return keyboard.coerceIn(topLimit(), floor)
    }

    /** Pixels the window can travel vertically between its limits. */
    private fun travel(height: Int): Int = (bottomLimit() - topLimit() - height).coerceAtLeast(0)

    /** Sets [params] to the resting place. Returns true when that changed them. */
    private fun applyResting(height: Int): Boolean {
        val gravity = Gravity.TOP or (if (side == SIDE_LEFT) Gravity.LEFT else Gravity.RIGHT)
        // With the gravity on the bubble's own edge, the window grows inward when the pill
        // widens, without having to be moved.
        val x = if (side == SIDE_LEFT) insets.left else insets.right
        val y = topLimit() + (travel(height) * offset).roundToInt()
        if (params.gravity == gravity && params.x == x && params.y == y) return false
        params.gravity = gravity
        params.x = x
        params.y = y
        return true
    }

    private fun place() {
        val view = root ?: return
        if (moving) return
        val height = if (view.height > 0) view.height else estimatedHeight()
        // Only real changes reach the window manager: every update comes back as a
        // window-changed event, which leads here again.
        if (applyResting(height)) relayout(view)
    }

    private fun relayout(view: View) {
        try {
            windows.updateViewLayout(view, params)
        } catch (_: Throwable) {
        }
    }

    private fun moveTo(view: View, left: Int, top: Int) {
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.x = left
        params.y = top
        relayout(view)
    }

    // Touch

    private fun busy(): Boolean = downOnClose || host.isBusy()

    private fun onTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downOnClose = hitsClose(event.x, event.y)
                gesture.down(event.eventTime, event.rawX, event.rawY)
                model.pressed = true
                handler.removeCallbacks(holdTick)
                handler.postDelayed(holdTick, gesture.holdMs)
            }
            MotionEvent.ACTION_MOVE ->
                perform(gesture.move(event.eventTime, event.rawX, event.rawY, busy()))
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(holdTick)
                model.pressed = false
                perform(gesture.up(event.eventTime))
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(holdTick)
                model.pressed = false
                perform(gesture.cancel())
            }
        }
        return true
    }

    private fun hitsClose(x: Float, y: Float): Boolean {
        val bounds = model.closeBounds ?: return false
        if (!host.canClose()) return false
        // The ✕ is small; a finger gets some room around it.
        val reach = 8 * density
        return x >= bounds.left - reach && x <= bounds.right + reach &&
            y >= bounds.top - reach && y <= bounds.bottom + reach
    }

    private fun perform(action: PressGesture.Action?) {
        when (action) {
            null -> Unit
            is PressGesture.Action.StartHold -> host.onHoldStart()
            is PressGesture.Action.StopHold -> host.onHoldEnd()
            is PressGesture.Action.Tap -> if (downOnClose && host.canClose()) host.onClose() else host.onTap()
            is PressGesture.Action.DragStart -> beginDrag()
            is PressGesture.Action.Drag -> dragTo(action.dx, action.dy)
            is PressGesture.Action.DragEnd -> endDrag()
        }
    }

    private fun beginDrag() {
        val view = root ?: return
        handler.removeCallbacks(holdTick)
        stopGlide()
        moving = true
        // From here the window follows the finger by its top-left corner.
        dragLeft = currentLeft(view)
        dragTop = params.y
        moveTo(view, dragLeft, dragTop)
    }

    private fun currentLeft(view: View): Int =
        if (params.gravity == (Gravity.TOP or Gravity.RIGHT)) screen.width() - params.x - view.width else params.x

    private fun dragTo(dx: Float, dy: Float) {
        val view = root ?: return
        if (!moving) return
        val maxLeft = (screen.width() - view.width).coerceAtLeast(0)
        val minTop = topLimit()
        val maxTop = minTop + travel(view.height)
        val left = (dragLeft + dx.roundToInt()).coerceIn(0, maxLeft)
        val top = (dragTop + dy.roundToInt()).coerceIn(minTop, maxTop)
        if (left != params.x || top != params.y) moveTo(view, left, top)
    }

    /** Stops the glide where it is. Its end listener must not then place the window. */
    private fun stopGlide() {
        val running = glide ?: return
        glide = null
        running.cancel()
    }

    private fun endDrag() {
        val view = root
        if (view == null || !moving) {
            moving = false
            return
        }
        val width = view.width
        val left = params.x
        side = if (left + width / 2 < screen.width() / 2) SIDE_LEFT else SIDE_RIGHT
        val range = travel(view.height)
        if (range > 0) offset = ((params.y - topLimit()).toFloat() / range).coerceIn(0f, 1f)
        model.onLeft = side == SIDE_LEFT
        host.onMoved(side, offset)

        val target = if (side == SIDE_LEFT) insets.left else screen.width() - insets.right - width
        val animator = ValueAnimator.ofInt(left, target)
        animator.duration = GLIDE_MS
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { animation ->
            val current = root
            if (current != null && moving) moveTo(current, animation.animatedValue as Int, params.y)
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (glide !== animation) return
                glide = null
                moving = false
                place()
            }
        })
        glide = animator
        animator.start()
    }

    companion object {
        const val SIDE_LEFT = "left"
        const val SIDE_RIGHT = "right"
        private const val FADE_MS = 160L
        private const val GLIDE_MS = 180L
    }
}

/**
 * The overlay's root view. It keeps every touch for itself: the window is dragged in screen
 * coordinates, which the views inside (moving with it) could not follow steadily.
 */
@SuppressLint("ViewConstructor")
internal class OverlayRoot(
    context: Context,
    private val touch: (MotionEvent) -> Boolean,
) : FrameLayout(context) {
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = touch(event)
}
