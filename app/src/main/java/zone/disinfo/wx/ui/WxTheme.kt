package zone.disinfo.wx.ui

import android.os.Build
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import zone.disinfo.wx.data.ThemeMode


/**
 * Colors with a meaning Material has no role for. Marks clear 3:1 and text clears 4.5:1 on [paper].
 * Rain, snow and ice also differ in lightness, so they stay apart without color vision
 * (worst simulated pair: OKLab difference 13.7 light, 10.3 dark).
 */
@Immutable
data class WxColors(
    val dark: Boolean,
    val paper: Color,
    /** Recessed fill for tracks, segmented controls and sheets. */
    val sunk: Color,
    val ink: Color,
    val inkSoft: Color,
    /** Visible boundary of a control (3:1). */
    val edge: Color,
    /** Decorative rule or gridline. */
    val rule: Color,
    val rain: Color,
    val rainText: Color,
    val snow: Color,
    val snowText: Color,
    val ice: Color,
    val iceText: Color,
    val wind: Color,
    val warningFill: Color,
    val onWarning: Color,
    val watchFill: Color,
    val onWatch: Color,
    /** Text or outline for a statement or advisory. */
    val advisory: Color,
)

private val LightWx =
    WxColors(
        dark = false,
        paper = Color(0xfff3f0e8),
        sunk = Color(0xffe8e3d8),
        ink = Color(0xff141312),
        inkSoft = Color(0xff57534b),
        edge = Color(0xff827c70),
        rule = Color(0xff141312).copy(alpha = .14f),
        rain = Color(0xff015ba6),
        rainText = Color(0xff015ba6),
        snow = Color(0xff9873d4),
        snowText = Color(0xff6a45ab),
        ice = Color(0xffaf2055),
        iceText = Color(0xffaf2055),
        wind = Color(0xff176b59),
        warningFill = Color(0xffa61f14),
        onWarning = Color(0xfffff7ee),
        watchFill = Color(0xfff2b63c),
        onWatch = Color(0xff141312),
        advisory = Color(0xff7a5200),
    )

private val DarkWx =
    WxColors(
        dark = true,
        paper = Color(0xff151413),
        sunk = Color(0xff24221e),
        ink = Color(0xffefebe2),
        inkSoft = Color(0xffaba598),
        edge = Color(0xff7c766b),
        rule = Color(0xffefebe2).copy(alpha = .16f),
        rain = Color(0xff2773c0),
        rainText = Color(0xff74b9f6),
        snow = Color(0xffa986e5),
        snowText = Color(0xffc9bffb),
        ice = Color(0xffe0527d),
        iceText = Color(0xfff691b4),
        wind = Color(0xff6cc5a8),
        warningFill = Color(0xffb8301f),
        onWarning = Color(0xfffff7ee),
        watchFill = Color(0xfff2b63c),
        onWatch = Color(0xff141312),
        advisory = Color(0xfff2b63c),
    )

val LocalWxColors = staticCompositionLocalOf { LightWx }

/** `Wx.colors` beside `MaterialTheme.colorScheme`. */
object Wx {
    val colors: WxColors
        @Composable @ReadOnlyComposable get() = LocalWxColors.current
}

internal fun wxColors(dark: Boolean): WxColors = if (dark) DarkWx else LightWx

private fun scheme(c: WxColors): ColorScheme {
    val base = if (c.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.ink,
        onPrimary = c.paper,
        primaryContainer = c.sunk,
        onPrimaryContainer = c.ink,
        inversePrimary = c.paper,
        secondary = c.wind,
        onSecondary = c.paper,
        secondaryContainer = c.sunk,
        onSecondaryContainer = c.ink,
        tertiary = c.ink,
        onTertiary = c.paper,
        tertiaryContainer = c.sunk,
        onTertiaryContainer = c.ink,
        background = c.paper,
        onBackground = c.ink,
        surface = c.paper,
        onSurface = c.ink,
        surfaceVariant = c.sunk,
        onSurfaceVariant = c.inkSoft,
        surfaceTint = c.paper,
        inverseSurface = c.ink,
        inverseOnSurface = c.paper,
        outline = c.edge,
        outlineVariant = c.rule,
        error = if (c.dark) Color(0xffff9a8a) else c.warningFill,
        onError = if (c.dark) c.paper else c.onWarning,
        surfaceDim = c.paper,
        surfaceBright = c.paper,
        surfaceContainerLowest = c.paper,
        surfaceContainerLow = lerp(c.paper, c.sunk, .45f),
        surfaceContainer = lerp(c.paper, c.sunk, .65f),
        surfaceContainerHigh = c.sunk,
        surfaceContainerHighest = c.sunk,
    )
}

private val WxTypography =
    Typography().let { base ->
        val title = FontWeight(TITLE_WEIGHT)
        val strong = FontWeight(STRONG_WEIGHT)
        fun androidx.compose.ui.text.TextStyle.face(weight: FontWeight = FontWeight(BODY_WEIGHT)) =
            copy(fontFamily = Texturina, fontWeight = weight)
        Typography(
            displayLarge = base.displayLarge.face(title),
            displayMedium = base.displayMedium.face(title),
            displaySmall = base.displaySmall.face(title),
            headlineLarge = base.headlineLarge.face(title),
            headlineMedium = base.headlineMedium.face(title),
            headlineSmall = base.headlineSmall.face(title),
            titleLarge = base.titleLarge.face(strong),
            titleMedium = base.titleMedium.face(strong),
            titleSmall = base.titleSmall.face(strong),
            bodyLarge = base.bodyLarge.face(),
            bodyMedium = base.bodyMedium.face(),
            bodySmall = base.bodySmall.face(),
            labelLarge = base.labelLarge.face(strong),
            labelMedium = base.labelMedium.face(),
            labelSmall = base.labelSmall.face(),
        )
    }

private val WxShapes =
    Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(22.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )

internal tailrec fun Context.activity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }

/**
 * [sunUp] drives only [ThemeMode.SKY], which is light by day and dark by night at the place.
 * [topIsDark] is what sits under the status bar when that is not the theme's own paper.
 */
@Composable
fun WxTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    sunUp: Boolean = true,
    topIsDark: Boolean? = null,
    /** The page itself lies under the system's bar at the foot. */
    toTheFoot: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark =
        when (themeMode) {
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SKY -> !sunUp
        }
    val wx = wxColors(dark)
    val colors = remember(wx) { scheme(wx) }
    val view = LocalView.current
    SideEffect {
        view.context.activity()?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !(topIsDark ?: dark)
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !dark
            // The system lays a pale veil behind three buttons, unless it is told not to.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = !toTheFoot
            @Suppress("DEPRECATION")
            window.navigationBarColor =
                if (toTheFoot) android.graphics.Color.TRANSPARENT else colors.background.toArgb()
        }
    }
    CompositionLocalProvider(LocalWxColors provides wx) {
        MaterialTheme(
            colorScheme = colors,
            typography = WxTypography,
            shapes = WxShapes,
            content = content,
        )
    }
}
