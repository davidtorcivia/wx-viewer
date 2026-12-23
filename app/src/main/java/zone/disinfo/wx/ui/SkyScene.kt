package zone.disinfo.wx.ui

import android.animation.ValueAnimator
import android.os.PowerManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.*
import zone.disinfo.wx.data.PrecipKind

/**
 * The hero's field: the temperature's color, lit by the sun or left dark, under the cloud and
 * precipitation that are actually reported.
 *
 * Text sits directly on it, so every color it paints behind text keeps an OKLab lightness inside
 * [DAY_BAND] (dark ink) or [NIGHT_BAND] (light ink). Nothing falls between the two, which is what
 * makes one ink per scene legible at every sun angle and in every kind of weather.
 */
internal val DAY_BAND = .74f..(.95f)
internal val NIGHT_BAND = .15f..(.42f)

/** Civil enough: the sun's glow still outshines artificial light above this altitude. */
internal const val DAY_SKY_ALTITUDE = -3.0

/** Rain at this rate or more fully replaces the clear sky with a rain sky. */
private const val FULL_RATE_IN = .3

@Immutable
internal data class SkyConditions(
    val sunAltitude: Double,
    val tempF: Double? = null,
    /** Percent, or null when nobody has said. Unknown cloud draws no cloud. */
    val cloud: Double? = null,
    val precipitation: PrecipKind? = null,
    val rateInPerHour: Double = 0.0,
    val windMph: Double? = null,
    /** 0 at rise, 1 at set: where the sun or moon stands between east and west. */
    val sunProgress: Float = .5f,
    val moonAltitude: Double = -90.0,
    val moonProgress: Float = .5f,
    val moonPhase: Double = 0.0,
)

@Immutable
internal data class SkyPalette(
    val night: Boolean,
    /** Zenith to horizon, evenly spaced. */
    val stops: List<Color>,
    val ink: Color,
    val inkSoft: Color,
    val cloud: Color,
    val cloudEdge: Color,
    val streak: Color,
    val flake: Color,
    val sun: Color,
    val glow: Color,
    val starsVisible: Float,
) {
    val zenith: Color
        get() = stops.first()

    val horizon: Color
        get() = stops.last()
}

/** Pins lightness into a band and leaves hue alone; an in-gamut result is part of the promise. */
internal fun Color.inBand(band: ClosedFloatingPointRange<Float>): Color {
    val lab = convert(ColorSpaces.Oklab)
    val l = lab.red.coerceIn(band)
    if (l == lab.red) return this
    return Color(l, lab.green, lab.blue, alpha, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
}

internal val Color.okLightness: Float
    get() = convert(ColorSpaces.Oklab).red

/**
 * Temperature decides the hue, the sun decides the lightness, and cloud drains the color. The
 * temperature is the message, so nothing else is allowed a hue of its own.
 */
internal fun skyPalette(conditions: SkyConditions, darkTheme: Boolean): SkyPalette {
    val sunlit = conditions.sunAltitude > DAY_SKY_ALTITUDE
    val night = darkTheme || !sunlit
    val band = if (night) NIGHT_BAND else DAY_BAND
    val temp = conditions.tempF?.takeIf { it.isFinite() }
    val hue = temp?.let(::fieldHue) ?: 85.0
    val overcast = ((conditions.cloud ?: 0.0) / 100).coerceIn(0.0, 1.0).pow(1.5)
    val kind = conditions.precipitation
    val chroma =
        if (temp == null) .012
        else
            (rampAt(temp)[1] * if (night) .95 else 1.05).coerceIn(.075, if (night) .125 else .14) *
                (1 - (if (kind != null) .4 else .35) * max(overcast, if (kind != null) 1.0 else 0.0))
    // Full night is deeper than a dark theme at noon.
    val depth = if (sunlit) 0.0 else ((-conditions.sunAltitude + DAY_SKY_ALTITUDE) / 12).coerceIn(0.0, 1.0)
    val top: Double
    val bottom: Double
    if (night) {
        top = .31 - .05 * depth
        bottom = .37 - .02 * depth
    } else {
        val dim = if (kind != null && !kind.isSnow) .03 else 0.0
        top = .80 - dim
        bottom = .885 - dim
    }
    fun field(l: Double, share: Double = 1.0) = oklch(l, chroma * share, hue).inBand(band)
    val stops = List(12) { i -> field(top + (bottom - top) * (i / 11.0).pow(1.2), if (night) .8 + .2 * i / 11 else 1.0) }
    val middle = (top + bottom) / 2
    return SkyPalette(
        night = night,
        stops = stops,
        ink = if (night) Color(0xfff7f3ea) else Color(0xff141312),
        inkSoft = if (night) Color(0xffd8d3c7) else Color(0xff3a3833),
        cloud = field(middle + if (night) .06 else .075, if (night) .95 else .6),
        cloudEdge = field(middle + if (night) .025 else .03, if (night) 1.0 else .8),
        streak = field(middle + if (night) .08 else -.08, 1.1),
        flake = field(middle + if (night) .2 else .13, .4),
        sun = oklch(if (night) .42 else .95, if (night) .06 else .05, 88.0).inBand(band),
        glow = oklch(if (night) .40 else .925, .07, 88.0).inBand(band),
        starsVisible =
            if (sunlit || kind != null) 0f
            else
                (((-conditions.sunAltitude - 5) / 9).coerceIn(0.0, 1.0) *
                        (1 - (conditions.cloud ?: 100.0) / 100).coerceIn(0.0, 1.0))
                    .toFloat(),
    )
}

/** Text the sky must keep quiet behind: stars and the bright moon stay out of these. */
@Stable
internal class SkyKeepOut {
    private val bounds = mutableStateMapOf<String, Rect>()

    fun set(key: String, rect: Rect?) {
        if (rect == null) bounds.remove(key) else if (bounds[key] != rect) bounds[key] = rect
    }

    fun hits(center: Offset, radius: Float): Boolean =
        bounds.values.any {
            center.x + radius > it.left &&
                center.x - radius < it.right &&
                center.y + radius > it.top &&
                center.y - radius < it.bottom
        }
}

/** Deterministic scatter, so the same stars and drops come back on every frame and recomposition. */
private class Scatter(count: Int, seed: Int) {
    private val random = kotlin.random.Random(seed)
    val x = FloatArray(count) { random.nextFloat() }
    val y = FloatArray(count) { random.nextFloat() }
    val z = FloatArray(count) { random.nextFloat() }
}

private val stars = Scatter(90, 41)
private val drops = Scatter(150, 7)
private val clouds = Scatter(12, 19)

@Composable
internal fun skyMotionAllowed(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        ValueAnimator.areAnimatorsEnabled() &&
            context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true
    }
}

