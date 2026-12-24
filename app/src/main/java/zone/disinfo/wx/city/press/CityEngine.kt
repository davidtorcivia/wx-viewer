package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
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
 * One city from its pack: first its last print or its noon in the colours of the hour, then the press. It owns the pack.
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
    private val last = root?.let { LastPrint(File(it, "last")) }
    private val pool = workers()

    @Volatile private var closed = false

    /* ---------------------------------------------------------------- the lie of the page */

    private var measured: CityPage.Measure? = null
    private var placed: Placed? = null

    /** Null as long as the page has no size. It measures words, so not for the main thread. */
    @Synchronized
    private fun placed(): Placed? {
        val measure = page.measure ?: return null
        if (measure !== measured) {
            val made = PageLayout.place(measure.window(numbers, forecast), scene)
            placed = made
            measured = measure
            if (!closed) page.view = CityView(numbers, forecast, made, CityMind(numbers, hours, forecast.company))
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
    private data class Look(val measure: CityPage.Measure?, val hour: Int, val weather: Weather?, val clock: Int)

    private val looks = ArrayList<Look>()

    override val fills get() = true

    override fun still(hour: Float): Int = page.wish.let { Look(page.measure, if (it == null) whole(hour.toDouble()).toInt() else 0, it?.weather, if (it == null) 0 else whole(it.clock).toInt()) }.let { look ->
        synchronized(looks) {
            // Only the newest is ever asked for; the older ones keep their numbers.
            looks.lastIndexOf(look).takeIf { it >= 0 } ?: looks.size.also { looks += look }
        }
    }

    override fun still(number: Int): Bitmap? {
        val look = synchronized(looks) { looks[number] }
        val placed = placed() ?: return null
        val hour = look.hour.toDouble()
        val weather = look.weather ?: hours.air(hour).weather
        val lately = if (look.hour == 0 && look.weather == null) last?.take(of(placed)) else null
        lately?.let(pictures::bitmap)?.let { return it.also { told("the last print") } }
        val noon = noon ?: return null
        val coloured = moods?.let { (list, blots) -> Moods.colour(noon.dots, noon.width, noon.height, list, blots, weather, if (look.weather == null) hours.clock(hour) else look.clock.toDouble()) } ?: noon.dots
        val look2 = placed.look
        val window = placed.page.lay.let { it.width / (it.dots / look2.scale) to it.height / (it.dots / look2.scale) }
        return pictures.bitmap(FirstPicture.fill(Pixels(noon.width, noon.height, coloured), window.first, window.second, Moods.place(numbers.city, look2))).also { told("noon in the colours of the hour") }
    }

    /** Only so often as it must be: it is a small picture. */
    private val noon: Pixels? by lazy { pack.first()?.let(pictures::read) }
    private val moods: Pair<List<CityPack.Mood>, IntArray>? by lazy { pack.moods()?.let { (list, file) -> pictures.read(file)?.let { list to it.dots } } }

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
        return Press(PressHand(CityMind(numbers, hours, forecast.company, weights = shelf.weights), shelf, stock, { w, h -> lay(checkNotNull(placed()), w, h) }, mine, wake = wake), mine, wake)
    }

    private inner class Press(private val hand: PressHand, private val worker: Executor, private val wake: () -> Unit) : ScenePress {
        private var seen: CityPage.Measure? = null
        private var wish: Wish? = null
        /** Everything has been unpacked, so there is time to keep the picture of the present hour, once. */
        @Volatile private var mayKeep = false
        @Volatile private var isFilled = false

        override fun open() {
            page.listen(wake)
            wakes += wake
            hand.open()
        }

        override fun work(): Boolean {
            val another = page.measure !== seen || page.wish !== wish
            seen = page.measure
            wish = page.wish
            // A picture in which nothing moves is not printed again by itself.
            val filled = isFilled
            if (filled) isFilled = false
            return hand.work() or another or filled
        }

        override fun print(hour: Float, step: Int, width: Int, height: Int) = printBetween(hour, step.toDouble(), width, height)

        override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean {
            val placed = placed() ?: return false
            val first = !hand.hasPrinted
            if (!hand.print(PressMoment(hour.toDouble(), maxOf(step, 0.0), step >= 0, wish), lay(placed, width, height))) return false
            if (first) worker.execute {
                // For a quicker next time, when nobody waits any more.
                shelf.fill { !closed }
                mayKeep = true
                isFilled = true
                wake()
            }
            if (mayKeep && hour == 0f && wish == null) keep(placed, width, height)
            return true
        }

        /** The picture that is on the press now. */
        private fun keep(placed: Placed, width: Int, height: Int) {
            mayKeep = false
            if (last == null) return
            val bytes = hand.chip.read(width, height)
            val of = of(placed)
            worker.execute { last.keep(of, pictures.file(FirstPicture.upright(bytes, width, height))) }
        }

        override val moves: Moves get() = hand.moves

        override fun spare() = hand.spare()
    }

    private val wakes = CopyOnWriteArrayList<() -> Unit>()

    override fun close() {
        if (closed) return
        closed = true
        wakes.forEach(page::leave)
        if (page.view?.numbers === numbers) page.view = null
        pool.shutdown()
        shelf.close()
    }
}
