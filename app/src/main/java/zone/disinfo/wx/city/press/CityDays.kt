package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * The whole days of a page as prints of their own. There is one press, and it stands behind the glass; so in a quiet moment it prints the days aside, one after
 * another, and they hang as pictures on the walls of the page. Only the day that somebody looks at is printed living.
 */

/** A day that the page shows: [day] is its name (of the epoch), [noon] its place on the axis of the hours. The one with [day] [EVE] is no day but the last hour before the days. */
internal class DayAt(val day: Long, val noon: Int) {
    companion object {
        /** The whole picture of the hour [noon] with its quiet ground behind the words, for the moment in which the days come in over it. */
        const val EVE = Long.MIN_VALUE
    }
}

/** What makes two prints of a day the same picture. */
internal data class DayLook(
    val weather: Weather, val amount: Double, val wind: Double, val clock: Double, val rise: Double, val set: Double, val folk: List<Int>, val lay: List<Float>,
    /** The checksum of what is worn then. Who is there does not tell it: a dress may bring nothing but things, or only take some away. */
    val dress: String? = null,
)

/** A day and the [hour] of the axis at which it is printed. */
internal class CityDay(val day: Long, val hour: Int, val look: DayLook)

/** [picture] shows the page from its upper left corner, all of its width and [share] of its height. Nothing falls in it: that is laid over it, so that it never stands. */
internal class DayPrint(val picture: Bitmap, val share: Float, val look: DayLook, /** From the press, with people. Else a small finished picture out of the pack. */ val printed: Boolean)

internal object CityDays {
    /** Hours from noon, the nearest first: as far as a day of June goes. */
    private val BESIDE = IntArray(18) { if (it % 2 == 0) -it / 2 else it / 2 + 1 }

    /** The parts of a day: early, before noon, after it, and late, each with a light of its own. */
    private fun part(hour: Double, sun: DayLight): Int = if (hour < sun.sunrise + 2) 0 else if (hour > sun.sunset - 1.6) 3 else if (hour < 12.5) 1 else 2

    /**
     * For each of the days, in their order, the hour at which it is printed: while the sun is up, in the very weather of its noon, and near noon where nothing speaks against it. Three
     * sunny days would be one picture three times, so a day like the one before is printed in another part of the day, early or late, and with other people.
     */
    fun hours(numbers: CityNumbers, hours: Hours, company: Company, noons: List<Int>): List<Int> = CityCast(numbers).let { cast -> hours(hours, noons) { folk(cast, hours, company, it).toSet() } }

    /** The same for any picture: [folk] says who is there at an hour. */
    fun hours(hours: Hours, noons: List<Int>, folk: (Int) -> Set<Int>): List<Int> {
        val chances = noons.map { noon ->
            val weather = hours.air(noon.toDouble()).weather
            BESIDE.map { noon + it }.filter { h ->
                h >= 0 && (h == noon || hours.light(h.toDouble()).let { it.seen && hours.clock(h.toDouble()) > it.sunrise + .5 && hours.clock(h.toDouble()) < it.sunset - .3 } &&
                    hours.air(h.toDouble()).run { this.weather == weather && done >= 1 })
            }.ifEmpty { listOf(noon) }
        }
        val there = chances.flatten().distinct().associateWith(folk)
        val seen = ArrayList<Set<Int>>()
        /** The parts of the day in which each weather was printed last; a little cloud makes no other light. */
        val parts = HashMap<Weather, List<Int>>()
        return noons.indices.map { i ->
            // Who is there at each of these hours, a boat on the river or a coat on its hook, makes none of them another picture.
            val always = chances[i].map(there::getValue).reduce(Set<Int>::intersect)
            val weather = hours.air(noons[i].toDouble()).weather.let { if (it == Weather.Few) Weather.Clear else it }
            val before = parts[weather].orEmpty()
            fun part(h: Int) = part(hours.clock(h.toDouble()), hours.light(h.toDouble()))
            chances[i].minBy { h ->
                val who = there.getValue(h) - always
                fun like(other: Set<Int>?) = if (other == null) 0.0 else if (who.isEmpty()) if (other == there.getValue(h)) 1.0 else 0.0 else who.intersect(other).size.toDouble() / who.size
                val again = part(h).let { p -> (if (p == before.getOrNull(0)) 5 else 0) + if (p == before.getOrNull(1)) 2.5 else if (p == before.getOrNull(2)) 1.8 else 0.0 }
                abs(h - noons[i]) * .2 + again + 4 * like(seen.lastOrNull()) + 3 * like(seen.getOrNull(seen.size - 2)) + seen.dropLast(2).sumOf { like(it) } * 1.5
            }.also {
                seen += there.getValue(it)
                parts[weather] = listOf(part(it)) + before.take(2)
            }
        }
    }