/** Decorative: everything it shows is also written out in the hero's text. */
@Composable
internal fun SkyBackdrop(
    conditions: SkyConditions,
    palette: SkyPalette,
    keepOut: SkyKeepOut,
    modifier: Modifier = Modifier,
    horizonInset: Float = 0f,
) {
    val falling = conditions.precipitation != null
    val phase: State<Float>? =
        if (falling && skyMotionAllowed()) {
            rememberInfiniteTransition(label = "sky")
                .animateFloat(
                    0f,
                    1f,
                    infiniteRepeatable(tween(PRECIPITATION_LOOP_MS, easing = LinearEasing)),
                    label = "precipitation",
                )
        } else null
    val brush = remember(palette) { Brush.verticalGradient(palette.stops) }
    Canvas(modifier) {
        val skyBottom = (size.height - horizonInset).coerceAtLeast(1f)
        drawRect(palette.stops.last())
        drawRect(brush, size = Size(size.width, skyBottom))
        clipRect(bottom = skyBottom) {
            if (palette.starsVisible > 0f) drawStars(palette, keepOut, skyBottom)
            drawLuminary(conditions, palette, keepOut, skyBottom)
            drawClouds(conditions.cloud, palette, skyBottom)
        }
    }
    if (falling)
        Canvas(modifier) {
            val skyBottom = (size.height - horizonInset).coerceAtLeast(1f)
            clipRect(bottom = skyBottom) {
                drawPrecipitation(conditions, palette, skyBottom, phase?.value ?: .37f)
            }
        }
}

private const val PRECIPITATION_LOOP_MS = 9_000

private fun DrawScope.drawStars(palette: SkyPalette, keepOut: SkyKeepOut, bottom: Float) {
    for (i in stars.x.indices) {
        val center = Offset(stars.x[i] * size.width, stars.y[i].pow(1.3f) * bottom * .92f)
        val radius = (.5f + stars.z[i].pow(4) * .9f).dp.toPx()
        if (keepOut.hits(center, radius + 3.dp.toPx())) continue
        // Fainter toward the horizon, where there is more air to look through.
        val alpha = palette.starsVisible * (.35f + .65f * stars.z[i]) * (1 - center.y / bottom * .7f)
        drawCircle(palette.ink.copy(alpha = alpha), radius, center)
    }
}

