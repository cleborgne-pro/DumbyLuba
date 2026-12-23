package fr.luba.poc.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Tracking of body and label text (13 to 15 sp): about 0.01 em, readable without spacing the letters out. Declared
 * before [LubaTypography], top-level properties being initialised in file order.
 */
private val TEXT_TRACKING = 0.1.sp

/** 11 sp labels (map legends, small tags) keep a little more room between letters. */
private val SMALL_LABEL_TRACKING = 0.2.sp

/**
 * Sober typography: large semi-bold headlines with slightly negative tracking (display sizes only: titles of 20 sp and
 * less keep a neutral tracking to stay readable), short sentence-case labels ("overlines"), tabular figures for
 * telemetry data. Body and label text sits at [TEXT_TRACKING] instead of the Material defaults (0.25 to 0.5 sp), which
 * spread the letters of every subtitle, note and value apart.
 */
val LubaTypography = Typography().let { base ->
    base.copy(
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.8).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.4).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = 0.sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, letterSpacing = 0.sp),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.sp),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.sp),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = TEXT_TRACKING),
        labelSmall = base.labelSmall.copy(letterSpacing = SMALL_LABEL_TRACKING),
        bodyLarge = base.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = TEXT_TRACKING),
        bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = TEXT_TRACKING),
        bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = TEXT_TRACKING),
    )
}

/** Style dedicated to large numbers (battery, distance, minutes). */
val NumericStyle = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, fontFeatureSettings = "tnum")

/** Short overline in sentence case (sections, brand above the robot name): size and colour carry it, not capitals. */
val EyebrowStyle = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
