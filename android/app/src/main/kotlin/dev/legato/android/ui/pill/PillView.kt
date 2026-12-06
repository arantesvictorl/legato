package dev.legato.android.ui.pill

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dev.legato.android.R
import dev.legato.android.ui.theme.LegatoColors
import dev.legato.android.ui.theme.slurLinePath

private val Capsule = RoundedCornerShape(percent = 50)
private val BarColor = LegatoColors.CobaltSoft.copy(alpha = 0.9f)
private val Hairline = Color.White.copy(alpha = 0.12f)
private val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

// SwiftUI's spring(response: 0.28, dampingFraction: 0.8): stiffness = (2π / response)².
private const val SPRING_DAMPING = 0.8f
private const val SPRING_STIFFNESS = 503f

/**
 * The floating indicator: level bars while recording, the slur drawing itself while working,
 * a badge and a message when something failed.
 *
 * [levels] holds [PILL_BAR_COUNT] values in 0..1, oldest first. Pass a new array for each
 * update: an array changed in place is the same instance and would not be drawn again.
 * [still] renders a static frame with no running animations. [scale] multiplies every
 * dimension of the Mac pill (24dp tall at 1). [animateSize] off makes the pill take its new
 * width at once, for a host that has to resize a window around it.
 */
@Composable
fun PillView(
    state: PillState,
    levels: FloatArray,
    modifier: Modifier = Modifier,
    still: Boolean = false,
    scale: Float = 1f,
    onClick: (() -> Unit)? = null,
    animateSize: Boolean = true,
) {
    val hidden = state is PillState.Hidden
    // Starts hidden so a pill that enters the composition already showing still springs in.
    var shown by remember { mutableStateOf(still && !hidden) }
    LaunchedEffect(hidden) { shown = !hidden }
    val visible = if (still) !hidden else shown

    val fade by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (still) snap<Float>() else spring<Float>(SPRING_DAMPING, SPRING_STIFFNESS),
        label = "pillAlpha",
    )
    val zoom by animateFloatAsState(
        targetValue = if (visible) 1f else 0.85f,
        animationSpec = if (still) snap<Float>() else spring<Float>(SPRING_DAMPING, SPRING_STIFFNESS),
        label = "pillScale",
    )

    // Keep drawing the last thing shown while the pill fades out.
    val last = remember { arrayOfNulls<PillState>(1) }
    if (!hidden) last[0] = state
    val content = if (hidden) last[0] ?: state else state

    val sized = if (still || !animateSize) Modifier else Modifier.animateContentSize(spring<IntSize>(SPRING_DAMPING, SPRING_STIFFNESS))
    val tappable = if (onClick != null && !hidden) Modifier.clickable(onClick = onClick) else Modifier

    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = fade.coerceIn(0f, 1f)
                scaleX = zoom
                scaleY = zoom
            }
            .then(sized)
            .defaultMinSize(minWidth = 60.dp * scale)
            .height(24.dp * scale)
            .clip(Capsule)
            .background(LegatoColors.Pill.copy(alpha = 0.92f))
            .border(0.5.dp, Hairline, Capsule)
            .then(tappable)
            .padding(horizontal = 11.dp * scale),
        contentAlignment = Alignment.Center,
    ) {
        PillContent(content, levels, still, scale)
    }
}

@Composable
private fun PillContent(state: PillState, levels: FloatArray, still: Boolean, scale: Float) {
    // The pill has a fixed height, so its text is sized in dp: it must not grow with the
    // system font size and spill out of the capsule.
    val density = LocalDensity.current
    val messageSize = with(density) { (11.dp * scale).toSp() }
    val badgeSize = with(density) { (9.dp * scale).toSp() }

    when (state) {
        is PillState.Hidden -> Spacer(Modifier.width(38.dp * scale))

        is PillState.Recording -> Row(
            horizontalArrangement = Arrangement.spacedBy(7.dp * scale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Bars(levels, still, scale)
            if (state.handsFree) {
                val stop = stringResource(R.string.pill_stop)
                Box(
                    Modifier
                        .size(7.dp * scale)
                        .background(LegatoColors.CobaltSoft, RoundedCornerShape(2.dp * scale))
                        .semantics { contentDescription = stop },
                )
            }
        }

        is PillState.Working -> Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp * scale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkingArc(still, scale)
            val detail = state.detail
            if (detail != null) {
                BasicText(
                    text = detail,
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = messageSize,
                        fontWeight = FontWeight.Medium,
                        // Tabular numbers, so a running counter does not make the pill jitter.
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        is PillState.Failed -> Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp * scale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(13.dp * scale).background(LegatoColors.CobaltSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = "!",
                    style = TextStyle(
                        color = LegatoColors.Pill,
                        fontSize = badgeSize,
                        lineHeight = badgeSize,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
            Message(state.message, messageSize, Modifier.weight(1f, fill = false))
        }

        is PillState.Notice -> Message(state.message, messageSize, Modifier)
    }
}

@Composable
private fun Message(text: String, size: TextUnit, modifier: Modifier) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(color = Color.White, fontSize = size, fontWeight = FontWeight.Medium),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Bars(levels: FloatArray, still: Boolean, scale: Float) {
    Row(
        modifier = Modifier.height(12.dp * scale),
        horizontalArrangement = Arrangement.spacedBy(2.dp * scale),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (index in 0 until PILL_BAR_COUNT) {
            val level = levels.getOrElse(index) { 0f }.coerceIn(0f, 1f)
            val target: Dp = (3.dp + 9.dp * level) * scale
            val height by animateDpAsState(
                targetValue = target,
                animationSpec = if (still) snap<Dp>() else tween<Dp>(durationMillis = 90, easing = LinearEasing),
                label = "pillBar",
            )
            Box(Modifier.width(2.dp * scale).height(height).background(BarColor, Capsule))
        }
    }
}

/** The slur drawing itself over and over while Legato works. */
@Composable
private fun WorkingArc(still: Boolean, scale: Float) {
    val phase: State<Float>? = if (still) {
        null
    } else {
        rememberInfiniteTransition(label = "pillArc").animateFloat(
            initialValue = 0f,
            targetValue = 2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1400, easing = EaseInOut),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pillArcPhase",
        )
    }
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }

    Canvas(Modifier.padding(top = 2.dp * scale).size(width = 28.dp * scale, height = 5.dp * scale)) {
        val line = slurLinePath(size)
        val stroke = Stroke(width = 1.8.dp.toPx() * scale, cap = StrokeCap.Round)
        // The state is read here, in the draw phase, so each frame only redraws.
        val value = phase?.value
        if (value == null) {
            drawPath(line, BarColor, style = stroke)
        } else {
            // The line draws itself in during the first half and erases from its start in the second.
            val from = (value - 1f).coerceAtLeast(0f)
            val to = value.coerceAtMost(1f)
            if (to > from) {
                measure.setPath(line, false)
                val length = measure.length
                segment.reset()
                if (measure.getSegment(from * length, to * length, segment, true)) {
                    drawPath(segment, BarColor, style = stroke)
                }
            }
        }
    }
}
