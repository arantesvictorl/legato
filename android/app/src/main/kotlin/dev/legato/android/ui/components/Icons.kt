package dev.legato.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** The few glyphs the screens need, drawn as thin rounded strokes like the Mac's SF Symbols. */
enum class LegatoIcon {
    SLIDERS, BOOK, CLOCK, INFO, COPY, PLAY, STOP, RETRY, TRASH, MINUS_CIRCLE, ARROW, CIRCLE, CHECK_CIRCLE,
    CHEVRONS, WAVEFORM, WARNING,
}

/**
 * Draws [icon] in [tint], fitted to the smaller side of the box. [inner] is the color of
 * the tick inside [LegatoIcon.CHECK_CIRCLE]. Decorative: describe it on the parent.
 */
@Composable
fun LegatoIconView(icon: LegatoIcon, tint: Color, modifier: Modifier = Modifier, inner: Color = Color.White) {
    Canvas(modifier) { drawLegatoIcon(icon, tint, inner) }
}

private fun DrawScope.drawLegatoIcon(icon: LegatoIcon, color: Color, inner: Color) {
    val side = minOf(size.width, size.height)
    val left = (size.width - side) / 2f
    val top = (size.height - side) / 2f
    fun at(x: Float, y: Float) = Offset(left + x * side, top + y * side)
    val stroke = Stroke(width = side * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, tone: Color = color) =
        drawLine(tone, at(x1, y1), at(x2, y2), strokeWidth = stroke.width, cap = StrokeCap.Round)
    fun poly(vararg points: Float, close: Boolean = false, fill: Boolean = false, tone: Color = color) {
        val path = Path()
        path.moveTo(at(points[0], points[1]).x, at(points[0], points[1]).y)
        var index = 2
        while (index + 1 < points.size) {
            val point = at(points[index], points[index + 1])
            path.lineTo(point.x, point.y)
            index += 2
        }
        if (close || fill) path.close()
        if (fill) drawPath(path, tone) else drawPath(path, tone, style = stroke)
    }
    fun ring(radius: Float) = drawCircle(color, radius = radius * side, center = at(0.5f, 0.5f), style = stroke)

    when (icon) {
        LegatoIcon.SLIDERS -> {
            line(0.12f, 0.25f, 0.88f, 0.25f)
            line(0.12f, 0.5f, 0.88f, 0.5f)
            line(0.12f, 0.75f, 0.88f, 0.75f)
            drawCircle(color, radius = 0.1f * side, center = at(0.34f, 0.25f))
            drawCircle(color, radius = 0.1f * side, center = at(0.66f, 0.5f))
            drawCircle(color, radius = 0.1f * side, center = at(0.42f, 0.75f))
        }
        LegatoIcon.BOOK -> {
            drawRoundRect(
                color, topLeft = at(0.2f, 0.12f), size = Size(0.6f * side, 0.76f * side),
                cornerRadius = CornerRadius(0.08f * side, 0.08f * side), style = stroke,
            )
            line(0.36f, 0.12f, 0.36f, 0.88f)
            line(0.5f, 0.34f, 0.66f, 0.34f)
            line(0.5f, 0.5f, 0.66f, 0.5f)
        }
        LegatoIcon.CLOCK -> {
            ring(0.38f)
            poly(0.5f, 0.28f, 0.5f, 0.5f, 0.65f, 0.6f)
        }
        LegatoIcon.INFO -> {
            ring(0.38f)
            line(0.5f, 0.47f, 0.5f, 0.68f)
            drawCircle(color, radius = 0.055f * side, center = at(0.5f, 0.32f))
        }
        LegatoIcon.COPY -> {
            drawRoundRect(
                color, topLeft = at(0.36f, 0.36f), size = Size(0.5f * side, 0.5f * side),
                cornerRadius = CornerRadius(0.07f * side, 0.07f * side), style = stroke,
            )
            poly(0.64f, 0.22f, 0.64f, 0.14f, 0.14f, 0.14f, 0.14f, 0.64f, 0.22f, 0.64f)
        }
        LegatoIcon.PLAY -> poly(0.3f, 0.18f, 0.3f, 0.82f, 0.84f, 0.5f, fill = true)
        LegatoIcon.STOP -> drawRoundRect(
            color, topLeft = at(0.24f, 0.24f), size = Size(0.52f * side, 0.52f * side),
            cornerRadius = CornerRadius(0.08f * side, 0.08f * side),
        )
        LegatoIcon.RETRY -> {
            drawArc(
                color, startAngle = 30f, sweepAngle = 300f, useCenter = false,
                topLeft = at(0.16f, 0.16f), size = Size(0.68f * side, 0.68f * side), style = stroke,
            )
            poly(0.794f, 0.12f, 0.794f, 0.33f, 0.6f, 0.26f)
        }
        LegatoIcon.TRASH -> {
            line(0.16f, 0.26f, 0.84f, 0.26f)
            poly(0.4f, 0.26f, 0.4f, 0.14f, 0.6f, 0.14f, 0.6f, 0.26f)
            poly(0.26f, 0.26f, 0.31f, 0.86f, 0.69f, 0.86f, 0.74f, 0.26f)
        }
        LegatoIcon.MINUS_CIRCLE -> {
            ring(0.38f)
            line(0.33f, 0.5f, 0.67f, 0.5f)
        }
        LegatoIcon.ARROW -> {
            line(0.14f, 0.5f, 0.86f, 0.5f)
            poly(0.62f, 0.27f, 0.86f, 0.5f, 0.62f, 0.73f)
        }
        LegatoIcon.CIRCLE -> ring(0.38f)
        LegatoIcon.CHECK_CIRCLE -> {
            drawCircle(color, radius = 0.42f * side, center = at(0.5f, 0.5f))
            poly(0.31f, 0.52f, 0.45f, 0.65f, 0.7f, 0.37f, tone = inner)
        }
        LegatoIcon.CHEVRONS -> {
            poly(0.32f, 0.4f, 0.5f, 0.23f, 0.68f, 0.4f)
            poly(0.32f, 0.6f, 0.5f, 0.77f, 0.68f, 0.6f)
        }
        LegatoIcon.WAVEFORM -> {
            line(0.14f, 0.4f, 0.14f, 0.6f)
            line(0.32f, 0.26f, 0.32f, 0.74f)
            line(0.5f, 0.12f, 0.5f, 0.88f)
            line(0.68f, 0.3f, 0.68f, 0.7f)
            line(0.86f, 0.4f, 0.86f, 0.6f)
        }
        LegatoIcon.WARNING -> {
            poly(0.5f, 0.14f, 0.9f, 0.84f, 0.1f, 0.84f, close = true)
            line(0.5f, 0.42f, 0.5f, 0.6f)
            drawCircle(color, radius = 0.05f * side, center = at(0.5f, 0.72f))
        }
    }
}
