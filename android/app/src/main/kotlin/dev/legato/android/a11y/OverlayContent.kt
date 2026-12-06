package dev.legato.android.a11y

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.legato.android.R
import dev.legato.android.ui.pill.BubbleIdle
import dev.legato.android.ui.pill.PillState
import dev.legato.android.ui.pill.PillView
import dev.legato.android.ui.theme.LegatoColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** Room around the bubble and the pill inside the overlay window, for their shadow and spring. */
internal const val OVERLAY_PADDING_DP = 8
/** The idle bubble's diameter. The window keeps this height in every state. */
internal const val BUBBLE_SIZE_DP = 44

private const val PILL_SCALE = 1.5f
/** How long the pill stays composed after it hides, so its fade-out can play. */
private const val PILL_LINGER_MS = 320L

/** What the overlay window draws, written by the service and read by the composition. */
internal class OverlayModel {
    /** True when the bubble sits on the left edge. */
    var onLeft by mutableStateOf(false)
    /** The idle bubble shows only while the keyboard is open. */
    var bubbleVisible by mutableStateOf(false)
    /** A finger is down on the overlay. */
    var pressed by mutableStateOf(false)
    /** Where the ✕ is inside the window, in pixels; null while it is not shown. Not observed. */
    var closeBounds: Rect? = null
    /** What a tap on the bubble or the pill does. Also reached through accessibility actions. */
    var onPrimary: () -> Unit = {}
    /** What a tap on the ✕ does. */
    var onClose: () -> Unit = {}
    /** The widest the content may be, in pixels. */
    var screenWidth by mutableStateOf(Constraints.Infinity)
    /** The size the content wants, in pixels, reported on every layout. */
    var onWanted: (width: Int, height: Int) -> Unit = { _, _ -> }
}

/**
 * The bubble and the pill, one in place of the other. Touches are handled by the window
 * itself (it needs screen coordinates to be dragged), so nothing here is clickable; the
 * semantics actions are for screen readers, which act without touching.
 */
@Composable
internal fun OverlayContent(
    model: OverlayModel,
    pillFlow: StateFlow<PillState>,
    levelsFlow: StateFlow<FloatArray>,
) {
    val pill by pillFlow.collectAsState()
    val levels by levelsFlow.collectAsState()
    val active = pill !is PillState.Hidden

    var lingering by remember { mutableStateOf(active) }
    LaunchedEffect(active) {
        if (active) {
            lingering = true
        } else {
            delay(PILL_LINGER_MS)
            lingering = false
        }
    }
    val pillComposed = active || lingering

    val pressScale by animateFloatAsState(
        targetValue = if (model.pressed) 0.92f else 1f,
        label = "overlayPress",
    )

    val primaryLabel = when (val shown = pill) {
        is PillState.Hidden -> stringResource(R.string.bubble_dictate)
        is PillState.Recording -> stringResource(R.string.pill_stop)
        is PillState.Working -> stringResource(R.string.bubble_working)
        // A failure with nothing to run again is only dismissed by a tap.
        is PillState.Failed -> stringResource(
            if (shown.retryId != null || shown.opensApp) R.string.bubble_retry else R.string.bubble_dismiss,
        )
        is PillState.Notice -> stringResource(R.string.bubble_dismiss)
    }
    val closeLabel = stringResource(
        if (pill is PillState.Recording) R.string.bubble_cancel else R.string.bubble_dismiss,
    )
    val closable = pill is PillState.Recording || pill is PillState.Failed || pill is PillState.Notice
    val onLeft = model.onLeft
    val screenWidth = model.screenWidth

    // Left and right mean the screen's edges here, whatever the language's direction.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                // The content is measured against the screen, not against the window it is in,
                // and the window is then resized to fit. Left to size itself, the window on some
                // phones kept the width of the previous state and cut a longer message short.
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(Constraints(maxWidth = screenWidth))
                    model.onWanted(placeable.width, placeable.height)
                    val width = placeable.width.coerceIn(constraints.minWidth, constraints.maxWidth)
                    val height = placeable.height.coerceIn(constraints.minHeight, constraints.maxHeight)
                    layout(width, height) {
                        // Until the window has caught up, keep the side on the screen edge in view.
                        placeable.place(if (onLeft) 0 else width - placeable.width, (height - placeable.height) / 2)
                    }
                }
                .padding(OVERLAY_PADDING_DP.dp)
                .defaultMinSize(minHeight = BUBBLE_SIZE_DP.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                },
            contentAlignment = if (onLeft) Alignment.CenterStart else Alignment.CenterEnd,
        ) {
            AnimatedVisibility(
                visible = model.bubbleVisible && !active,
                enter = fadeIn() + scaleIn(initialScale = 0.8f),
                exit = fadeOut() + scaleOut(targetScale = 0.8f),
            ) {
                BubbleIdle(
                    modifier = Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick(label = primaryLabel) {
                            model.onPrimary()
                            true
                        }
                    },
                    size = BUBBLE_SIZE_DP.dp,
                )
            }
            if (pillComposed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The ✕ sits on the inner side, so the pill itself hugs the edge.
                    if (!onLeft) CloseSlot(closable && active, closeLabel, model, onLeft)
                    PillView(
                        state = pill,
                        levels = levels,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .semantics(mergeDescendants = true) {
                                role = Role.Button
                                onClick(label = primaryLabel) {
                                    model.onPrimary()
                                    true
                                }
                            },
                        scale = PILL_SCALE,
                        animateSize = false,
                    )
                    if (onLeft) CloseSlot(closable && active, closeLabel, model, onLeft)
                }
            }
        }
    }
}

@Composable
private fun RowScope.CloseSlot(visible: Boolean, label: String, model: OverlayModel, onLeft: Boolean) {
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        DisposableEffect(Unit) {
            onDispose { model.closeBounds = null }
        }
        Canvas(
            modifier = Modifier
                .padding(start = if (onLeft) 6.dp else 0.dp, end = if (onLeft) 0.dp else 6.dp)
                .size(30.dp)
                .onGloballyPositioned { model.closeBounds = it.boundsInRoot() }
                .background(LegatoColors.Pill.copy(alpha = 0.92f), CircleShape)
                .border(0.5.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                .semantics {
                    contentDescription = label
                    role = Role.Button
                    onClick(label = null) {
                        model.onClose()
                        true
                    }
                },
        ) {
            val arm = size.minDimension * 0.16f
            val width = 1.6.dp.toPx()
            val ink = Color.White.copy(alpha = 0.75f)
            drawLine(
                color = ink,
                start = Offset(center.x - arm, center.y - arm),
                end = Offset(center.x + arm, center.y + arm),
                strokeWidth = width,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = ink,
                start = Offset(center.x - arm, center.y + arm),
                end = Offset(center.x + arm, center.y - arm),
                strokeWidth = width,
                cap = StrokeCap.Round,
            )
        }
    }
}
