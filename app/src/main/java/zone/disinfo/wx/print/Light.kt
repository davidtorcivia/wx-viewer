package zone.disinfo.wx.print

import kotlin.math.max
import kotlin.math.min

/**
 * With which inks the river is printed at one moment. Most of it is one row of numbers, [v], so that going from one hour
 * to the next is one straight line through all of them; [LightScript] says which number is what. Inks stand there as
 * density, the logarithm of paper over ink, because that is how inks mix.
 *
 * One object is made once and filled again for every frame.
 */
internal class Light(size: Int) {
    val v = FloatArray(size)
    var hour = 0f
    /** Which of the two cuttings is on the press. */
    var storm = false
    /** Place and radius, dp. */
    val sun = FloatArray(3)
    val moon = FloatArray(3)
    /** How many of the strokes fall, 0 to 1, and how far they lean: 1 is 45 degrees. */
    var rain = 0f
    var slant = 0f
    /** 0 to 1, how much of the smoke stands. */
    var smoke = 0f
    /** Whether the pines are bent. */
    var bent = false
    /** The clouds that hang there, largest first, by their number in [LightScript.clouds]. */
    val clouds = IntArray(MAX_CLOUDS)
    var cloudCount = 0
    /** People and animals: the figure's number, its place in dp, mirrored + 2 x behind the farm, its small gesture. */
    val who = IntArray(MAX_FIGURES)
    val whoX = FloatArray(MAX_FIGURES)
    val whoY = FloatArray(MAX_FIGURES)
    val whoWay = IntArray(MAX_FIGURES)
    val whoGesture = IntArray(MAX_FIGURES)
    var whoCount = 0

    companion object {
        const val MAX_CLOUDS = 3
        const val MAX_FIGURES = 8
    }
}

/** A figure at rest moves a little: on the steps [on] of every [every] it stands in the pose [pose]. */
internal class Gesture(val pose: Int, val every: Int, val on: Long, val pose2: Int, val on2: Long) {
    /** The pose on this [step] of the moving picture; [rest] when it does not move or it is not the time. */
    fun pose(rest: Int, step: Int): Int {
        if (step < 0) return rest
        val bit = 1L shl step % every
        return if (pose2 >= 0 && on2 and bit != 0L) pose2 else if (on and bit != 0L) pose else rest
    }
}

/**
 * The colour script of two days over the river: [at] gives the light at any moment of its 48 hours, the same numbers as
 * the script of the web page. The numbers come from there: scripts/river/lights.js, by way of scripts/river/bake.js.
 */
internal class LightScript(file: RiverFile) {
    private val columns = HashMap<String, Int>()
    private val size: Int

    init {
        val sizes = file.row("columns.size")
        var at = 0
        file.words("columns").forEachIndexed { i, name ->
            columns[name] = at
            at += sizes[i].toInt()
        }
        size = at
    }

    /** Where in [Light.v] the numbers called [name] begin. */
    fun column(name: String): Int = requireNotNull(columns[name]) { "No column $name" }

    private class Keys(val hours: FloatArray, val names: List<String>, val rows: Array<FloatArray>)

    private fun keys(file: RiverFile, name: String): Keys {
        val hours = file.row("light.$name.h")
        val all = file.row("light.$name")
        require(all.size == hours.size * size) { "The lights of $name do not fit their columns" }
        return Keys(hours, file.words("light.$name.name"), Array(hours.size) { k -> FloatArray(size) { all[it * hours.size + k] } })
    }

    private class Steps(val starts: FloatArray, val events: FloatArray)

    private val storm = keys(file, "storm")
    private val calm = keys(file, "calm")
    private val stormSteps = Steps(file.row("walks.storm"), file.row("steps.storm"))
    private val calmSteps = Steps(file.row("walks.calm"), file.row("steps.calm"))
    private val sun = file.row("sun")
    private val moon = file.row("moon")
    private val smoke = file.row("smoke")
    private val words = file.row("text.words")
    private val numerals = file.row("text.numeral")
    private val clouds0 = column("clouds")
    private val order = column("cloud.order")
    private val wind = column("wind")
    private val rain = column("rain.amount")

    /** The hour at which the other cutting comes on the press, in the darkest hour of the night. */
    val swap = file.number("swap")
    val clouds = file.words("clouds")
    private val slides = clouds.indexOf("combs")
    /** Every cloud's first row on its sheet, first height, height, and whether it hangs from the top. */
    val cloudBox = file.row("clouds.box")
    val gestures: List<Gesture> = file.row("gestures").let { g ->
        file.row("gestures.at").map { start ->
            var i = start.toInt()
            fun next() = g[i++].toInt()
            fun steps(): Long {
                var all = 0L
                repeat(next()) { all = all or (1L shl next()) }
                return all
            }
            val pose = next()
            val every = next()
            require(every in 1..63) { "A gesture of $every steps" }
            val on = steps()
            Gesture(pose, every, on, next(), steps())
        }
    }

    fun light() = Light(size)