private fun DrawScope.drawLuminary(
    conditions: SkyConditions,
    palette: SkyPalette,
    keepOut: SkyKeepOut,
    bottom: Float,
) {
    val veil = ((conditions.cloud ?: 0.0) / 100).coerceIn(0.0, 1.0)
    if (conditions.precipitation != null || veil > .9) return
    val margin = 34.dp.toPx()
    fun place(altitude: Double, progress: Float) =
        Offset(
            margin + (size.width - 2 * margin) * progress.coerceIn(0f, 1f),
            (bottom * (1 - sin(Math.toRadians(altitude.coerceIn(-6.0, 90.0))) * .93)).toFloat(),
        )
    if (conditions.sunAltitude > DAY_SKY_ALTITUDE) {
        // A dark theme's band has no room for sunlight, only for a brown smudge.
        if (palette.night) return
        val center = place(conditions.sunAltitude, conditions.sunProgress)
        val reach = size.width * .62f
        val strength = (1 - veil * .9).toFloat()
        drawCircle(
            Brush.radialGradient(
                0f to palette.glow.copy(alpha = .85f * strength),
                .3f to palette.glow.copy(alpha = .42f * strength),
                1f to palette.glow.copy(alpha = 0f),
                center = center,
                radius = reach,
            ),
            reach,
            center,
        )
        val radius = 23.dp.toPx()
        if (!keepOut.hits(center, radius)) drawCircle(palette.sun.copy(alpha = strength), radius, center)
    } else if (conditions.moonAltitude > 0) {
        val center = place(conditions.moonAltitude, conditions.moonProgress)
        val radius = 15.dp.toPx()
        // Too bright to read across, and too dim to recognize any other way.
        if (keepOut.hits(center, radius + 6.dp.toPx())) return
        drawMoon(
            center,
            radius,
            conditions.moonPhase,
            lerp(palette.horizon, Color(0xfff4ecd6), (1 - veil * .7).toFloat()),
        )
    }
}

private fun DrawScope.drawMoon(center: Offset, radius: Float, phase: Double, lit: Color) {
    val illumination = (1 - cos(2 * PI * phase)) / 2
    if (illumination < .02) return
    val waxing = phase < .5
    val bounds = Rect(center, radius)
    val inner = abs(cos(2 * PI * phase)).toFloat() * radius
    val path =
        Path().apply {
            // The lit limb, then back along the terminator, an ellipse seen edge-on.
            arcTo(bounds, -90f, if (waxing) 180f else -180f, true)
            val terminator = Rect(center.x - inner, bounds.top, center.x + inner, bounds.bottom)
            val bulges = (illumination > .5) == waxing
            arcTo(terminator, 90f, if (bulges) 180f else -180f, false)
            close()
        }
    drawPath(path, lit)
}

/** Soft banks with no edge to mistake for a shape. More and wider with more reported cloud. */
private fun DrawScope.drawClouds(cloud: Double?, palette: SkyPalette, bottom: Float) {
    val covered = ((cloud ?: return) / 100).coerceIn(0.0, 1.0).toFloat()
    if (covered < .08f) return
    val count = (2 + covered * (clouds.x.size - 2)).roundToInt()
    for (i in 0 until count) {
        val halfWidth = size.width * (.28f + .5f * covered * (.5f + clouds.z[i]))
        val halfHeight = halfWidth * (.2f + .1f * clouds.z[clouds.z.lastIndex - i])
        val center = Offset(clouds.x[i] * size.width, bottom * (.02f + .8f * clouds.y[i]))
        withTransform({ scale(1f, halfHeight / halfWidth, center) }) {
            drawCircle(
                Brush.radialGradient(
                    0f to palette.cloud.copy(alpha = .7f),
                    .5f to palette.cloudEdge.copy(alpha = .4f),
                    1f to palette.cloudEdge.copy(alpha = 0f),
                    center = center,
                    radius = halfWidth,
                ),
                halfWidth,
                center,
            )
        }
    }
}

private fun DrawScope.drawPrecipitation(
    conditions: SkyConditions,
    palette: SkyPalette,
    bottom: Float,
    phase: Float,
) {
    val snow = conditions.precipitation?.isSnow == true
    val strength = (conditions.rateInPerHour / FULL_RATE_IN).coerceIn(.12, 1.0).toFloat()
    val count = ((if (snow) 60 else drops.x.size) * sqrt(strength)).toInt()
    val lean = ((conditions.windMph ?: 0.0) / 40).coerceIn(0.0, .7).toFloat()
    if (snow) {
        for (i in 0 until count) {
            // Whole turns per loop, so the last frame meets the first.
            val turns = 1 + (drops.z[i] * 2).toInt()
            val y = (drops.y[i] + phase * turns) % 1f
            val sway = sin((phase * turns * 2 + drops.z[i]) * 2 * PI.toFloat()) * 7.dp.toPx()
            val x = (drops.x[i] + y * lean * .6f) % 1f * size.width + sway
            drawCircle(palette.flake, (1.2f + drops.z[i] * 1.9f).dp.toPx(), Offset(x, y * bottom))
        }
    } else {
        val stroke = 1.2f.dp.toPx()
        for (i in 0 until count) {
            val turns = 9 + (drops.z[i] * 5).toInt()
            val y = (drops.y[i] + phase * turns) % 1f
            val length = (13 + 15 * drops.z[i]).dp.toPx()
            val x = (drops.x[i] + y * lean * .5f) % 1f * size.width
            val start = Offset(x, y * (bottom + length) - length)
            drawLine(
                palette.streak,
                start,
                start + Offset(length * lean * .8f, length),
                stroke,
                StrokeCap.Round,
            )
        }
    }
}
