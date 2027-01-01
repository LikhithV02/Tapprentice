package com.tapprentice.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tapprentice.ui.theme.Chalk
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.Workwear

/** The mark with its clear space: a T coming down on a tap. The same shape as docs/brand/icon.svg. */
@Composable
fun Logo(size: Dp, modifier: Modifier = Modifier, onWorkwear: Boolean = false) {
    val stem = if (onWorkwear || LocalAppColors.current.isDark) Color.White else Workwear
    val image = remember(stem) { mark(stem, Chalk) }
    Image(image, contentDescription = null, modifier.size(size))
}

private fun mark(stem: Color, dot: Color): ImageVector =
    ImageVector.Builder("Tapprentice", 64.dp, 64.dp, viewportWidth = 64f, viewportHeight = 64f).apply {
        group(translationX = -18f, translationY = -18f) {
            addPath(addPathNodes("M31.6 25H68.4A6.6 6.6 0 0 1 68.4 38.2H56.6V56.54A12.2 12.2 0 0 0 43.4 56.54V38.2H31.6A6.6 6.6 0 0 1 31.6 25Z"), fill = SolidColor(stem))
            addPath(addPathNodes("M41.7 66.8a8.3 8.3 0 1 1 16.6 0a8.3 8.3 0 1 1 -16.6 0Z"), fill = SolidColor(dot))
        }
    }.build()
