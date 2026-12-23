package app.assara.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.assara.Egypt
import app.assara.R
import java.text.NumberFormat

@Immutable
class Hues(
    val grove: Color, val juice: Color, val juiceDeep: Color,
    val page: Color, val card: Color, val ink: Color, val quiet: Color, val line: Color, val good: Color,
)

val Lemon = Color(0xFFFFD426)
val Ink = Color(0xFF17291D)

private val Day = Hues(
    grove = Color(0xFF1F6B45), juice = Color(0xFFFFE168), juiceDeep = Color(0xFFFFD426),
    page = Color(0xFFF3F7EC), card = Color.White, ink = Ink, quiet = Color(0xFF586B5E),
    line = Color(0xFFDFE7D6), good = Color(0xFF1F6B45),
)
private val Night = Hues(
    grove = Color(0xFF134A2F), juice = Color(0xFFE8C53A), juiceDeep = Color(0xFFD1AC1F),
    page = Color(0xFF0D1711), card = Color(0xFF17251C), ink = Color(0xFFEAF3E5), quiet = Color(0xFF9FB5A5),
    line = Color(0xFF283A2E), good = Color(0xFF8BD450),
)

private val LocalHues = staticCompositionLocalOf { Day }
val hues: Hues @Composable @ReadOnlyComposable get() = LocalHues.current

private val Baloo = FontFamily(
    Font(R.font.baloo_regular, FontWeight.Normal),
    Font(R.font.baloo_semibold, FontWeight.SemiBold),
    Font(R.font.baloo_extrabold, FontWeight.ExtraBold),
)

// Baloo leaves a lot of air above and below; trimming it lets the line heights here decide.
private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = Baloo, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

private val Type = Typography(
    displayLarge = type(56, 58, FontWeight.ExtraBold),
    headlineMedium = type(30, 40, FontWeight.ExtraBold),
    titleLarge = type(20, 30, FontWeight.ExtraBold),
    titleMedium = type(17, 26, FontWeight.SemiBold),
    bodyLarge = type(17, 27),
    bodyMedium = type(15, 24),
    labelLarge = type(17, 24, FontWeight.SemiBold),
    labelMedium = type(14, 20, FontWeight.SemiBold),
)

@Composable
fun Look(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val h = if (dark) Night else Day
    val scheme = if (dark) {
        darkColorScheme(
            primary = Lemon, onPrimary = Ink, background = h.page, onBackground = h.ink,
            surface = h.card, onSurface = h.ink, onSurfaceVariant = h.quiet, outline = h.quiet,
            surfaceContainerHigh = h.card, surfaceContainerHighest = h.line,
        )
    } else {
        lightColorScheme(
            primary = h.grove, onPrimary = Color.White, background = h.page, onBackground = h.ink,
            surface = h.card, onSurface = h.ink, onSurfaceVariant = h.quiet, outline = h.quiet,
            surfaceContainerHigh = h.card, surfaceContainerHighest = h.line,
        )
    }
    CompositionLocalProvider(LocalHues provides h) {
        MaterialTheme(scheme, shapes = Shapes(extraLarge = RoundedCornerShape(28.dp)), typography = Type, content = content)
    }
}

// ---- Numbers the way they are read in Egypt

fun number(value: Number, decimals: Int = 0): String =
    NumberFormat.getInstance(Egypt).apply {
        maximumFractionDigits = decimals
    }.format(value)

fun percent(part: Float): String = number((part * 100).toInt()) + "٪"

fun Context.daysText(days: Int): String = when (days) {
    1 -> getString(R.string.one_day)
    7 -> getString(R.string.one_week)
    else -> getString(R.string.some_days, number(days))
}

fun Context.size(bytes: Long): String {
    fun show(value: Double) = number(value, if (value < 10) 1 else 0)
    return when {
        bytes >= 999_500_000 -> getString(R.string.gb, show(bytes / 1e9))
        bytes >= 999_500 -> getString(R.string.mb, show(bytes / 1e6))
        else -> getString(R.string.kb, number(bytes / 1000))
    }
}
