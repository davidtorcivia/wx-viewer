package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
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
    private val wardrobe: Wardrobe = Wardrobe.EMPTY,
) : SceneEngine {
    /** Of the page, not of one opening of the city: one that is opened again to wear something lies where it lay. */
    private val aim = CityAim(root?.let { File(it, "aim") })

    override fun scene(pack: CityPack): SceneSource? {
        // The five older cities are drawn for another press. That stands in the first lines of a pack, so nothing else of it is read.
        if (pack.kind != CityNumbers.KIND) return null
        val numbers = CityNumbers.of(pack)
        return CitySource(pack, numbers, page, root, stock, forecast, pictures, workers, dress(pack, numbers), aim)
    }

    /** What the city has on in these days. A dress that is no good is left off, and the city is as on any other day. */
    private fun dress(pack: CityPack, numbers: CityNumbers): Dressing? {
        val handed = try {
            ofDress { wardrobe.dress(pack) }
        } catch (e: PackRefused) {
            Log.w(PressHand.TAG, "No dress could be looked for", e)
            null
        } ?: return null
        fun refused(why: PackRefused) {
            Log.w(PressHand.TAG, "The dress is not worn", why)
            handed.refused(why)
        }
        var file: CityPack? = null
        return try {
            ofDress { handed.read().let { file = it; Dressing(CityDress.of(it, pack, numbers), numbers, ::refused) } }
        } catch (e: PackRefused) {
            file?.close()
            refused(e)
            null
        }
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
    own: CityNumbers,
    private val page: CityPage,
    root: File?,
    private val stock: PressStock,
    private val forecast: (CityNumbers) -> CityForecast,
    private val pictures: PictureCase,
    workers: () -> ExecutorService,
    private val dress: Dressing? = null,
    private val aim: CityAim = CityAim(),
) : SceneSource {
    private val numbers = dress?.worn ?: own
    private val begun = System.nanoTime()
    private val shelf = PlaneShelf(pack, own, root?.let { File(it, "planes") })
    private val dressed = dress?.let { DressedShelf(shelf, own, it) }
    private val land: StripLand? by lazy { StripLand.of(pack, shelf::strip) }
    private val last = root?.let { LastPrint(File(it, "last")) }
    private val pool = workers()

    /** Holds for [closed], the view on the page, and who listens to it: a city that goes must not come back by a slow thread. */
    private val door = Any()
    @Volatile private var closed = false

    /* ---------------------------------------------------------------- the lie of the page */

    /** One forecast on one page. */
    private class Lie(val forecast: CityForecast, val measure: CityPage.Measure, val strip: StripPainter, val placed: Placed, val days: List<CityDay>) {
        val hours get() = forecast.hours
    }

    @Volatile private var lie: Lie? = null
    private val opened by lazy { forecast(numbers) }

    /** Null as long as the page has no size. It measures words, so not for the main thread. */
    @Synchronized
    private fun lie(): Lie? {
        val measure = page.measure ?: return null
        if (closed) return null
        val told = page.forecast ?: opened
        val before = lie
        if (before != null && measure === before.measure && told === before.forecast) return before
        val same = before?.takeIf { it.forecast === told }
        val strip = same?.strip ?: StripPainter(numbers, told.hours) { land }
        val placed = aim.place(pack.city, pack.sha256, measure.window(numbers, told)) { CameraScene.of(numbers, told.hours, told.company) }
        val days = days(told, placed.page.lay)
        val made = Lie(told, measure, strip, placed, days)
        lie = made
        val view = CityView(numbers, told, placed, CityMind(numbers, told.hours, told.company), strip, days)
        synchronized(door) { if (!closed) page.view = view }
        aside { finishedDays(made) }
        return made
    }

    private fun placed(): Placed? = lie()?.placed

    private fun days(told: CityForecast, lay: PressLay): List<CityDay> {
        val (eve, whole) = told.days.partition { it.day == DayAt.EVE }
        val hours = eve.map { it.noon } + CityDays.hours(numbers, told.hours, told.company, whole.map { it.noon })
        return (eve + whole).mapIndexed { i, d -> CityDay(d.day, hours[i], CityDays.look(numbers, told.hours, told.company, hours[i], lay)) }
    }

    /** Before the press has time, small finished pictures hang there. */
    private fun finishedDays(lie: Lie) {
        for (day in lie.days) {
            if (this.lie !== lie) return
            // One of the press that is no longer quite right is still better, with its people, until the press comes.
            if (page.prints[day.day] != null) continue
            val picture = filled(small?.at(lights.at(lie.hours, day.hour.toDouble())) ?: return, lie.placed)
            hang(day, picture, lie, printed = false)
        }
    }

    /** How much of the height of the window a print of [day] shows: down to the strip of hours; all of it where the strip is elsewhere, and of the last hour, whose floor is seen under the strip. */
    private fun share(day: CityDay, lie: Lie): Float = lie.placed.page.run { if (day.day == DayAt.EVE || foot == null) 1f else ((foot[0] - lay.y0) * lay.dots / lay.height).coerceIn(.2f, 1f) }

    private fun hang(day: CityDay, whole: Pixels, lie: Lie, printed: Boolean) = hang(day, pictures.bitmap(CityDays.upper(whole, share(day, lie))), share(day, lie), printed)

    private fun hang(day: CityDay, picture: Bitmap, share: Float, printed: Boolean) {
        val print = DayPrint(picture, share, day.look, printed)
        synchronized(door) { if (!closed) page.prints[day.day] = print }
    }

    private fun filled(picture: Pixels, placed: Placed, isSoft: Boolean = false, slide: Double = 1.0): Pixels {
        val look = placed.look
        val window = placed.page.lay.let { it.width / (it.dots / look.scale) to it.height / (it.dots / look.scale) }
        return FirstPicture.fill(picture, window.first, window.second, FinishedLooks.place(numbers, look, slide), isSoft)
    }

    /** The same place, for a glass of other dots. */
    private fun lay(placed: Placed, width: Int, height: Int): PressPage = placed.page.run {
        if (lay.width == width && lay.height == height) this
        else PressPage(PressLay(width, height, lay.x0, lay.y0, lay.dots * width / lay.width, lay.slide), wordsBox, numberBox, foot, band, wide)
    }

    /* ---------------------------------------------------------------- finished pictures */

    /** A chosen [weather] has a [clock] of its own; the hours have theirs. */
    private data class Look(val measure: CityPage.Measure?, val forecast: CityForecast?, /** Quarters of an hour. */ val hour: Int, val weather: Weather?, val clock: Int, val amount: Double, val isAlone: Boolean)

    private val looks = ArrayDeque<Look>()
    /** How many looks came before the first of [looks]. */
    private var gone = 0

    override val fills get() = true

    override fun still(hour: Float): Int = page.wish.let { Look(page.measure, page.forecast, if (it == null) whole(hour * 4.0).toInt() else 0, it?.weather, if (it == null) 0 else whole(it.clock * 4).toInt(), it?.amount ?: 0.0, isAlone) }.let { look ->
        synchronized(looks) {
            // Only the newest is ever asked for; the older ones keep their numbers.
            val i = looks.lastIndexOf(look).takeIf { it >= 0 } ?: looks.size.also { looks += look }
            (gone + i).also { while (looks.size > LOOKS) { looks.removeFirst(); gone++ } }
        }
    }

    override fun still(number: Int): Bitmap? {
        val look = synchronized(looks) { looks.getOrNull(number - gone) } ?: return null
        val lie = lie() ?: return null
        val lately = if (look.hour == 0 && look.weather == null) last?.take(of(lie)) else null
        lately?.let(pictures::bitmap)?.let { return it.also { told("the last print") } }
        val light = if (look.weather == null) lights.at(lie.hours, look.hour / 4.0) else lights.at(lie.hours, 0.0, Wish(look.weather, look.clock / 4.0, look.amount))
        val slide = lie.placed.look.slide
        if (page.printed.isNaN()) sharp(slide)?.let { it.at(light)?.let { picture -> return pictures.bitmap(filled(picture, lie.placed, slide = it.slide)).also { told("a sharp finished picture") } } }
        val picture = small?.at(light) ?: return null
        // Of a land that goes with a tall page the finished pictures have all but the things that stand still. Before the press prints them somewhere else only their colours are laid.
        val isSoft = !look.isAlone && isApart(numbers, slide, isPrinted = !page.printed.isNaN())
        return pictures.bitmap(filled(picture, lie.placed, isSoft)).also { told("a finished picture") }
    }

    private var isAlone by mutableStateOf(false)

    override fun alone(isAlone: Boolean) {
        this.isAlone = isAlone
    }

    private val lights = CityLight(numbers)
    /** The first picture of a page at this [slide]. */
    @Synchronized
    private fun sharp(slide: Double): FinishedLooks? {
        val isLow = slide < .5
        if (!isSharpRead || isLow != wasLow) sharp = FinishedLooks.sharp(pack, numbers, pictures, slide)
        isSharpRead = true
        wasLow = isLow
        return sharp
    }

    private var sharp: FinishedLooks? = null
    private var isSharpRead = false
    private var wasLow = false
    /** For walls, where they hang small, and for a fetched city. */
    private val small: FinishedLooks? by lazy { FinishedLooks.of(pack, numbers, pictures) }

    private var isTold = false

    private fun told(what: String) {
        if (isTold) return
        isTold = true
        Log.i(PressHand.TAG, "$what of ${numbers.city.name} after ${(System.nanoTime() - begun) / 1_000_000} ms")
    }

    private fun of(lie: Lie) = LastPrint.Of(pack.city, if (dress != null && lie.hours.isDressed(0.0)) dress.dress.pack.sha256 else pack.sha256, lie.placed.page.lay, lie.hours.air(0.0).weather)

    override fun strokes(hour: Float): Strokes? = page.view?.takeIf { it.numbers === numbers }?.strokes(hour, page.wish)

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
        val told = page.forecast ?: opened
        val hand = PressHand(mind(told), dressed ?: shelf, stock, { w, h -> lay(placed() ?: throw ChipRefused("${numbers.city.name} was let go"), w, h) }, mine, wake = wake)
        return Press(hand, told, wake)
    }

    private fun mind(told: CityForecast) = CityMind(numbers, told.hours, told.company, weights = dressed?.weights ?: shelf.weights)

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

    private inner class Press(private val hand: PressHand, /** What the hand thinks of. */ private var told: CityForecast, private val wake: () -> Unit) : ScenePress {
        private var seen: CityPage.Measure? = null
        private var wish: Wish? = null
        /** Everything has been unpacked, so there is time to keep the picture of the present hour, once. */
        @Volatile private var mayKeep = false
        @Volatile private var isFilled = false
        /** The picture to be kept, on its way back from the chip. */
        private var reading: PressChip.Reading? = null
        private var hour = Float.NaN
        /** Days that are hung, or cannot be; and the one that is on its way back from the chip. */
        private var hung: Lie? = null
        private val done = HashSet<Long>()
        private var coming: Pair<CityDay, PressChip.Reading>? = null
        private var asideAt = 0L
        private var triedAt = 0L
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
            page.printed = Float.NaN
            hand.open()
        }

        override fun work(): Boolean {
            val another = page.measure !== seen || page.wish !== wish || page.forecast != null && page.forecast !== told
            seen = page.measure
            wish = page.wish
            // A picture in which nothing moves is not printed again by itself.
            val filled = isFilled
            if (filled) isFilled = false
            read()
            days()
            return hand.work() or another or filled
        }

        override fun print(hour: Float, step: Int, width: Int, height: Int) = printBetween(hour, step.toDouble(), width, height)

        override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean {
            val lie = ready() ?: return false
            val placed = lie.placed
            if (lie.forecast !== told) {
                told = lie.forecast
                hand.think(mind(told))
            }
            val first = !hand.hasPrinted
            glass = width to height
            if (!hand.print(PressMoment(hour.toDouble(), maxOf(step, 0.0), step >= 0, wish), lay(placed, width, height))) return false
            if (page.printed != hour) page.printed = hour
            if (hour != this.hour) {
                if (!this.hour.isNaN()) turned = System.nanoTime()
                this.hour = hour
            }
            if (first) wake()
            if (first) aside {
                // For a quicker next time, after first-interaction animations settle and at low CPU priority.
                sharp?.rest()
                val prevPriority = Thread.currentThread().priority
                try {
                    Thread.currentThread().priority = Thread.MIN_PRIORITY
                    Thread.sleep(150)
                    shelf.fill { !closed }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } finally {
                    Thread.currentThread().priority = prevPriority
                }
                mayKeep = true
                isFilled = true
                wake()
            }
            // Of the present hour, with everybody in it, and not while a finger is on the page: it takes the chip some time.
            if (mayKeep && last != null && hour == 0f && wish == null && hand.isWhole && System.nanoTime() - turned >= REST) {
                mayKeep = false
                of = of(lie)
                reading = hand.chip.read(width, height)
                wake()
            }
            return true
        }

        /** In a quiet moment: one of the days that hang on the walls of the page, printed aside and asked back. */
        private fun days() {
            coming?.let { (day, asked) ->
                if (!hand.chip.isThere(asked)) return wake()
                coming = null
                val lie = hung ?: return
                val bytes = hand.chip.taken(asked) ?: return
                val share = share(day, lie)
                aside { hang(day, pictures.bitmap(CityDays.smaller(bytes, asked.width, asked.height, share, if (day.day == DayAt.EVE) CityDays.WHOLE else CityDays.DAY)), share, printed = true) }
                return wake()
            }
            val lie = lie ?: return
            if (lie !== hung) {
                hung = lie
                done.clear()
                triedAt = 0
            }
            if (done.size >= lie.days.size || wish != null || hand.isTight) return
            if (!hand.hasTime || lie.forecast !== told) return wake()
            val now = System.nanoTime()
            // The hand comes first, and between two of them the glass has its turn.
            if (now - turned < REST / 2 || now - asideAt < BETWEEN) return wake()
            val day = lie.days.firstOrNull { it.day !in done && page.prints[it.day]?.run { printed && look == it.look } != true } ?: return hand.asideDone().also { done += lie.days.map { it.day } }
            val whole = placedFor(lie)
            val asked = hand.aside(PressMoment(day.hour.toDouble(), 0.0, bare = true), if (day.day == DayAt.EVE) whole else PressPage(whole.lay, null, null, null, null, whole.wide))
            if (asked != null) {
                coming = day to asked
                asideAt = now
                triedAt = 0
                done += day.day
            } else {
                // Somebody is on his way. If he never comes, the day keeps the picture it has.
                if (triedAt == 0L) triedAt = now
                if (now - triedAt > PATIENCE) {
                    done += day.day
                    triedAt = 0
                }
            }
            wake()
        }

        private var asked: CityForecast? = null

        /** A new forecast on the same page is thought over by somebody else; until then the old one is printed. */
        private fun ready(): Lie? {
            val now = lie
            val told = page.forecast
            if (now == null || told == null || now.forecast === told || now.measure !== page.measure) return lie()
            if (asked !== told) {
                asked = told
                aside {
                    lie()
                    wake()
                }
            }
            return now
        }

        private var glass = 0 to 0

        /** The page as it lies on the glass, whose dots may be fewer than were asked for. */
        private fun placedFor(lie: Lie) = lay(lie.placed, glass.first, glass.second)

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

        /** Until something is on the glass the sharp finished pictures belong on it. */
        override fun unseen() {
            page.printed = Float.NaN
        }

        override fun spare() = hand.spare()
    }

    private val wakes = ArrayList<() -> Unit>()

    override fun close() {
        synchronized(door) {
            if (closed) return
            closed = true
            wakes.forEach(page::leave)
            page.printed = Float.NaN
            if (page.view?.numbers === numbers) page.view = null
        }
        pool.shutdown()
        (dressed ?: shelf).close()
    }

    companion object {
        /** Whether a finished picture would show things elsewhere than the print at this [slide]: near and far land have parted there. Over a print nothing may move, not by a few dp either. */
        fun isApart(numbers: CityNumbers, slide: Double, isPrinted: Boolean) = numbers.city.moves && (slide < .5 || isPrinted && slide < 1)

        private const val LOOKS = 8
        /** Nanoseconds since the hour was last turned. */
        private const val REST = 1_000_000_000L
        /** Nanoseconds from one print aside to the next at least, and as long as one waits for its people. */
        private const val BETWEEN = 90_000_000L
        private const val PATIENCE = 6_000_000_000L
    }
}
