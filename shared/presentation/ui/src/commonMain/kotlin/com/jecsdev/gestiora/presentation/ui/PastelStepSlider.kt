package com.jecsdev.gestiora.presentation.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun PastelStepSlider(
    value: Int,
    range: IntRange,
    label: String,
    valueLabel: String,
    onValueChange: (Int) -> Unit,
) {
    val markerColor = MaterialTheme.colorScheme.primary
    val markerCenter = MaterialTheme.colorScheme.onPrimary
    Slider(
        value = value.toFloat(),
        onValueChange = { onValueChange(it.roundToInt().coerceIn(range)) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = range.last - range.first - 1,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = label
            stateDescription = valueLabel
        },
        thumb = {
            Canvas(Modifier.size(18.dp, 24.dp)) {
                drawLine(
                    color = markerColor,
                    start = Offset(center.x, 6.dp.toPx()),
                    end = Offset(center.x, size.height - 6.dp.toPx()),
                    strokeWidth = 12.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(markerCenter, radius = 2.dp.toPx())
            }
        },
        track = { state -> PastelStepSliderTrack(range, state.value.roundToInt()) },
    )
}

@Composable
private fun PastelStepSliderTrack(range: IntRange, selectedWeek: Int) {
    val colors = MaterialTheme.colorScheme
    val elapsedColor = colors.primary.copy(alpha = 0.72f)
    val upcomingColor = colors.onSurfaceVariant.copy(alpha = 0.52f)
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val distance = size.width / (range.last - range.first).coerceAtLeast(1)
        val stroke = minOf(2.5.dp.toPx(), distance * 0.55f)
        val isRtl = layoutDirection == LayoutDirection.Rtl
        for (week in range) {
            val position = (week - range.first) * distance
            val x = if (isRtl) size.width - position else position
            val color = if (week <= selectedWeek) elapsedColor else upcomingColor
            if ((week - range.first) % 4 == 0) {
                val halfHeight = 4.dp.toPx()
                drawLine(
                    color = color,
                    start = Offset(x, center.y - halfHeight),
                    end = Offset(x, center.y + halfHeight),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            } else {
                drawCircle(color, radius = stroke / 2f, center = Offset(x, center.y))
            }
        }
    }
}