    /** Fills [to] with the light at [hour], 0 to [HOURS]. Makes no garbage. */
    fun at(hour: Float, to: Light) {
        val h = hour.coerceIn(0f, HOURS)
        val storm = h < swap
        val keys = if (storm) this.storm else calm
        val i = key(keys, h)
        val a = keys.rows[i]
        val b = keys.rows[i + 1]
        val t = ((h - keys.hours[i]) / (keys.hours[i + 1] - keys.hours[i])).coerceIn(0f, 1f)
        val v = to.v
        for (k in v.indices) v[k] = a[k] + (b[k] - a[k]) * t
        to.hour = h
        to.storm = storm
        for (n in clouds.indices) if (n != slides) {
            // A cloud slides in from outside at its full ink, so only its last trace fades.
            val p = a[clouds0 + n * CLOUD]
            val q = b[clouds0 + n * CLOUD]
            if ((p > 0) != (q > 0)) v[clouds0 + n * CLOUD] = max(p, q) * min(1f, (if (q > 0) t else 1 - t) / .12f)
        }
        largest(to, a)
        table(sun, 4, h, to.sun)
        table(moon, 4, h, to.moon)
        to.slant = v[wind] / 50
        // The last strokes go one by one.
        to.rain = v[rain] * (if (h < 20) (10.9f - h) / .6f else (30.95f - h) / .5f).coerceIn(0f, 1f)
        to.bent = h < 12.6f || h > 27.8f && h < 32.6f
        to.smoke = 0f
        for (k in smoke.indices step 2) to.smoke = max(to.smoke, min((h - smoke[k]) / .12f + .5f, (smoke[k + 1] - h) / .12f + .5f).coerceIn(0f, 1f))
        people(if (storm) stormSteps else calmSteps, h, to)
    }

    /** What the picture shows at [hour], in a few words. */
    fun name(hour: Float): String {
        val h = hour.coerceIn(0f, HOURS)
        val keys = if (h < swap) storm else calm
        val i = key(keys, h)
        return keys.names[if (h - keys.hours[i] < (keys.hours[i + 1] - keys.hours[i]) / 2) i else i + 1]
    }

    /** Opaque ARGB for words over the sky and for large figures. They change at one moment, never half and half. */
    fun words(hour: Float) = last(words, hour)
    fun numeral(hour: Float) = last(numerals, hour)

    private fun key(keys: Keys, h: Float): Int {
        var i = 0
        while (i < keys.hours.size - 2 && keys.hours[i + 1] <= h) i++
        return i
    }

    /** The three clouds with the most ink; of two alike the one the script names first at this key. */
    private fun largest(to: Light, key: FloatArray) {
        to.cloudCount = 0
        for (n in clouds.indices) {
            val s = to.v[clouds0 + n * CLOUD]
            if (s <= .015f) continue
            var i = to.cloudCount
            while (i > 0) {
                val other = to.clouds[i - 1]
                val so = to.v[clouds0 + other * CLOUD]
                if (so > s || so == s && key[order + other] < key[order + n]) break
                if (i < Light.MAX_CLOUDS) to.clouds[i] = other
                i--
            }
            if (i < Light.MAX_CLOUDS) {
                to.clouds[i] = n
                if (to.cloudCount < Light.MAX_CLOUDS) to.cloudCount++
            }
        }
    }

    /** Lines of an hour and [width] - 1 numbers, straight in between. */
    private fun table(t: FloatArray, width: Int, h: Float, to: FloatArray) {
        var i = 0
        while (i < t.size / width - 2 && t[(i + 1) * width] < h) i++
        val a = i * width
        val b = a + width
        val f = ((h - t[a]) / (t[b] - t[a])).coerceIn(0f, 1f)
        for (k in 0 until width - 1) to[k] = t[a + 1 + k] + (t[b + 1 + k] - t[a + 1 + k]) * f
    }

    private fun people(steps: Steps, h: Float, to: Light) {
        to.whoCount = 0
        for (w in steps.starts.indices) {
            var low = steps.starts[w].toInt()
            var high = if (w + 1 < steps.starts.size) steps.starts[w + 1].toInt() else steps.events.size / STEP
            while (high - low > 1) {
                val middle = (low + high) / 2
                if (steps.events[middle * STEP] <= h) low = middle else high = middle
            }
            val e = low * STEP
            val figure = steps.events[e + 1].toInt()
            if (figure < 0 || to.whoCount == Light.MAX_FIGURES) continue
            val i = to.whoCount++
            to.who[i] = figure
            to.whoX[i] = steps.events[e + 2]
            to.whoY[i] = steps.events[e + 3]
            to.whoWay[i] = steps.events[e + 4].toInt()
            to.whoGesture[i] = steps.events[e + 5].toInt()
        }
    }

    private fun last(t: FloatArray, hour: Float): Int {
        var i = 0
        while (i + 4 < t.size && t[i + 4] <= hour) i += 4
        return (255 shl 24) or (t[i + 1].toInt() shl 16) or (t[i + 2].toInt() shl 8) or t[i + 3].toInt()
    }

    companion object {
        const val HOURS = 48f
        /** Numbers of one cloud in a row: strength, x, y, then its grey, its black and the light along its foot. */
        const val CLOUD = 15
        private const val STEP = 6
    }
}
