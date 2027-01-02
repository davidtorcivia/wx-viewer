package zone.disinfo.wx.sheet

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.CityDay
import zone.disinfo.wx.city.press.CityDays
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayAt
import zone.disinfo.wx.city.press.DayLook
import zone.disinfo.wx.city.press.DayPrint
import zone.disinfo.wx.city.press.PictureCase
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.city.press.StripLand
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.city.press.whole
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource
import zone.disinfo.wx.print.Strokes

/**
 * One land on one page: finished pictures first, then the press. It [open]s its pack with the first question that needs it, on a worker, and closes it. As soon as the page has a size it says
 * [CityPage.sheet]; [CityPage.prints] and [CityPage.printed] are its business too, not the press's.
 *
 * The number of a finished picture stands for all it depends on, the hour, the chosen weather and the lie of the page, so that whoever watches it hears of a change.
 */
internal class SheetSource(
    private val land: String, private val lat: Double, private val open: () -> SheetPack, private val page: CityPage, private val forecast: () -> CityForecast,
    private val pictures: PictureCase = PictureCase.System,
    /** Those who read for the press, and one for what no picture waits for. */
    private val workers: (many: Int) -> ExecutorService = ::quiet,
    private val programs: ProgramShelf? = null,
    /** What the next day that is kept lays over the land whose file has this checksum, if the phone has it. Asked once, when that is open. */
    private val dress: (sha256: String) -> SheetDress? = { null },
    /** Of a forecast: whether an hour of its axis belongs to that day, by the date and the clock of the place at that hour, not by today's. */
    private val kept: (CityForecast) -> (Double) -> Boolean = { { false } },
) : SceneSource {
    private val begun = System.nanoTime()
    private val readers = workers(READERS)
    private val later = workers(1)

    /** Holds for [closed], the scene on the page, the pack, and who listens to the page: a land that goes must not come back by a slow thread. */
    private val door = Any()
    @Volatile private var closed = false
    private var pack: SheetPack? = null

    /** The checksum of the dress that the pack was given. */
    @Volatile private var given: String? = null

    /** Opened by whoever needs it first; the others wait for it. */
    @Synchronized
    private fun pack(): SheetPack {
        synchronized(door) {
            if (closed) throw PackRefused(Refusal.Closed, "$land was let go")
            pack?.let { return it }
        }
        val made = open()
        dress(made.sha256)?.let {
            given = it.sha256
            made.wear(it)
        }
        synchronized(door) {
            if (!closed) return made.also { pack = it }
        }
        made.close()
        throw PackRefused(Refusal.Closed, "$land was let go")
    }

    /* ---------------------------------------------------------------- the lie of the page */

    /** One forecast on one page. */
    private class Lie(val forecast: CityForecast, val measure: CityPage.Measure, val hours: SheetHours, val seat: SheetSeat, val scene: SheetScene, val days: List<CityDay>)

    @Volatile private var lie: Lie? = null
    private val opened by lazy(forecast)
    private val skyline: StripLand by lazy { SheetSkyline.of(land) }

    /** Null as long as the page has no size, or none for a sheet. It measures words and reads what the letters ask of the hour that is [wanted], so not for the main thread. */
    @Synchronized
    private fun lie(wanted: (SheetHours) -> SheetState): Lie? {
        val measure = page.measure ?: return null
        if (closed) return null
        val told = page.forecast ?: opened
        val before = lie
        if (before != null && measure === before.measure && told === before.forecast) return before
        val window = measure.window(SheetCamera.NUMBER) ?: return null
        val pack = pack()
        val hours = before?.takeIf { it.forecast === told }?.hours ?: SheetHours(told.hours, lat, kept(told))
        val seat = SheetCamera.place(window, pack)
        val days = days(told, hours, seat)
        val made = Lie(told, measure, hours, seat, SheetScene(pack, told, hours, seat, days) { skyline }, days)
        val state = wanted(hours)
        for (place in listOf(seat.place, seat.top)) try {
            pack.ready(state, place)
        } catch (e: PackRefused) {
            // The page guesses its inks until there is room.
            if (e.why != Refusal.Big) throw e
        }
        lie = made
        synchronized(door) { if (!closed) page.sheet = made.scene }
        aside { hang(made) }
        return made
    }

    private fun days(told: CityForecast, hours: SheetHours, seat: SheetSeat): List<CityDay> {
        val (eve, whole) = told.days.partition { it.day == DayAt.EVE }
        val at = eve.map { it.noon } + CityDays.hours(told.hours, whole.map { it.noon }) { emptySet() }
        return (eve + whole).mapIndexed { i, d -> CityDay(d.day, at[i], look(told, hours, seat, at[i])) }
    }

    private fun look(told: CityForecast, hours: SheetHours, seat: SheetSeat, hour: Int): DayLook {
        val s = hours.state(hour.toFloat())
        val sun = told.hours.light(hour.toDouble())
        val much = listOf(s.cloud, s.storm, s.rain, s.snow, s.white, s.fog, s.wet).fold(0.0) { a, b -> a * 7 + (b * 100).roundToInt() }
        return DayLook(told.hours.weather(hour.toDouble()), much, s.wind.toDouble(), s.clock.toDouble(), sun.sunrise, sun.sunset, listOf(s.month), seat.run { listOf(width, height, foot, scale, place.left.toDouble()) }.map { it.toFloat() }, given.takeIf { s.dress })
    }

    /* ---------------------------------------------------------------- the days */

    /** The press has printed, so there is time for something else. */
    private val prints = CountDownLatch(1)

    /** One after the other, while nobody waits. Nothing falls in them: that is laid over them. */
    private fun hang(lie: Lie) {
        prints.await(PATIENCE, TimeUnit.MILLISECONDS)
        // The letters ask what lies behind them, at every hour the finger may come to.
        try {
            pack().warm(lie.scene::learnt)
        } catch (e: PackRefused) {
            if (e.why == Refusal.Closed) throw e
            Log.w(TAG, "The inks of $land are guessed", e)
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "No memory for the inks of $land", e)
        }
        for (day in lie.days) {
            if (closed || this.lie !== lie) return
            if (page.prints[day.day]?.look == day.look) continue
            val seat = lie.seat
            // Of the last hour the floor is seen under the strip of hours, and of every day where the strip is elsewhere.
            val share = if (day.day == DayAt.EVE || seat.foot >= seat.height) 1f else (seat.foot / seat.height).toFloat()
            val whole = seat.place
            val place = SheetPlace(whole.left, whole.top, whole.width, whole.height * share, emptyList(), whole.foot)
            val (w, h) = size(seat, share, if (day.day == DayAt.EVE) WHOLE else DAY)
            val state = lie.hours.state(day.hour.toFloat())
            val (dots, isDressed) = finished(state, place, w, h)
            val picture = pictures.bitmap(dots)
            // It is kept as what it is: without the dress if that could not be worn yet, so that the next round makes it again.
            val look = if (isDressed) day.look else day.look.copy(dress = null)
            synchronized(door) { if (!closed) page.prints[day.day] = DayPrint(picture, share, look, printed = true) }
        }
        // Still no press: then a finished picture is what this phone shows, and it is made finer.
        if (page.printed.isNaN() && prints.count > 0) isFine = true
    }

    /** At two dots a dp or fewer. */
    private fun size(seat: SheetSeat, share: Float, most: Int): Pair<Int, Int> {
        val by = min(2.0, sqrt(most / (seat.width * seat.height * share)))
        return max(1, (seat.width * by).roundToInt()) to max(1, (seat.height * share * by).roundToInt())
    }

    /* ---------------------------------------------------------------- finished pictures */

    /** A chosen [weather] has a [clock] of its own; the hours have theirs. */
    private data class Look(val measure: CityPage.Measure?, val forecast: CityForecast?, /** Quarters of an hour. */ val hour: Int, val weather: Weather?, val clock: Int, val amount: Double, val isFine: Boolean)

    private val looks = ArrayDeque<Look>()
    /** How many looks came before the first of [looks]. */
    private var gone = 0
    /** There is no press that would come. */
    private var isFine by mutableStateOf(false)

    override val fills get() = true

    override fun still(hour: Float): Int = page.wish.let { Look(page.measure, page.forecast, if (it == null) whole(hour * 4.0).toInt() else 0, it?.weather, if (it == null) 0 else whole(it.clock * 4).toInt(), it?.amount ?: 0.0, isFine) }.let { look ->
        synchronized(looks) {
            // Only the newest is ever asked for; the older ones keep their numbers.
            val i = looks.lastIndexOf(look).takeIf { it >= 0 } ?: looks.size.also { looks += look }
            (gone + i).also { while (looks.size > LOOKS) { looks.removeFirst(); gone++ } }
        }
    }

    override fun still(number: Int): Bitmap? {
        val look = synchronized(looks) { looks.getOrNull(number - gone) } ?: return null
        fun state(hours: SheetHours) = hours.state(look.hour / 4f, look.weather?.let { Wish(it, look.clock / 4.0, look.amount) })
        val lie = lie(::state) ?: return null
        val state = state(lie.hours)
        val (w, h) = size(lie.seat, 1f, if (look.isFine) WHOLE else FIRST)
        return pictures.bitmap(finished(state, hung(lie.seat, w, h), w, h).first).also { told() }
    }

    /**
     * What of the land a picture of [w] x [h] dots must show so that it lies where the print lies. The page hangs it as large as the glass, in the middle and from its lower edge; whole dots are never quite of
     * the glass's shape, so it reaches a little over one side of it. Without this the land would go up and down again by a dp or more when a picture comes over the print for a moment.
     */
    private fun hung(seat: SheetSeat, w: Int, h: Int): SheetPlace {
        val by = max(seat.width / w, seat.height / h)
        return seat.place.run { SheetPlace(seat.units((seat.width - w * by) / 2, left), seat.units(seat.height - h * by, top), seat.units(w * by, 0f), seat.units(h * by, 0f), words, foot) }
    }

    private fun SheetSeat.units(dp: Double, from: Float) = (from + dp / scale).toFloat()

    /** Whether the dress is worn in this [state]. It is read only when one picture stands already, and one that cannot be worn is none. */
    private fun wears(state: SheetState): Boolean = state.dress && (isTold || prints.count == 0L) && try {
        pack().dressed()
    } catch (e: PackRefused) {
        if (e.why == Refusal.Closed) throw e
        Log.w(TAG, "The dress of $land is not worn", e)
        false
    }

    /** Without the chip; and whether the dress is worn in it. That is asked only once, for the answer may be another a moment later. */
    private fun finished(state: SheetState, place: SheetPlace, width: Int, height: Int): Pair<Pixels, Boolean> {
        if (!wears(state)) return pack().still(state.copy(dress = false), place, width, height) to false
        return try {
            pack().still(state, place, width, height) to true
        } catch (e: PackRefused) {
            if (e.why == Refusal.Closed) throw e
            // Only if the land can be printed without it was it the dress. If not, this throws what is wrong with the land.
            pack().still(state.copy(dress = false), place, width, height).also {
                Log.w(TAG, "The dress of $land is taken off", e)
                pack().undress(e)
            } to false
        }
    }

    @Volatile private var isTold = false

    private fun told() {
        if (isTold) return
        isTold = true
        Log.i(TAG, "a finished picture of $land after ${(System.nanoTime() - begun) / 1_000_000} ms")
    }

    override fun strokes(hour: Float): Strokes? = lie?.scene?.takeIf { it === page.sheet }?.strokes(hour, page.wish)

    /* ---------------------------------------------------------------- the press */

    override fun press(worker: Executor, wake: () -> Unit): ScenePress {
        val mine = Executor { what ->
            try {
                readers.execute(what)
            } catch (e: RejectedExecutionException) {
                throw ChipRefused("$land was let go")
            }
        }
        return Press(pack().press(Mind(), mine, programs, wake), wake)
    }

    /** The press asks only while it prints, and before that [Press] has seen to it that there is a lie. */
    private inner class Mind : SheetMind {
        override fun state(hour: Float): SheetState = checkNotNull(lie).hours.state(hour, page.wish)
        override fun place(width: Int, height: Int): SheetPlace? = lie?.seat?.place
    }

    private inner class Press(private val press: ScenePress, private val wake: () -> Unit) : ScenePress {
        private var seen: List<Any?> = emptyList()

        override fun open() {
            synchronized(door) {
                if (closed) throw ChipRefused("$land was let go")
                if (wake !in wakes) {
                    wakes += wake
                    page.listen(wake)
                }
            }
            page.printed = Float.NaN
            press.open()
        }

        override fun work(): Boolean {
            // A picture in which nothing moves is not printed again by itself.
            val now = listOf(page.measure, page.forecast, page.wish)
            val another = now != seen
            seen = now
            return press.work() or another
        }

        override fun print(hour: Float, step: Int, width: Int, height: Int) = printBetween(hour, step.toDouble(), width, height)

        override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean {
            lie { it.state(hour, page.wish) } ?: return false
            if (!press.printBetween(hour, step, width, height)) return false
            if (page.printed != hour) page.printed = hour
            prints.countDown()
            return true
        }

        override val moves: Moves? get() = press.moves

        override val hurries: Boolean get() = press.hurries

        override val sort: Int get() = press.sort

        override fun unseen() {
            page.printed = Float.NaN
        }

        override fun spare() = press.spare()
    }

    private val wakes = ArrayList<() -> Unit>()

    /** Something for later that no picture waits for. It may fail: then it is as if it had not been begun. */
    private fun aside(what: () -> Unit) {
        try {
            later.execute {
                try {
                    if (!closed) what()
                } catch (e: InterruptedException) {
                    // It was let go meanwhile.
                } catch (e: Exception) {
                    if (!closed) Log.w(TAG, "Left undone for $land", e)
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "No memory to do more for $land", e)
                }
            }
        } catch (e: RejectedExecutionException) {
            // It was let go meanwhile.
        }
    }

    override fun close() {
        synchronized(door) {
            if (closed) return
            closed = true
            wakes.forEach(page::leave)
            page.printed = Float.NaN
            if (page.sheet != null && page.sheet === lie?.scene) page.sheet = null
            pack?.close()
        }
        readers.shutdown()
        later.shutdownNow()
    }

    companion object {
        const val TAG = "SheetSource"
        private const val LOOKS = 8
        /** The press reads two pictures at once. */
        private const val READERS = 2
        /** Dots of the first picture, which is wanted at once; of a day on the wall; and of one that is seen as large as the page. */
        private const val FIRST = 260_000
        private const val DAY = 400_000
        private const val WHOLE = 1_000_000
        /** Milliseconds for which the days wait for the press. */
        private const val PATIENCE = 2500L

        private fun quiet(many: Int): ExecutorService = Executors.newFixedThreadPool(many) { what -> Thread(what, "sheets").apply { priority = Thread.NORM_PRIORITY - 1; isDaemon = true } }
    }
}
