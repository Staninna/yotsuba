package dev.stan.yotsuba.ui.theme

import android.app.Activity
import android.provider.Settings.Global
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.em
import androidx.core.view.WindowCompat
import dev.stan.yotsuba.domain.model.FontSize
import dev.stan.yotsuba.domain.model.LineSpacing
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.model.ThemeMode
import dev.stan.yotsuba.domain.model.TimestampMode
import dev.stan.yotsuba.domain.model.TimestampZone

/** What an imageboard needs on top of the scheme. */
@Immutable
data class YotsubaColors(
    val greentext: Color,
    val quotelink: Color,
    val spoiler: Color,
    val dead: Color,
    /** For badges over pictures and the viewer's black, so the same in either theme. */
    val saved: Color = Color(0xFFA6C761),
    val failed: Color = Color(0xFFF2B8B5),
)

/** How post times read; provided once from the settings. */
data class TimestampStyle(
    val mode: TimestampMode = TimestampMode.RELATIVE,
    val zone: TimestampZone = TimestampZone.LOCAL,
)

val LocalYotsubaColors = staticCompositionLocalOf { yotsubaColors(DarkScheme, dark = true) }
val LocalPostTypography = staticCompositionLocalOf { postTypography(FontSize.DEFAULT, LineSpacing.DEFAULT) }
val LocalTimestampStyle = staticCompositionLocalOf { TimestampStyle() }
val LocalDarkTheme = staticCompositionLocalOf { true }

/** True when the user wants no decorative motion, here or in the system settings. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Post text: bodies, excerpts and labels on a post, sized by the reading settings. The rest of the app follows the system. */
val postTypography: Typography
    @Composable @ReadOnlyComposable get() = LocalPostTypography.current

/** Every animation lands at once. Whatever reads the motion scheme needs no check of its own. */
private object StillMotion : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun YotsubaTheme(settings: Settings, content: @Composable () -> Unit) {
    val dark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val scheme = remember(dark, settings.dynamicColor, settings.pureBlack, context) {
        val base = when {
            settings.dynamicColor -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> DarkScheme
            else -> LightScheme
        }
        if (dark && settings.pureBlack) base.pureBlack() else base
    }
    val systemStill = remember(context) {
        Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val still = settings.reduceMotion || systemStill
    val window = (LocalView.current.context as? Activity)?.window
    val view = LocalView.current
    SideEffect {
        window?.let {
            WindowCompat.getInsetsController(it, view).run {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val colors = remember(scheme, dark) { yotsubaColors(scheme, dark) }
    val posts = remember(settings.fontSize, settings.lineSpacing) { postTypography(settings.fontSize, settings.lineSpacing) }
    CompositionLocalProvider(
        LocalYotsubaColors provides colors,
        LocalPostTypography provides posts,
        LocalTimestampStyle provides TimestampStyle(settings.timestampMode, settings.timestampZone),
        LocalDarkTheme provides dark,
        LocalReduceMotion provides still,
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = if (still) StillMotion else MotionScheme.expressive(),
            content = content,
        )
    }
}

fun yotsubaColors(scheme: ColorScheme, dark: Boolean) = YotsubaColors(
    greentext = if (dark) Color(0xFFA6C761) else Color(0xFF5E7A16),
    quotelink = scheme.primary,
    spoiler = scheme.onSurfaceVariant,
    dead = scheme.outline,
)

fun postTypography(size: FontSize, spacing: LineSpacing): Typography {
    val base = Typography()
    fun TextStyle.scaled() = copy(fontSize = fontSize * size.scale, lineHeight = spacing.em.em)
    return base.copy(
        bodySmall = base.bodySmall.scaled(),
        bodyMedium = base.bodyMedium.scaled(),
        labelSmall = base.labelSmall.scaled(),
        labelMedium = base.labelMedium.scaled(),
        titleSmall = base.titleSmall.scaled(),
        titleMedium = base.titleMedium.scaled(),
    )
}

/** True black for OLED screens, with containers just far enough from it to read as layers. */
private fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF2A2A2A),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0D0D0D),
    surfaceContainer = Color(0xFF141414),
    surfaceContainerHigh = Color(0xFF1C1C1C),
    surfaceContainerHighest = Color(0xFF262626),
)

// For whoever turns the wallpaper's colours off: grown from greentext green, #789922.
private val LightScheme = lightColorScheme(
    primary = Color(0xFF4C662B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDEDA3),
    onPrimaryContainer = Color(0xFF102000),
    secondary = Color(0xFF586249),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE7C8),
    onSecondaryContainer = Color(0xFF151E0B),
    tertiary = Color(0xFF386663),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBCECE7),
    onTertiaryContainer = Color(0xFF00201E),
    background = Color(0xFFF9FAEF),
    onBackground = Color(0xFF1A1C16),
    surface = Color(0xFFF9FAEF),
    onSurface = Color(0xFF1A1C16),
    surfaceVariant = Color(0xFFE1E4D5),
    onSurfaceVariant = Color(0xFF44483D),
    surfaceDim = Color(0xFFDADBD0),
    surfaceBright = Color(0xFFF9FAEF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F4E9),
    surfaceContainer = Color(0xFFEEEFE3),
    surfaceContainerHigh = Color(0xFFE8E9DE),
    surfaceContainerHighest = Color(0xFFE2E3D8),
    outline = Color(0xFF75796C),
    outlineVariant = Color(0xFFC5C8BA),
    inverseSurface = Color(0xFF2F312A),
    inverseOnSurface = Color(0xFFF1F2E6),
    inversePrimary = Color(0xFFB1D18A),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFB1D18A),
    onPrimary = Color(0xFF1F3701),
    primaryContainer = Color(0xFF354E16),
    onPrimaryContainer = Color(0xFFCDEDA3),
    secondary = Color(0xFFBFCBAD),
    onSecondary = Color(0xFF2A331E),
    secondaryContainer = Color(0xFF404A33),
    onSecondaryContainer = Color(0xFFDCE7C8),
    tertiary = Color(0xFFA0D0CB),
    onTertiary = Color(0xFF003735),
    tertiaryContainer = Color(0xFF1F4E4B),
    onTertiaryContainer = Color(0xFFBCECE7),
    background = Color(0xFF12140E),
    onBackground = Color(0xFFE2E3D8),
    surface = Color(0xFF12140E),
    onSurface = Color(0xFFE2E3D8),
    surfaceVariant = Color(0xFF44483D),
    onSurfaceVariant = Color(0xFFC5C8BA),
    surfaceDim = Color(0xFF12140E),
    surfaceBright = Color(0xFF383A32),
    surfaceContainerLowest = Color(0xFF0C0F09),
    surfaceContainerLow = Color(0xFF1A1C16),
    surfaceContainer = Color(0xFF1E201A),
    surfaceContainerHigh = Color(0xFF282B24),
    surfaceContainerHighest = Color(0xFF33362E),
    outline = Color(0xFF8F9285),
    outlineVariant = Color(0xFF44483D),
    inverseSurface = Color(0xFFE2E3D8),
    inverseOnSurface = Color(0xFF2F312A),
    inversePrimary = Color(0xFF4C662B),
)