    /** Who is there, without boats and birds that are always about. */
    private fun folk(cast: CityCast, hours: Hours, company: Company, hour: Int): List<Int> =
        cast.at(hours, hour.toDouble(), company).filter { !it.plant && !it.soft }.map { it.figure }

    fun look(numbers: CityNumbers, hours: Hours, company: Company, hour: Int, lay: PressLay): DayLook {
        val h = hour.toDouble()
        val air = hours.air(h)
        val sun = hours.light(h)
        return DayLook(
            air.weather, listOf(air.few, air.lid, air.fog, air.rain, air.drizzle, air.fall, air.lie, air.wet).fold(0.0) { a, b -> a * 7 + (b * 100).roundToInt() }, air.wind, hours.clock(h), sun.sunrise, sun.sunset,
            folk(CityCast(numbers), hours, company, hour), listOf(lay.width.toFloat(), lay.height.toFloat(), lay.x0, lay.y0, lay.dots),
            numbers.dress?.sha256?.takeIf { hours.isDressed(h) },
        )
    }

    /** Dots of a print of a day, and of the last hour, which is seen as large as the page. */
    const val DAY = 620_000
    const val WHOLE = 1_300_000

    /**
     * What a chip gives (four bytes a dot, red first, from the lowest row up): the upper [share] of it, made smaller to at most [most] dots. Every dot is the mean of those it covers.
     */
    fun smaller(bytes: ByteBuffer, width: Int, height: Int, share: Float, most: Int): Pixels {
        val rows = max(1, (height * share).roundToInt())
        val by = min(1.0, sqrt(most / (width.toDouble() * rows)))
        val w = max(1, (width * by).roundToInt())
        val h = max(1, (rows * by).roundToInt())
        val sums = Array(3) { FloatArray(w) }
        val out = IntArray(w * h)
        val row = ByteArray(width * 4)
        // Where each column of the source goes, and how much of it goes to the next one.
        val to = IntArray(width) { ((it + .5) * w / width - 1e-9).toInt().coerceIn(0, w - 1) }
        val count = IntArray(w)
        for (c in to) count[c]++
        var y = 0
        for (line in 0 until h) {
            val end = if (line == h - 1) rows else ((line + 1L) * rows / h).toInt()
            sums.forEach { it.fill(0f) }
            val from = y
            while (y < end) {
                bytes.position((height - 1 - y) * width * 4)
                bytes.get(row)
                for (x in 0 until width) for (j in 0..2) sums[j][to[x]] += (row[x * 4 + j].toInt() and 255).toFloat()
                y++
            }
            for (x in 0 until w) {
                val n = max(1, count[x] * (y - from))
                var c = 255 shl 24
                for (j in 0..2) c = c or ((sums[j][x] / n + .5f).toInt().coerceIn(0, 255) shl (16 - 8 * j))
                out[line * w + x] = c
            }
        }
        return Pixels(w, h, out)
    }

    /** The same of a finished picture that fills the window. */
    fun upper(picture: Pixels, share: Float): Pixels = max(1, (picture.height * share).roundToInt()).let { h -> if (h >= picture.height) picture else Pixels(picture.width, h, picture.dots.copyOf(picture.width * h)) }
}

/** A piece of the page, in dp: left, top, width, height. */
internal class Cut(val left: Float, val top: Float, val width: Float, val height: Float)

/** How a small print is cut out of a picture: whole people, some skyline, and never twice the same piece beside each other. */
internal object DayCut {
    private val WIDE = doubleArrayOf(1.0, .8, .84, .9, .74, .8, .88, .78, 1.0, .82)
    /** The middle of the piece, in the width of the page, and how far it lies under the horizon, in its own height. */
    private val ASIDE = doubleArrayOf(.5, .4, .62, .5, .34, .66, .5, .6, .42, .6)
    private val UNDER = doubleArrayOf(.12, .26, .14, .22, .24, .1, .2, .24, .12, .2)

