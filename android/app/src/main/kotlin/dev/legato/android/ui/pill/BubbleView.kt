package dev.legato.android.ui.pill

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.legato.android.R
import dev.legato.android.ui.theme.LegatoColors
import dev.legato.android.ui.theme.SlurMark

/**
 * The idle bubble that floats over the keyboard: the mark on the pill's black.
 * The shadow is drawn outside the circle, so leave a few dp of room around it.
 */
@Composable
fun BubbleIdle(modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val label = stringResource(R.string.bubble_dictate)
    Box(
        modifier = modifier
            .size(size)
            .shadow(elevation = 4.dp, shape = CircleShape)
            .background(LegatoColors.Pill, CircleShape)
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), CircleShape)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // The arc spans 48 of the mark's 64 units, so this box makes it 60% of the diameter.
        SlurMark(Modifier.size(size * 0.8f), LegatoColors.CobaltSoft)
    }
}
