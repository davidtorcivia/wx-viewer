package zone.disinfo.wx.ui

import androidx.compose.ui.graphics.Color
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*
import zone.disinfo.wx.data.*

// The exact temperature palette from sref-viewer/frontend/js/signal.js.
// Convert OKLCH to sRGB locally so no CSS/WebView or runtime color dependency is needed.
private val temperatureRamp =
    listOf(
        doubleArrayOf(-10.0, .42, .09, 290.0),
        doubleArrayOf(10.0, .50, .11, 272.0),
        doubleArrayOf(20.0, .55, .10, 262.0),
        doubleArrayOf(32.0, .63, .09, 238.0),
        doubleArrayOf(40.0, .68, .09, 225.0),
        doubleArrayOf(55.0, .79, .07, 170.0),
        doubleArrayOf(65.0, .85, .11, 98.0),
        doubleArrayOf(75.0, .77, .15, 58.0),
        doubleArrayOf(85.0, .65, .19, 34.0),
        doubleArrayOf(95.0, .53, .18, 22.0),
        doubleArrayOf(110.0, .42, .15, 12.0),
    )
internal fun rampAt(temp: Double): DoubleArray {
    if (temp <= temperatureRamp.first()[0]) return temperatureRamp.first().copyOfRange(1, 4)
    for (i in 1 until temperatureRamp.size) {
        val a = temperatureRamp[i - 1]
        val b = temperatureRamp[i]
        if (temp <= b[0]) {
            val t = (temp - a[0]) / (b[0] - a[0])
            return DoubleArray(3) { a[it + 1] + (b[it + 1] - a[it + 1]) * t }
        }
    }
    return temperatureRamp.last().copyOfRange(1, 4)
}

internal fun oklch(l: Double, c: Double, h: Double): Color {
    val a = c * cos(Math.toRadians(h))
    val b = c * sin(Math.toRadians(h))
    val x = (l + .3963377774 * a + .2158037573 * b).pow(3)
    val y = (l - .1055613458 * a - .0638541728 * b).pow(3)
    val z = (l - .0894841775 * a - 1.291485548 * b).pow(3)
    fun gamma(v: Double): Float =
        (if (v <= .0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - .055)
            .coerceIn(0.0, 1.0)
            .toFloat()
    return Color(
        gamma(4.0767416621 * x - 3.3077115913 * y + .2309699292 * z),
        gamma(-1.2684380046 * x + 2.6097574011 * y - .3413193965 * z),
        gamma(-.0041960863 * x - .7034186147 * y + 1.707614701 * z),
    )
}

fun temperatureColor(temp: Double?): Color {
    if (temp == null) return Color(0xffdcd7cb)
    val v = rampAt(temp)
    return oklch(v[0], v[1], v[2])
}

/**
 * The field's hue by temperature: green through the comfortable 65 to 75, turning quickly to gold
 * above. The same table as the web's `fieldHue`, so a place is the same color in both.
 */
private val fieldHues =
    listOf(
        -10.0 to 290.0, 10.0 to 272.0, 20.0 to 262.0, 32.0 to 238.0, 45.0 to 205.0, 55.0 to 180.0,
        65.0 to 152.0, 75.0 to 138.0, 80.0 to 85.0, 85.0 to 60.0, 90.0 to 42.0, 95.0 to 30.0,
        110.0 to 15.0,
    )

internal fun fieldHue(temp: Double): Double {
    if (temp <= fieldHues.first().first) return fieldHues.first().second
    for (i in 1 until fieldHues.size) {
        val (t1, h1) = fieldHues[i]
        if (temp <= t1) {
            val (t0, h0) = fieldHues[i - 1]
            return h0 + (h1 - h0) * (temp - t0) / (t1 - t0)
        }
    }
    return fieldHues.last().second
}

/** The land under the hero's sky: the field's own hue, far enough from it in lightness to be land. */
internal fun groundColor(temp: Double?, night: Boolean): Color {
    val chroma = temp?.let { rampAt(it)[1].coerceIn(.08, if (night) .12 else .15) } ?: .012
    return oklch(if (night) .42 else .72, chroma, temp?.let(::fieldHue) ?: 85.0)
}

fun degrees(f: Double?, units: DisplayUnits): String =
    f?.takeIf { it.isFinite() }?.let { "${units.toTemp(it).roundToInt()}°" } ?: "--"

fun wind(mph: Double?, units: DisplayUnits): String =
    mph?.takeIf { it.isFinite() }?.let { "${units.toWind(it).roundToInt()} ${units.windLabel}" }
        ?: "--"

fun rain(inches: Double?, units: DisplayUnits, snow: Boolean = false): String =
    inches?.let { units.precip(it, snow) } ?: "--"

fun clock(time: Long, zone: String, pattern: String = "h a"): String = runCatching {
    DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
        .withZone(ZoneId.of(zone))
        .format(Instant.ofEpochMilli(time))
}.getOrDefault("")

fun direction(degrees: Double?): String =
    degrees
        ?.let {
            listOf(
                "N",
                "NNE",
                "NE",
                "ENE",
                "E",
                "ESE",
                "SE",
                "SSE",
                "S",
                "SSW",
                "SW",
                "WSW",
                "W",
                "WNW",
                "NW",
                "NNW",
            )[((it / 22.5).roundToInt() % 16 + 16) % 16]
        }
        .orEmpty()

fun humidity(temp: Double?, dew: Double?): String {
    if (temp == null || dew == null) return "—"
    val c = (temp - 32) * 5 / 9
    val d = (dew - 32) * 5 / 9
    return "${(100*exp(17.625*d/(243.04+d))/exp(17.625*c/(243.04+c))).coerceIn(0.0,100.0).roundToInt()}%"
}

fun feelsLike(temp: Double?, dew: Double?, windMph: Double?): Double? {
    if (temp == null || dew == null || windMph == null) return null
    if (temp <= 50 && windMph > 3)
        return 35.74 + .6215 * temp - 35.75 * windMph.pow(.16) + .4275 * temp * windMph.pow(.16)
    if (temp >= 80) {
        val c = (temp - 32) * 5 / 9
        val d = (dew - 32) * 5 / 9
        val rh =
            (100 * exp(17.625 * d / (243.04 + d)) / exp(17.625 * c / (243.04 + c))).coerceIn(
                0.0,
                100.0,
            )
        return max(
            temp,
            -42.379 + 2.04901523 * temp + 10.14333127 * rh -
                .22475541 * temp * rh -
                .00683783 * temp * temp -
                .05481717 * rh * rh + .00122874 * temp * temp * rh + .00085282 * temp * rh * rh -
                .00000199 * temp * temp * rh * rh,
        )
    }
    return temp
}

/** One color per precipitation family, with explicit unknown coverage. */
fun precipitationColor(kind: PrecipKind, dark: Boolean): Color {
    val c = wxColors(dark)
    return when (kind) {
        PrecipKind.RAIN -> c.rain
        PrecipKind.SNOW,
        PrecipKind.WET_SNOW -> c.snow
        PrecipKind.SLEET,
        PrecipKind.FREEZING_RAIN -> c.ice
        PrecipKind.UNKNOWN -> c.inkSoft
    }
}