    /**
     * The piece of a page of [width] x [height] dp for the print [i] whose width is [aspect] times its height. [horizon]: its height on the page; [people]: whom the picture shows
     * (left, top, right, bottom). Two or three of ten prints go close to somebody.
     */
    fun of(i: Int, aspect: Float, width: Float, height: Float, horizon: Float, people: List<FloatArray>): Cut {
        if (i % 4 == NEAR) near(aspect, width, height, people)?.let { return it }
        var best: Cut? = null
        var least = Double.MAX_VALUE
        val n = i % WIDE.size
        for (step in 0..6) {
            val z = WIDE[n] - .12 + step * .06
            if (z > 1.0001 || z < .6) continue
            var w = (z * width).toFloat()
            var h = w / aspect
            if (h > height) {
                h = height
                w = h * aspect
            }
            for (a in 0..ACROSS) for (b in 0..DOWN) {
                val left = (width - w) * a / ACROSS
                val top = (height - h) * b / DOWN
                var cost = abs((left + w / 2) / width - ASIDE[n]) * 6 + abs((top + h / 2 - horizon) / h - UNDER[n]) * 9 + abs(z - WIDE[n]) * 5
                // The line of the horizon lies inside, with some sky over it.
                val isBare = horizon < top + h * .12f || horizon > top + h * .8f
                if (isBare) cost += 12
                var there = 0
                for (p in people) {
                    val inside = max(0f, min(p[2], left + w) - max(p[0], left)) * max(0f, min(p[3], top + h) - max(p[1], top)) / max(1f, (p[2] - p[0]) * (p[3] - p[1]))
                    if (inside <= 0) continue
                    // Rather no skyline than half a head. And a little air round them: a nose at the very edge is not well either.
                    if (inside < .999f) cost += (if (p[3] - p[1] > SMALL) 30 else 6) + 10 * min(inside, 1 - inside)
                    else {
                        there++
                        if (p[0] < left + AIR || p[1] < top + AIR || p[2] > left + w - AIR || p[3] > top + h - AIR) cost += 4
                    }
                }
                // Sky or planks alone are no picture: where a low frame cannot have both, it shows somebody and no skyline.
                if (people.isNotEmpty() && there == 0) cost += if (isBare) 60 else 7
                if (cost < least) {
                    least = cost
                    best = Cut(left, top, w, h)
                }
            }
            if (h >= height) break
        }
        return best ?: Cut(0f, 0f, width, min(height, width / aspect))
    }

    /** Close to the tallest of [people], who stands to one side with the ground under the feet and room before the eyes. Null where that would cut somebody else, or show next to all. */
    private fun near(aspect: Float, width: Float, height: Float, people: List<FloatArray>): Cut? {
        val who = people.filter { it[3] - it[1] > SMALL && it[0] >= AIR && it[2] <= width - AIR && it[3] <= height - AIR }.maxByOrNull { it[3] - it[1] } ?: return null
        val tall = who[3] - who[1]
        val broad = who[2] - who[0]
        val h = max(max(tall * 1.35f, (broad + 4 * AIR) / aspect), width * CLOSEST / aspect)
        val w = h * aspect
        if (w > width * .7f || h > height) return null
        val middle = (who[0] + who[2]) / 2
        val top = (who[3] + h * .1f - h).coerceIn(0f, height - h)
        return listOf(.38f, .62f, .5f, .3f, .7f).map { Cut((middle - w * it).coerceIn(0f, width - w), top, w, h) }.firstOrNull { c ->
            people.all { p ->
                val isOut = p[2] <= c.left || p[0] >= c.left + w || p[3] <= top || p[1] >= top + h
                isOut || p[0] >= c.left && p[2] <= c.left + w && p[1] >= top && p[3] <= top + h || p[3] - p[1] <= SMALL
            }
        }
    }

    /** Which of four prints goes near, and how much of the width of the page it shows at least: closer, the dots of the print would be seen. */
    private const val NEAR = 2
    private const val CLOSEST = .4f

    private const val AIR = 4f
    /** Up to this height, in dp, somebody is a boat on the far side. */
    private const val SMALL = 36f
    /** Places that are tried. Downwards many: between a head and the skyline there is often little room. */
    private const val ACROSS = 12
    private const val DOWN = 32
}
