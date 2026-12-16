package ir.sajadrj.jadehyar.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

import androidx.compose.ui.text.font.Font
import ir.sajadrj.jadehyar.R

private val vazir = FontFamily(Font(R.font.vazirmatn_regular), Font(R.font.vazirmatn_bold, FontWeight.Bold))
private val base = Typography()
val Typography = base.copy(
    bodySmall = base.bodySmall.copy(fontFamily = vazir, letterSpacing = 0.sp),
    bodyMedium = base.bodyMedium.copy(fontFamily = vazir, letterSpacing = 0.sp),
    bodyLarge = base.bodyLarge.copy(fontFamily = vazir, letterSpacing = 0.sp),
    labelSmall = base.labelSmall.copy(fontFamily = vazir, letterSpacing = 0.sp),
    labelMedium = base.labelMedium.copy(fontFamily = vazir, letterSpacing = 0.sp),
    labelLarge = base.labelLarge.copy(fontFamily = vazir, letterSpacing = 0.sp),
    displaySmall = base.displaySmall.copy(fontFamily = vazir, letterSpacing = 0.sp),
    displayMedium = base.displayMedium.copy(fontFamily = vazir, letterSpacing = 0.sp),
    displayLarge = base.displayLarge.copy(fontFamily = vazir, letterSpacing = 0.sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = vazir, letterSpacing = 0.sp),
    headlineMedium = base.headlineMedium.copy(fontFamily = vazir, letterSpacing = 0.sp),
    headlineLarge = base.headlineLarge.copy(fontFamily = vazir, letterSpacing = 0.sp),
    titleSmall = base.titleSmall.copy(fontFamily = vazir, letterSpacing = 0.sp),
    titleMedium = base.titleMedium.copy(fontFamily = vazir, letterSpacing = 0.sp),
    titleLarge = base.titleLarge.copy(fontFamily = vazir, letterSpacing = 0.sp),
)
