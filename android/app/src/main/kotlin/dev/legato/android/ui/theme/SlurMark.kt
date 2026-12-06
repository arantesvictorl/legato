package dev.legato.android.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/** The mark: a slur, the arc that ties notes together in a score. */
fun slurMarkPath(size: Size): Path {
    // Drawn on a 64-unit square, then fitted to the size and centred in it.
    val scale = minOf(size.width, size.height) / 64f
    val dx = size.width / 2f - 32f * scale
    val dy = size.height / 2f - 32f * scale
    val path = Path()
    path.moveTo(dx + 8f * scale, dy + 41f * scale)
    path.cubicTo(
        dx + 18f * scale, dy + 15f * scale,
        dx + 46f * scale, dy + 15f * scale,
        dx + 56f * scale, dy + 41f * scale,
    )
    path.cubicTo(
        dx + 46f * scale, dy + 25f * scale,
        dx + 18f * scale, dy + 25f * scale,
        dx + 8f * scale, dy + 41f * scale,
    )
    path.close()
    return path
}

/** The same arc as an open line, used for the "working" animation. */
fun slurLinePath(size: Size): Path {
    val path = Path()
    path.moveTo(0f, size.height)
    path.cubicTo(
        size.width * 0.2f, -size.height * 0.3f,
        size.width * 0.8f, -size.height * 0.3f,
        size.width, size.height,
    )
    return path
}

/** The filled mark. Give it a size through [modifier]; it fits the smaller side. */
@Composable
fun SlurMark(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        drawPath(slurMarkPath(size), color)
    }
}
