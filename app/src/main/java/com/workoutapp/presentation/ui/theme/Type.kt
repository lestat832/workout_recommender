package com.workoutapp.presentation.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.workoutapp.R

private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_bold, FontWeight.Bold)
)
private val BarlowCondensed = FontFamily(Font(R.font.barlow_condensed_extrabold, FontWeight.ExtraBold))

/** Condensed type for titles, numbers and primary actions. */
fun display(size: TextUnit) = TextStyle(
    fontFamily = BarlowCondensed,
    fontWeight = FontWeight.ExtraBold,
    fontSize = size,
    lineHeight = size * 0.95,
    fontFeatureSettings = "tnum"
)

private fun body(size: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = Barlow, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.35f).sp
)

val Typography = Typography(
    displayLarge = display(57.sp), displayMedium = display(45.sp), displaySmall = display(36.sp),
    headlineLarge = display(32.sp), headlineMedium = display(28.sp), headlineSmall = display(26.sp),
    titleLarge = body(20, FontWeight.Bold),
    titleMedium = body(17, FontWeight.SemiBold),
    titleSmall = body(15, FontWeight.SemiBold),
    bodyLarge = body(17), bodyMedium = body(16), bodySmall = body(14),
    labelLarge = body(16, FontWeight.SemiBold),
    labelMedium = body(14, FontWeight.SemiBold),
    labelSmall = body(13, FontWeight.SemiBold)
)
