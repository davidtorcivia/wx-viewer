package zone.disinfo.wx.sheet

import java.time.LocalDate
import kotlin.math.max
import kotlin.math.sin
import zone.disinfo.wx.city.press.Air
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Weather

/** The eight pictures of a setting by the names of SHEET.md. */
internal enum class SheetPicture(val word: String) {
    Storm("storm"), Snow("snow"), Fog("fog"), Clear("clear"), Low("low"), Night("night"), Grey("grey"), Bare("bare");

    companion object {
        /** Null for a name this app does not know: a pack may have more. */
        fun of(word: String): SheetPicture? = entries.find { it.word == word }
    }
}

/** What falls over a picture. Sleet and ice come as snow. */
internal enum class SheetFall { None, Rain, Snow }

/** The side of the page from which the wind blows. */
internal enum class WindSide { Left, Right }

/**
 * An hour as the app knows it; null is what nobody has told. The weather of [sky] is that of SkyRule, by which the words speak too, so picture and words agree.
 * [cloud]: the part of the sky that is closed, 0 to 1. [depth]: inches of snow that lie. [sun]: its height in degrees; [isDay] stands in for it. [gust] in miles an hour, [from] in degrees, 270 is west.
 */
internal class ToldHour(
    val sky: HourSky?, val date: LocalDate?, val cloud: Double? = null, val depth: Double? = null, val sun: Double? = null, val isDay: Boolean? = null, val gust: Double? = null, val from: Double? = null,
)

/**
 * The [picture] for an hour, and how much of everything, from 0 to 1. [strength]: of what falls. [night]: how far the picture goes through the night's inks; 0 for one that was printed for its own dark.
 * [wind]: how strong the gusts are, in the measure of FORMAT.md: at .8 a storm bends the tree as it is drawn. [side] is null as long as nobody has told of a wind that has one.
 */
internal data class SheetLook(val picture: SheetPicture, val fall: SheetFall, val strength: Float, val night: Float, val wind: Float, val side: WindSide?)

/**
 * From the hours of a forecast to pictures, "How the app chooses" in SHEET.md: weather first, then the hour, then the season.
 *
 * Between neighbours a picture changes only for a reason. SkyRule has already smoothed the weathers; here three limits have a band in which all stays as it was: a sky that is nearly closed, the last
 * snow on the ground, and a wind that blows neither from the left nor from the right.
 */
internal object SheetChoice {
    /**
     * One look for each of the hours, in their order. [bare]: the months of the picture `bare` at this place, [Home.bare]. [there]: the pictures the pack has; one that is missing is replaced by the
     * nearest. The list is empty only if there is no picture at all.
     */
    fun hours(told: List<ToldHour>, bare: Set<Int>, there: Set<SheetPicture> = SheetPicture.entries.toSet()): List<SheetLook> {
        if (there.isEmpty()) return emptyList()
        val closed = closed(told)
        var isWhite = false
        var side: WindSide? = null
        val wishes = told.mapIndexed { i, h ->
            isWhite = white(h, isWhite)
            side = side(h, side)
            wish(h, closed[i], isWhite, side, h.date != null && h.date.monthValue in bare)
        }
        return wishes.mapIndexed { i, w -> look(if (isNoonOfLowDay(wishes, i)) w.with(SheetPicture.Low) else w, there) }
    }

    /** An hour by itself. */
    fun hour(told: ToldHour, bare: Set<Int>, there: Set<SheetPicture> = SheetPicture.entries.toSet()): SheetLook? = hours(listOf(told), bare, there).firstOrNull()

    private class Wish(val picture: SheetPicture, val fall: SheetFall, val strength: Double, val sun: Double, val wind: Double, val side: WindSide?, val isBare: Boolean) {
        fun with(picture: SheetPicture) = Wish(picture, fall, strength, sun, wind, side, isBare)
    }

    private fun wish(h: ToldHour, isClosed: Boolean, isWhite: Boolean, side: WindSide?, isBare: Boolean): Wish {
        val weather = h.sky?.weather
        val amount = h.sky?.amount?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: USUAL
        val sun = height(h)
        val picture = when (weather) {
            Weather.Thunder, Weather.Rain, Weather.Drizzle -> SheetPicture.Storm
            Weather.Snow, Weather.Ice -> SheetPicture.Snow
            Weather.Fog, Weather.Smoke -> SheetPicture.Fog
            else -> when {
                isWhite -> SheetPicture.Snow
                isClosed -> if (isBare) SheetPicture.Bare else SheetPicture.Grey
                sun > HIGH -> if (isBare) SheetPicture.Bare else SheetPicture.Clear
                sun >= 0 -> SheetPicture.Low
                else -> SheetPicture.Night
            }
        }
        // Rain under .12 is not printed; so the least drizzle that the words name lies above it.
        val (fall, strength) = when (weather) {
            Weather.Drizzle -> SheetFall.Rain to .15 + .2 * amount
            Weather.Rain -> SheetFall.Rain to .3 + .7 * amount
            Weather.Thunder -> SheetFall.Rain to .45 + .55 * amount
            Weather.Snow -> SheetFall.Snow to .25 + .75 * amount
            Weather.Ice -> SheetFall.Snow to .25 + .35 * amount
            else -> SheetFall.None to 0.0
        }
        return Wish(picture, fall, strength, sun, wind(h, weather, amount), side, isBare)
    }

    /* ---------------------------------------------------------------- the sky and the ground */

