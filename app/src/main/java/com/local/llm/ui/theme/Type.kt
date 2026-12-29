package com.local.llm.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

val AppTypography = Typography(
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontFamily = FontFamily.Default)
)
