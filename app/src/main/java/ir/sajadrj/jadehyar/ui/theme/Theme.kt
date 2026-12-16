package ir.sajadrj.jadehyar.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.graphics.Color

@Composable
fun JadehYarTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) darkColorScheme(
        primary = Color(0xFF79DAF2), onPrimary = Color(0xFF002D46),
        surface = Color(0xFF16293B), surfaceVariant = Color(0xFF263B50),
        onSurface = Color(0xFFF2F7FC), onSurfaceVariant = Color(0xFFB4C7D9),
        background = Color(0xFF101E2D)
    ) else lightColorScheme(
        primary = Color(0xFF0664DB), onPrimary = Color.White,
        surface = Color.White, surfaceVariant = Color(0xFFEEF4FB),
        onSurface = Color(0xFF142C46), onSurfaceVariant = Color(0xFF536981),
        background = Color(0xFFF3F7FC)
    )
    MaterialTheme(colorScheme = colors, typography = Typography, content = content)
}