    /** Hour by hour. One hour between two of the other kind goes with them if its cloud is not far from the limit: nobody would call that a change of the sky. */
    private fun closed(told: List<ToldHour>): List<Boolean> {
        var before: Boolean? = null
        val out = told.mapTo(ArrayList()) { h -> closed(h, before).also { before = it } }
        for (i in 1 until out.lastIndex) if (out[i] != out[i - 1] && out[i - 1] == out[i + 1] && told[i].cloud.let { it != null && it in OPENS - FAR..CLOSES + FAR }) out[i] = out[i - 1]
        return out
    }

    /** As the weather is named; but where the cloud is near the limit, and in an hour that says nothing, the sky stays as it was. [before] is null in the first hour. */
    private fun closed(h: ToldHour, before: Boolean?): Boolean {
        val cloud = h.cloud?.takeIf { it.isFinite() }
        val isNear = cloud != null && cloud in OPENS..CLOSES
        return when (h.sky?.weather) {
            Weather.Thunder, Weather.Rain, Weather.Drizzle, Weather.Snow, Weather.Ice -> true
            Weather.Overcast -> if (isNear) before ?: true else true
            Weather.Clear, Weather.Few -> if (isNear) before ?: false else false
            null -> if (cloud == null || isNear) before ?: false else cloud > CLOSES
            else -> false
        }
    }

    private fun white(h: ToldHour, before: Boolean): Boolean {
        val depth = h.depth?.takeIf { it.isFinite() && it >= 0 }
        return when {
            h.sky?.weather == Weather.Snowy -> true
            depth == null -> before && h.sky == null
            else -> depth >= if (before || h.sky?.weather == Weather.Snow) GONE else SHOWS
        }
    }

    /** The height of the sun; by day or night alone it stands high or deep, and where nothing is told it is day. */
    private fun height(h: ToldHour): Double = h.sun?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: if (h.isDay == false) -HALF else HALF

    /** Where the sun of a winter's noon in the north only just comes over the limit, one hour of another picture between two of low sun would be a flicker. */
    private fun isNoonOfLowDay(all: List<Wish>, i: Int): Boolean =
        i in 1 until all.lastIndex && all[i].sun in HIGH..HIGH + 2 && (all[i].picture == SheetPicture.Clear || all[i].picture == SheetPicture.Bare) &&
            all[i - 1].picture == SheetPicture.Low && all[i + 1].picture == SheetPicture.Low

    /* ---------------------------------------------------------------- the wind */

    private fun wind(h: ToldHour, weather: Weather?, amount: Double): Double {
        val told = listOfNotNull(h.sky?.wind, h.gust?.let { it * STEADY }).filter { it.isFinite() && it >= 0 }.maxOrNull()
        return ((told ?: Air.of(weather ?: Weather.Few, amount).wind) / STRONGEST).coerceIn(0.0, 1.0)
    }

    /** As on a map, west is left. A wind from the north or the south has no side of its own, and a calm none at all: they keep the one there was. */
    private fun side(h: ToldHour, before: WindSide?): WindSide? {
        val from = h.from?.takeIf { it.isFinite() } ?: return before
        if (max(h.sky?.wind ?: 0.0, h.gust ?: 0.0).let { it.isNaN() || it < CALM }) return before
        val east = sin(Math.toRadians(from))
        return if (east > ASIDE) WindSide.Right else if (east < -ASIDE) WindSide.Left else before
    }

    /* ---------------------------------------------------------------- the picture that is there */

    private fun look(w: Wish, there: Set<SheetPicture>): SheetLook {
        val picture = order(w).first { it in there }
        // Night and low sun are printed for their own light; every other picture goes into the dark through the night's inks, as FORMAT.md has it.
        val isOwn = picture == SheetPicture.Night || picture == SheetPicture.Low && w.picture == SheetPicture.Low
        return SheetLook(picture, w.fall, w.strength.toFloat(), if (isOwn) 0f else dark(w.sun).toFloat(), w.wind.toFloat(), w.side)
    }

    /** All pictures, the wished one first and then the nearest. No summer leaves in January if there is another way, no snow that nobody has seen, and after dark rather the night than a day with hard shadows. */
    private fun order(w: Wish): List<SheetPicture> {
        val near = when (w.picture) {
            SheetPicture.Clear -> listOf(SheetPicture.Low, SheetPicture.Grey)
            SheetPicture.Low -> listOf(SheetPicture.Clear, SheetPicture.Grey)
            else -> listOf(SheetPicture.Grey, SheetPicture.Clear, SheetPicture.Low)
        }
        val night = listOf(SheetPicture.Night)
        val bare = listOf(SheetPicture.Bare)
        val isDark = w.sun < 0
        return listOf(w.picture) + (if (w.isBare) bare else emptyList()) + (if (isDark) near.take(1) + night + near.drop(1) else near) +
            bare + SheetPicture.Fog + night + SheetPicture.Storm + SheetPicture.Snow
    }

    private fun dark(sun: Double): Double = ((2 - sun) / 11).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

    /** Of a weather whose amount nobody has told. */
    private const val USUAL = .6
    /** Degrees: over this the sun is high. */
    private const val HIGH = 12.0
    private const val HALF = 30.0
    /** SkyRule closes the sky at .70. */
    private const val OPENS = .65
    private const val CLOSES = .75
    private const val FAR = .15
    /** Inches of snow from which the ground is white, as in SkyRule, and under which it no longer is. */
    private const val SHOWS = .5
    private const val GONE = .25
    /** Miles an hour. */
    private const val CALM = 3.0
    private const val STRONGEST = 35.0
    /** How much of a gust counts as wind that lasts. */
    private const val STEADY = .7
    /** The sine of twenty degrees. */
    private const val ASIDE = .34
}
