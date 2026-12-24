package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.SceneEngine
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource
import zone.disinfo.wx.print.Strokes

/** The press of the kit behind the door [SceneEngine]. What is unpacked, and the last prints, lie under [root], which the system may empty. */
internal class CityEngine(
    private val page: CityPage,
    private val root: File?,
    private val stock: PressStock,
    private val forecast: (CityNumbers) -> CityForecast,
    private val pictures: PictureCase = PictureCase.System,
    private val workers: () -> ExecutorService = PlaneShelf::workers,
) : SceneEngine {
    override fun scene(pack: CityPack): SceneSource? {
        // The five older cities are drawn for another press. That stands in the first lines of a pack, so nothing else of it is read.
        if (pack.kind != CityNumbers.KIND) return null
        return CitySource(pack, CityNumbers.of(pack), page, root, stock, forecast, pictures, workers)
    }
}

/**
 * One city from its pack: first its last print or a small finished picture, then the press. It owns the pack.
 *
 * The number of a finished picture stands for all it depends on, the hour, the chosen weather and the lie of the page, so that whoever watches
 * it hears of a change. Reading and the press's own workers go on side by side.
 */
internal class CitySource(
    private val pack: CityPack,
    private val numbers: CityNumbers,
    private val page: CityPage,
    root: File?,
    private val stock: PressStock,
    forecast: (CityNumbers) -> CityForecast,
    private val pictures: PictureCase,
    workers: () -> ExecutorService,
) : SceneSource {
    private val begun = System.nanoTime()
    private val forecast = forecast(numbers)
    private val hours = this.forecast.hours
    private val scene = CameraScene.of(numbers, hours, this.forecast.company)
    private val shelf = PlaneShelf(pack, numbers, root?.let { File(it, "planes") })
    private val strip = StripPainter(numbers, hours) { StripLand.of(pack, shelf::strip) }
    private val last = root?.let { LastPrint(File(it, "last")) }
    private val pool = workers()

    /** Holds for [closed], the view on the page, and who listens to it: a city that goes must not come back by a slow thread. */
    private val door = Any()
    @Volatile private var closed = false

    /* ---------------------------------------------------------------- the lie of the page */

    private var measured: CityPage.Measure? = null
    private var placed: Placed? = null

    /** Null as long as the page has no size. It measures words, so not for the main thread. */
    @Synchronized
    private fun placed(): Placed? {
        val measure = page.measure ?: return null
        if (closed) return null
        if (measure !== measured) {
            val made = PageLayout.place(measure.window(numbers, forecast), scene)
            val view = CityView(numbers, forecast, made, CityMind(numbers, hours, forecast.company), strip)
            placed = made
            measured = measure
            synchronized(door) { if (!closed) page.view = view }
        }
        return placed
    }

    /** The same place, for a glass of other dots. */
    private fun lay(placed: Placed, width: Int, height: Int): PressPage = placed.page.run {
        if (lay.width == width && lay.height == height) this
        else PressPage(PressLay(width, height, lay.x0, lay.y0, lay.dots * width / lay.width, lay.slide), wordsBox, numberBox, foot, band)
    }

    /* ---------------------------------------------------------------- finished pictures */

    /** A chosen [weather] has a [clock] of its own; the hours have theirs. */
    private data class Look(val measure: CityPage.Measure?, /** Quarters of an hour. */ val hour: Int, val weather: Weather?, val clock: Int, val amount: Double)

    private val looks = ArrayDeque<Look>()
    /** How many looks came before the first of [looks]. */
    private var gone = 0

    override val fills get() = true

    override fun still(hour: Float): Int = page.wish.let { Look(page.measure, if (it == null) whole(hour * 4.0).toInt() else 0, it?.weather, if (it == null) 0 else whole(it.clock * 4).toInt(), it?.amount ?: 0.0) }.let { look ->
        synchronized(looks) {
            // Only the newest is ever asked for; the older ones keep their numbers.
            val i = looks.lastIndexOf(look).takeIf { it >= 0 } ?: looks.size.also { looks += look }
            (gone + i).also { while (looks.size > LOOKS) { looks.removeFirst(); gone++ } }
        }
    }

    override fun still(number: Int): Bitmap? {
        val look = synchronized(looks) { looks.getOrNull(number - gone) } ?: return null
        val placed = placed() ?: return null
        val lately = if (look.hour == 0 && look.weather == null) last?.take(of(placed)) else null
        lately?.let(pictures::bitmap)?.let { return it.also { told("the last print") } }
        val light = if (look.weather == null) lights.at(hours, look.hour / 4.0) else lights.at(hours, 0.0, Wish(look.weather, look.clock / 4.0, look.amount))
        val picture = finished?.at(light) ?: return null
        val lie = placed.look
        val window = placed.page.lay.let { it.width / (it.dots / lie.scale) to it.height / (it.dots / lie.scale) }
        return pictures.bitmap(FirstPicture.fill(picture, window.first, window.second, FinishedLooks.place(numbers.city, lie))).also { told("a finished picture") }
    }

    private val lights = CityLight(numbers)
    private val finished: FinishedLooks? by lazy { FinishedLooks.of(pack, numbers, pictures) }

    private var isTold = false

    private fun told(what: String) {
        if (isTold) return
        isTold = true
        Log.i(PressHand.TAG, "$what of ${numbers.city.name} after ${(System.nanoTime() - begun) / 1_000_000} ms")
    }

    private fun of(placed: Placed) = LastPrint.Of(pack.city, pack.sha256, placed.page.lay, hours.air(0.0).weather)

    override fun strokes(hour: Float): Strokes? {
        val air = numbers.city.air ?: return null
        val view = page.view?.takeIf { it.numbers === numbers } ?: return null
        val light = view.light(hour, page.wish)
        if (!light.air.falls) return null
        val look = view.placed.look
        return Strokes(
            minOf(1.0, maxOf(light.air.rain, light.air.drizzle * .55)), minOf(.55, light.air.wind * .013), air, look.x0, look.y0, look.scale,
            if (light.day > .5) Strokes.BY_DAY else Strokes.BY_NIGHT,
        )
    }

    /* ---------------------------------------------------------------- the press */

    /** Two or three threads of its own: with the one it is offered, the flats would come one after another. */
    override fun press(worker: Executor, wake: () -> Unit): ScenePress {
        val mine = Executor { what ->
            try {
                pool.execute(what)
            } catch (e: RejectedExecutionException) {
                throw ChipRefused("${numbers.city.name} was let go")
            }
        }
        val hand = PressHand(CityMind(numbers, hours, forecast.company, weights = shelf.weights), shelf, stock, { w, h -> lay(placed() ?: throw ChipRefused("${numbers.city.name} was let go"), w, h) }, mine, wake = wake)
        return Press(hand, wake)
    }

    /** Something for later that no picture waits for. It may fail: then it is as if it had not been begun. */
    private fun aside(what: () -> Unit) {
        try {
            pool.execute {
                try {
                    if (!closed) what()
                } catch (e: Exception) {
                    Log.w(PressHand.TAG, "Left undone for ${numbers.city.name}", e)
                } catch (e: OutOfMemoryError) {
                    Log.w(PressHand.TAG, "No memory to do more for ${numbers.city.name}", e)
                }
            }
        } catch (e: RejectedExecutionException) {
            // It was let go meanwhile.
        }
    }

    private inner class Press(private val hand: PressHand, private val wake: () -> Unit) : ScenePress {
        private var seen: CityPage.Measure? = null
        private var wish: Wish? = null
        /** Everything has been unpacked, so there is time to keep the picture of the present hour, once. */
        @Volatile private var mayKeep = false
        @Volatile private var isFilled = false
        /** The picture to be kept, on its way back from the chip. */
        private var reading: PressChip.Reading? = null
        private var hour = Float.NaN
        private var turned = System.nanoTime() - REST

        override fun open() {
            // The chip may have lost everything, and the same press is opened again.
            synchronized(door) {
                if (closed) throw ChipRefused("${numbers.city.name} was let go")
                if (wake !in wakes) {
                    wakes += wake
                    page.listen(wake)
                }
            }
            hand.open()
        }

        override fun work(): Boolean {
            val another = page.measure !== seen || page.wish !== wish
            seen = page.measure
            wish = page.wish
            // A picture in which nothing moves is not printed again by itself.
            val filled = isFilled
            if (filled) isFilled = false
            read()
            return hand.work() or another or filled
        }

        override fun print(hour: Float, step: Int, width: Int, height: Int) = printBetween(hour, step.toDouble(), width, height)

        override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean {
            val placed = placed() ?: return false
            val first = !hand.hasPrinted
            if (!hand.print(PressMoment(hour.toDouble(), maxOf(step, 0.0), step >= 0, wish), lay(placed, width, height))) return false
            if (hour != this.hour) {
                if (!this.hour.isNaN()) turned = System.nanoTime()
                this.hour = hour
            }
            if (first) aside {
                // For a quicker next time, when nobody waits any more.
                shelf.fill { !closed }
                mayKeep = true
                isFilled = true
                wake()
            }
            // Of the present hour, with everybody in it, and not while a finger is on the page: it takes the chip some time.
            if (mayKeep && last != null && hour == 0f && wish == null && hand.isWhole && System.nanoTime() - turned >= REST) {
                mayKeep = false
                of = of(placed)
                reading = hand.chip.read(width, height)
                wake()
            }
            return true
        }

        private var of: LastPrint.Of? = null

        /** The picture that was asked for, once it is there. */
        private fun read() {
            val asked = reading ?: return
            if (!hand.chip.isThere(asked)) return wake()
            reading = null
            val of = of ?: return
            val bytes = hand.chip.taken(asked) ?: return
            aside { last?.keep(of, pictures.file(FirstPicture.upright(bytes, asked.width, asked.height))) }
        }

        override val moves: Moves get() = hand.moves

        override val hurries: Boolean get() = hand.hurries

        override val sort: Int get() = hand.sort

        override fun spare() = hand.spare()
    }

    private val wakes = ArrayList<() -> Unit>()

    override fun close() {
        synchronized(door) {
            if (closed) return
            closed = true
            wakes.forEach(page::leave)
            if (page.view?.numbers === numbers) page.view = null
        }
        pool.shutdown()
        shelf.close()
    }

    private companion object {
        const val LOOKS = 8
        /** Nanoseconds since the hour was last turned. */
        const val REST = 1_000_000_000L
    }
}
