package com.local.llm.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.local.llm.engine.EffectTiming
import kotlin.math.roundToInt

@Composable
fun SliderRow(
    title: String,
    value: Float,
    min: Float,
    max: Float,
    step: Float = 0f,
    display: String,
    timing: EffectTiming,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(8.dp))
            EffectBadge(timing)
            Spacer(Modifier.weight(1f))
            Text(display, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(2.dp))
        Slider(
            value = value.coerceIn(min, max),
            onValueChange = { raw ->
                val snapped = if (step > 0f) {
                    val steps = ((raw - min) / step).roundToInt()
                    (min + steps * step).coerceIn(min, max)
                } else raw
                onValueChange(snapped)
            },
            valueRange = min..max,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
    }
}
