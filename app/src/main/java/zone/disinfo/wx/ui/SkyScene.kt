package zone.disinfo.wx.ui

import android.animation.ValueAnimator
import android.os.PowerManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.*
import zone.disinfo.wx.data.PrecipKind

/**
 * The sky over a place, from what is actually known: sun altitude, total cloud and precipitation.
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

private class SkyKey(val altitude: Double, zenith: Long, horizon: Long) {
    val zenith = Color(zenith)
    val horizon = Color(horizon)
}

private val daySky =
    listOf(
        SkyKey(-3.0, 0xff9daacb, 0xfffea47c),
        SkyKey(2.0, 0xff9cb2d8, 0xffffc386),
        SkyKey(10.0, 0xff84bbe7, 0xfff1e4bf),
        SkyKey(30.0, 0xff6fb2e9, 0xffbfe5f5),
    )
private val nightSky =
    listOf(
        SkyKey(-18.0, 0xff080f1c, 0xff12202f),
        SkyKey(-8.0, 0xff0d1e3e, 0xff134862),
        SkyKey(-3.0, 0xff1d3259, 0xff7d3317),
    )

private class SkyPair(val zenith: Color, val horizon: Color)

private fun pair(zenith: Long, horizon: Long) = SkyPair(Color(zenith), Color(horizon))

private val overcastDay = pair(0xffabb2b8, 0xffcecac2)
private val overcastNight = pair(0xff171b20, 0xff332c26)
private val rainDay = pair(0xff9eadba, 0xffafbdc6)
private val rainNight = pair(0xff0b1723, 0xff1b2b36)
private val snowDay = pair(0xffd3d8de, 0xffebeff2)
private val snowNight = pair(0xff282e38, 0xff414853)

/** Pins lightness into a band and leaves hue alone; an in-gamut result is part of the promise. */
internal fun Color.inBand(band: ClosedFloatingPointRange<Float>): Color {
    val lab = convert(ColorSpaces.Oklab)
    val l = lab.red.coerceIn(band)
    if (l == lab.red) return this
    return Color(l, lab.green, lab.blue, alpha, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
}

internal val Color.okLightness: Float
    get() = convert(ColorSpaces.Oklab).red

/** A dark theme at noon keeps the sky's hue but moves it down into the night band. */
private fun Color.dimmedDay(): Color {
    val lab = convert(ColorSpaces.Oklab)
    val l = (.24f + (lab.red - DAY_BAND.start) * .86f).coerceIn(NIGHT_BAND)
    return Color(l, lab.green * .8f, lab.blue * .8f, alpha, ColorSpaces.Oklab)
        .convert(ColorSpaces.Srgb)
}

private fun List<SkyKey>.at(altitude: Double): SkyPair {
    if (altitude <= first().altitude) return SkyPair(first().zenith, first().horizon)
    for (i in 1 until size) {
        val b = this[i]
        if (altitude <= b.altitude) {
            val a = this[i - 1]
            val t = ((altitude - a.altitude) / (b.altitude - a.altitude)).toFloat()
            return SkyPair(lerp(a.zenith, b.zenith, t), lerp(a.horizon, b.horizon, t))
        }
    }
    return SkyPair(last().zenith, last().horizon)
}

private fun SkyPair.toward(other: SkyPair, t: Float) =
    SkyPair(lerp(zenith, other.zenith, t), lerp(horizon, other.horizon, t))

internal fun skyPalette(conditions: SkyConditions, darkTheme: Boolean): SkyPalette {
    val sunlit = conditions.sunAltitude > DAY_SKY_ALTITUDE
    val night = darkTheme || !sunlit
    val overcast = ((conditions.cloud ?: 0.0) / 100).coerceIn(0.0, 1.0).pow(1.5).toFloat() * .85f
    var sky =
        (if (sunlit) daySky else nightSky)
            .at(conditions.sunAltitude)
            .toward(if (sunlit) overcastDay else overcastNight, overcast)
    val kind = conditions.precipitation
    if (kind != null) {
        val wet = (conditions.rateInPerHour / FULL_RATE_IN).coerceIn(.35, 1.0).toFloat()
        val target =
            if (kind.isSnow) if (sunlit) snowDay else snowNight
            else if (sunlit) rainDay else rainNight
        sky = sky.toward(target, wet)
    }
    val band = if (night) NIGHT_BAND else DAY_BAND
    fun settle(color: Color) = (if (night && sunlit) color.dimmedDay() else color).inBand(band)
    // A plain sRGB blend of two in-band ends can dip out of the band; twelve OKLab stops cannot.
    val stops =
        List(12) { i ->
            // The horizon's color hugs the horizon instead of washing halfway up the sky.
            settle(lerp(sky.zenith, sky.horizon, (i / 11f).pow(1.35f)))
        }
    fun shifted(color: Color, delta: Float): Color {
        val lab = color.convert(ColorSpaces.Oklab)
        return Color(
                (lab.red + delta).coerceIn(band),
                lab.green * .55f,
                lab.blue * .55f,
                1f,
                ColorSpaces.Oklab,
            )
            .convert(ColorSpaces.Srgb)
    }
    val middle = stops[5]
    return SkyPalette(
        night = night,
        stops = stops,
        ink = if (night) Color(0xfff7f3ea) else Color(0xff141312),
        inkSoft = if (night) Color(0xffd8d3c7) else Color(0xff3a3833),
        cloud = shifted(middle, if (night) .055f else .06f),
        cloudEdge = shifted(middle, if (night) .015f else -.02f),
        streak = shifted(middle, if (night) .17f else -.13f),
        flake = shifted(middle, if (night) .2f else .13f),
        sun = settle(Color(if (night) 0xffffd9a0 else 0xfffff3d2)),
        glow = settle(lerp(stops[8], Color(0xffffe9b8), if (night) .25f else .6f)),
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
        drawCircle(palette.sun.copy(alpha = strength), 23.dp.toPx(), center)
    } else if (conditions.moonAltitude > 0) {
        val center = place(conditions.moonAltitude, conditions.moonProgress)
        val radius = 15.dp.toPx()
        // Bright only where nothing has to be read across it.
        val covered = keepOut.hits(center, radius + 6.dp.toPx())
        val lit =
            if (covered) palette.flake.inBand(NIGHT_BAND)
            else lerp(palette.horizon, Color(0xfff4ecd6), (1 - veil * .7).toFloat())
        drawMoon(center, radius, conditions.moonPhase, lit)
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

/** Flat stratus whose summed width is the cloud percentage, so 24% covers 24%. */
private fun DrawScope.drawClouds(cloud: Double?, palette: SkyPalette, bottom: Float) {
    val covered = ((cloud ?: return) / 100).coerceIn(0.0, 1.0).toFloat()
    if (covered < .05f) return
    val rows = 6
    for (row in 0 until rows) {
        // Rows differ, but their average is the reported cover.
        val spread = (clouds.z[row] - .5f) * .7f * min(covered, 1 - covered) * 2
        val width = size.width * (covered + spread).coerceIn(0f, 1f)
        val height = (20 + 22 * clouds.z[rows + row]).dp.toPx()
        val top = bottom * (.03f + row * .125f + clouds.y[row] * .035f)
        val left = (size.width - width) * clouds.x[row]
        val radius = CornerRadius(height / 2, height / 2)
        val inset = if (width > size.width * .97f) height else 0f
        drawRoundRect(
            Brush.verticalGradient(
                0f to palette.cloud.copy(alpha = .8f),
                1f to palette.cloudEdge.copy(alpha = 0f),
                startY = top,
                endY = top + height,
            ),
            Offset(left - inset, top),
            Size(width + inset * 2, height),
            radius,
        )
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
