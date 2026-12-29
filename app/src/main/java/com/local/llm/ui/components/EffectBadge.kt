package com.local.llm.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import com.local.llm.engine.EffectTiming
import com.local.llm.ui.theme.AccentSoft
import com.local.llm.ui.theme.Success

@Composable
fun EffectBadge(timing: EffectTiming) {
    val color = if (timing == EffectTiming.IMMEDIATE) Success else AccentSoft
    Text(
        text = timing.label,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium
    )
}
