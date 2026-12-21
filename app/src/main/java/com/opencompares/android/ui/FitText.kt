package com.opencompares.android.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isSpecified

/**
 * One line of text that shrinks to fit its width, down to [minScale] of its size, and is cut
 * with an ellipsis only below that. For short names in tight bars: on a narrow phone or with
 * large text a name stays whole instead of wrapping out of the bar or becoming "Ins…".
 */
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    minScale: Float = 0.7f
) {
    BoxWithConstraints(modifier) {
        // Starts full size whenever the text, style or room changes, and steps down while it overflows.
        var scale by remember(text, style, maxWidth) { mutableFloatStateOf(1f) }
        // Hidden until it fits, so the shrinking steps never show.
        var fitted by remember(text, style, maxWidth) { mutableStateOf(false) }
        Text(
            text,
            modifier = Modifier.drawWithContent { if (fitted) drawContent() },
            style = if (style.fontSize.isSpecified) style.copy(fontSize = style.fontSize * scale) else style,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout ->
                if (layout.hasVisualOverflow && scale > minScale && style.fontSize.isSpecified) {
                    scale = (scale - 0.05f).coerceAtLeast(minScale)
                } else {
                    fitted = true
                }
            }
        )
    }
}
