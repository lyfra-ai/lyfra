package app.lyfra.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Lyfra brand: deep night blue with violet/teal accents. Not tied to the wallpaper. */
private val Night = Color(0xFF0B1020)
private val NightSurface = Color(0xFF141A2E)
private val NightSurface2 = Color(0xFF1C2440)
private val Violet = Color(0xFF8B7CF6)
private val Teal = Color(0xFF2DD4BF)

private val Dark = darkColorScheme(
    primary = Violet, onPrimary = Color.White, secondary = Teal, tertiary = Color(0xFFF472B6),
    background = Night, surface = NightSurface, surfaceVariant = NightSurface2, surfaceContainer = NightSurface,
    surfaceContainerHigh = NightSurface2, onBackground = Color(0xFFE8EAF6), onSurface = Color(0xFFE8EAF6),
    onSurfaceVariant = Color(0xFF9AA3C7), outlineVariant = Color(0xFF2A3355),
)
// High-contrast light theme: near-black text, mid-grey secondary text (WCAG AA on white).
private val Light = lightColorScheme(
    primary = Color(0xFF5B4BE0), onPrimary = Color.White, secondary = Color(0xFF0E8C80), tertiary = Color(0xFFC21E66),
    background = Color(0xFFF3F4F9), surface = Color.White, surfaceVariant = Color(0xFFEDEEF6), surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF1F2F9), onBackground = Color(0xFF111827), onSurface = Color(0xFF111827),
    onSurfaceVariant = Color(0xFF4B5563), outlineVariant = Color(0xFFDCDFEA),
)

@Composable
fun LyfraTheme(content: @Composable () -> Unit) {
    // Always light: the dark theme was harder to read.
    val dark = false
    val base = Typography()
    val type = base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp),
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = type, content = content)
}

/** Status colours that read in light and dark. */
object StatusColors {
    val good = Color(0xFF047857)
    val warn = Color(0xFFB45309)
    val bad = Color(0xFFB91C1C)
}

/** One gradient per life area; used for card tints, hero and chart fills. */
object Grad {
    val hero = listOf(Color(0xFF4F46E5), Color(0xFF7C3AED), Color(0xFF2563EB))
    val sleep = listOf(Color(0xFF8B5CF6), Color(0xFF4F46E5))
    val activity = listOf(Color(0xFF14B8A6), Color(0xFF22C55E))
    val heart = listOf(Color(0xFFF43F5E), Color(0xFFEC4899))
    val money = listOf(Color(0xFFFB7185), Color(0xFFF59E0B))
    val day = listOf(Color(0xFF3B82F6), Color(0xFF06B6D4))
    val phone = listOf(Color(0xFFF97316), Color(0xFFFACC15))
    val insight = listOf(Color(0xFFFACC15), Color(0xFFF472B6))
    val calls = listOf(Color(0xFF06B6D4), Color(0xFF6366F1))
    val food = listOf(Color(0xFF84CC16), Color(0xFF10B981))
    val water = listOf(Color(0xFF38BDF8), Color(0xFF2563EB))

    fun linear(c: List<Color>) = Brush.linearGradient(c)
}
