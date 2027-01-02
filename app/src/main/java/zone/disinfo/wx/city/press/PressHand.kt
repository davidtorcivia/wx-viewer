package zone.disinfo.wx.city.press

import android.opengl.GLES30
import android.util.Log
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import kotlin.math.abs
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.ScenePress

/**
 * The hand of the city press: prints any city that is made of numbers, with the programs in [PressPrograms]. What is printed, the
 * [mind] says; the wood comes from [planes], what all cities share from [stock].
 *
 * The flats are laid one on another once for a page, with their grain, and then a picture is one draw over the whole glass. Laying goes in small
 * pieces, for which [work] is called: workers read, a few things at once, and call [wake] when something is there. While
 * the wood of a new page is laid nothing is printed, so the old sheets go before the new ones come. People come and go
 * with the hours ([PressBench]) and never hold up a picture but the first.
 *
 * A city without a sheet for some weather is printed without it. Everything else that cannot be read comes out of the next [work], as it was thrown.
 *
 * One object belongs to one thread and to the context that is current there. Losing the context takes everything with it.
 */
internal class PressHand(
    private var mind: PressMind,
    private val planes: PressPlanes,
    private val stock: PressStock,
    private val page: (width: Int, height: Int) -> PressPage,
    private val worker: Executor,
    private val nanos: () -> Long = System::nanoTime,
    private val wake: () -> Unit,
) : ScenePress {
    val chip = PressChip(stock.programs)
    private val city = mind.city

    /** Something that a worker reads. */
    private inner class Ask<T>(private val read: () -> T) {
        @Volatile private var got: Result<T>? = null
        val isThere: Boolean get() = got != null

        init {
            worker.execute {
                got = try {
                    Result.success(read())
                } catch (e: Exception) {
                    Result.failure(e)
                } catch (e: OutOfMemoryError) {
                    Result.failure(e)
                }
                wake()
            }
        }

        fun take(): T = checkNotNull(got).getOrElse { throw if (it is IOException) it else ChipRefused("The wood cannot be read: $it") }
    }

    /** The plane of a sheet on the chip and the place of its cut. */
    private class Cut(val texture: PressChip.Texture, val at: FloatArray)

    private class Block(val width: Float, val height: Float, val cuts: Map<PlaneName, Cut>)

    /** The seven sheets of a page. */
    private class Laid(val lay: PressLay) {
        val sheets = ArrayList<PressChip.Texture>(7)
        val at = floatArrayOf(lay.x0, lay.y0, lay.dots, 0f)
        val a get() = sheets[0]
        val b get() = sheets[1]
        val i get() = sheets[2]
        val j get() = sheets[3]
        val paper get() = sheets[4]
        val folk get() = sheets[5]
        val folkInks get() = sheets[6]
    }

    /** What a piece of the laying says: go on at once, or somebody is still reading. */
    private enum class Pace { More, Wait }

    private lateinit var loads: PressChip.Program
    private lateinit var numbers: PressChip.Program
    private lateinit var grain: PressChip.Program
    private lateinit var paper: PressChip.Program
    private lateinit var figure: PressChip.Program
    private lateinit var frame: PressChip.Program
    /**
     * The last pass for a picture with a front or a cloud of the city's own. Only a city that has any has this program: Boston pays nothing for it. It is long, and its sheet of clouds must
     * be read, so it is made ([moreMaking]) when a picture asks for it ([asksMore]), else behind the first picture. Null until it can print.
     */
    private var more: PressChip.Program? = null
    private var moreMaking: Iterator<Pace>? = null
    private var asksMore = false
    private lateinit var over: PressChip.Program
    private lateinit var nothing: PressChip.Texture
    private lateinit var palette: PressChip.Texture
    private var sky: Ask<Map<String, Grey>>? = null
    private lateinit var clouds: Map<String, PressChip.Texture>
    /** The city's own clouds, and which window is where, for the slide of the camera [panesAt]. */
    private var cutClouds: PressChip.Texture? = null
    private var panes: PressChip.Texture? = null
    private var panesAt = Float.NaN
    /** The one tile that every picture needs. */
    private lateinit var fleck: PressChip.Texture

    private var opening: Iterator<Pace>? = null
    private var wanted: PressLay? = null
    private var laying: Iterator<Pace>? = null
    private var laid: Laid? = null
    /** Flats that are being read, from the back on: the first [flatsAsked]. */
    private val flats = ArrayDeque<Ask<PressBlock>>()
    private var flatsAsked = 0
    /** Everything that lies on the chip only until the page is laid. */
    private val passing = ArrayList<PressChip.Texture>()

    private val folk = arrayOfNulls<Block>(city.figures.size)
    private val bench = PressBench(city.figures.size) { i -> release(folk[i]).also { folk[i] = null } }
    private val coming = ArrayDeque<Pair<Int, Ask<PressBlock?>>>()
    private var arriving: Iterator<Pace>? = null

    private val inks = PressChip.floats(FloatArray(PressFrame.PALETTE_WIDTH * PressFrame.PALETTE_HEIGHT * 4))
    private var turn = Int.MIN_VALUE
    /** Who stands in the laid sheets now. */
    private var standing: List<FigureAt>? = null
    /** And whether they stood in the light of a lamp. */
    private var standsInLight = false
    /** There has been a picture since this press was opened. */
    var hasPrinted = false
        private set
    override var moves = Moves.Steps
        private set
    override var sort = 0
        private set

    /** The last weather: it is printed on until the next one is ready, but no longer than [HOLD]. */
    private class Hold(val from: PressMoment, val since: Long) {
        private var wanted: PressNeeds? = null
        private lateinit var both: PressNeeds
        /** What [next] needs comes first, and nobody whom the last weather shows goes. */
        fun needs(old: PressNeeds, next: PressNeeds): PressNeeds {
            if (wanted !== next) {
                wanted = next
                both = PressNeeds(next.now, old.now.filter { it !in next.now } + next.next.filter { it !in old.now })
            }
            return both
        }
    }

    /** A finished picture that goes, over the one that is printed. */
    private class Fade(val picture: PressChip.Texture, val since: Long, val time: Long)

    private var hold: Hold? = null
    private var fade: Fade? = null
    /** Who belongs into the picture on the glass, and who into one that is printed aside. Both lie here together. */
    private var hosts = NOBODY
    private var guests = NOBODY
    private var company = NOBODY
    /** What was printed last, and who should have been in it and was not. */
    private var last: PressMoment? = null
    private var seat: PressPage? = null
    private var missed: Set<Int> = emptySet()

    override val hurries: Boolean get() = hold != null || fade != null
    /** Everybody is in the picture that was printed last, and nothing of another one. */
    val isWhole: Boolean get() = hasPrinted && !hurries && missed.isEmpty()
    /** Somebody lies on the chip now who belongs into the last picture and was not there. */
    private var isNew = false
    /** For the log: when this began, and what took how long. */
    private var begun = 0L

    /* ---------------------------------------------------------------- the making */

    override fun open() {
        begun = nanos()
        chip.open()
        opening = opening()
        // The reading and the chip's own compilers may begin while the window is still coming.
        flatsAhead()
        sky = Ask { stock.clouds() }
        if (city.hasMore) moreMaking = makingMore()
        for (i in 0..PROGRAMS) opening?.next()
    }

    private fun opening() = iterator<Pace> {
        loads = chip.program("LOADS", PressPrograms.FLAT, PressPrograms.LOADS)
        yield(Pace.More)
        numbers = chip.program("NUMBERS", PressPrograms.FLAT, PressPrograms.NUMBERS)
        yield(Pace.More)
        grain = chip.program("GRAIN", PressPrograms.WHOLE, PressPrograms.GRAIN)
        yield(Pace.More)
        paper = chip.program("PAPER", PressPrograms.WHOLE, PressPrograms.PAPER)
        yield(Pace.More)
        figure = if (city.hasCasts) chip.program("FIGURE", PressPrograms.FOLK_CASTS, PressPrograms.FIGURE_CASTS) else chip.program("FIGURE", PressPrograms.FOLK, PressPrograms.FIGURE)
        yield(Pace.More)
        frame = chip.program("FRAME", PressPrograms.WHOLE, PressPrograms.frame(more = false, panes = city.panes.isNotEmpty(), casts = city.hasCasts))
        yield(Pace.More)
        over = chip.program("OVER", PressPrograms.WHOLE, PressPrograms.OVER)
        nothing = chip.grey(1, 1, ByteArray(1), false)
        palette = chip.numbers(PressFrame.PALETTE_WIDTH, PressFrame.PALETTE_HEIGHT, FloatArray(inks.capacity()))
        yield(Pace.More)
        for (p in listOf(loads, numbers, grain, paper, figure, frame, over)) {
            chip.finish(p)
            yield(Pace.More)
        }
        told("programs")
    }

    private fun makingMore() = iterator<Pace> {
        val begun = nanos()
        val cuts = if (city.clouds.isEmpty()) null else Ask { cloudSheet(city, planes) }
        val program = chip.program("MORE", PressPrograms.WHOLE, PressPrograms.frame(more = true, panes = city.panes.isNotEmpty(), casts = city.hasCasts))
        yield(Pace.More)
        chip.finish(program)
        yield(Pace.More)
        if (cuts != null) cutClouds = chip.colours(city.cloudWidth, city.cloudHeight, got(cuts))
        more = program
        told("clouds and fronts", begun)
    }

    private suspend fun <T> SequenceScope<Pace>.got(ask: Ask<T>): T {
        while (!ask.isThere) yield(Pace.Wait)
        return ask.take()
    }

    /** One is read while one is laid: the bytes of all together are more than a phone gives an app. */
    private fun flatsAhead() {
        while (flatsAsked < city.flats.size && flats.size < AHEAD) city.flats[flatsAsked++].number.let { n -> flats += Ask { planes.flat(n) } }
    }

    private suspend fun SequenceScope<Pace>.lie(block: PressBlock, names: List<PlaneName>, cuts: MutableMap<PlaneName, Cut>) {
        for (name in names) if (name !in cuts) cut(block, name, name !in NAMES)?.let {
            cuts[name] = it
            passing += it.texture
            yield(Pace.More)
        }
    }

    /** Lays the place for this page, from back to front. */
    private fun laying(on: Laid) = iterator<Pace> {
        val begun = nanos()
        val lay = on.lay
        val w = lay.width
        val h = lay.height
        fun forNow(t: PressChip.Texture) = t.also { passing += it }
        fun done(vararg t: PressChip.Texture) = t.forEach { chip.free(it); passing -= it }
        val tiles = Ask { stock.grain() }
        val hairs = Ask { stock.hairs(city.seed) }
        val windows = if (city.panes.isEmpty() || panesAt == lay.slide) null else Ask { paneMap(city, lay.slide) }

        val a = List(3) { forNow(chip.sheet(w, h)) }
        val ids = List(2) { forNow(chip.sheet(w, h)) }
        val over = forNow(chip.sheet(w, h, true))
        val which = forNow(chip.sheet(w, h, true))
        chip.aim(*a.toTypedArray()); chip.empty(3)
        chip.aim(*ids.toTypedArray()); chip.empty(2)
        chip.aim(over); chip.empty()
        chip.aim(which); chip.empty()
        yield(Pace.More)

        for (flat in city.flats) {
            flatsAhead()
            val block = got(flats.first())
            flats.removeFirst()
            flatsAhead()
            val cuts = HashMap<PlaneName, Cut>()
            fun gone(names: Collection<PlaneName>) = names.forEach { name -> cuts.remove(name)?.let { done(it.texture) } }
            fun put(p: PressChip.Program, names: List<PlaneName>) {
                chip.use(p)
                p.four("box", flat.box); p.four("cam", on.at); p.two("size", w.toFloat(), h.toFloat())
                p.two("dv", flat.slideX * lay.slide, flat.slideY * lay.slide); p.two("sheet", block.width.toFloat(), block.height.toFloat())
                cutsOf(p, "at", names) { cuts[it] }
            }
            lie(block, LOADS, cuts)
            chip.aim(*a.toTypedArray())
            put(loads, LOADS)
            chip.blend(true)
            chip.draw()
            chip.blend(false)
            gone(LOADS - NUMBERS.toSet())
            lie(block, NUMBERS, cuts)
            put(numbers, NUMBERS)
            numbers.numbers("lut", flat.inks)
            numbers.one("flat_", flat.number)
            for (mode in 0..2) {
                when (mode) { 0 -> chip.aim(*ids.toTypedArray()); 1 -> chip.aim(which); else -> chip.aim(over) }
                numbers.one("mode", mode)
                chip.draw()
            }
            gone(PlaneName.entries)
            chip.flush()
            yield(Pace.More)
        }
        told("${city.flats.size} flats", begun)

        val wood = HashMap<String, PressChip.Texture>()
        for ((name, it) in got(tiles)) {
            if (name == FLECK) {
                if (!::fleck.isInitialized) fleck = repeating(it)
                wood[name] = fleck
            } else wood[name] = forNow(repeating(it))
            yield(Pace.More)
        }
        wood["tab"] = forNow(chip.numbers(4, PressCity.GRAIN_ROWS, city.grain))
        fun set(p: PressChip.Program, sheets: Map<String, PressChip.Texture>, vararg to: PressChip.Texture) {
            chip.aim(*to)
            chip.use(p)
            for (sampler in p.units) chip.bind(p, sampler, sheets[sampler] ?: wood[sampler] ?: nothing)
            p.four("cam", on.at)
        }
        val names = mapOf("i" to ids[0], "j" to ids[1], "k" to over, "f" to which)
        fun sheets(count: Int) = repeat(count) { on.sheets += chip.sheet(w, h) }
        sheets(2)
        set(grain, names + mapOf("a" to a[0], "b" to a[1], "c" to a[2]), on.a, on.b)
        grain.one("part", 0)
        chip.drawInBands(w, h, BANDS)
        done(*a.toTypedArray())
        yield(Pace.More)
        sheets(2)
        set(grain, names, on.i, on.j)
        grain.one("part", 1)
        chip.drawInBands(w, h, BANDS)
        done(*ids.toTypedArray(), over, which)
        yield(Pace.More)
        wood["hr"] = got(hairs).let { forNow(repeating(it)) }
        sheets(1)
        set(paper, emptyMap(), on.paper)
        paper.three("tint", city.tint)
        chip.drawInBands(w, h, 2)
        done(*passing.toTypedArray())
        sky?.let { ask -> clouds = got(ask).mapValues { (_, it) -> repeating(it) } }
        sky = null
        windows?.let { ask ->
            val map = got(ask)
            panes?.let(chip::free)
            panes = chip.grey(map.width, map.height, map.bytes, false)
            panesAt = lay.slide
        }
        chip.rest()
        sheets(2)
        standing = null
        told("$w x $h laid", begun)
    }

    private fun repeating(it: Grey) = chip.grey(it.width, it.height, it.bytes, true, GLES30.GL_REPEAT)

    private fun told(what: String, since: Long = begun) = Log.i(TAG, "$what after ${(nanos() - since) / 1_000_000} ms, ${chip.bytes / 1_000_000} MB on the chip, at most ${chip.most / 1_000_000}")

    private fun cut(block: PressBlock, name: PlaneName, smooth: Boolean): Cut? = block[name]?.let {
        Cut(chip.grey(it.width, it.height, it.bytes, smooth), floatArrayOf(it.x.toFloat(), it.y.toFloat(), it.width.toFloat(), it.height.toFloat()))
    }

    private val placesScratch = FloatArray(36)

    /** Binds the planes [names], which a program calls by the same names in small letters, and tells it in [at] where they are cut. */
    private fun cutsOf(p: PressChip.Program, at: String, names: List<PlaneName>, of: (PlaneName) -> Cut?) {
        val places = if (names.size * 4 <= placesScratch.size) placesScratch else FloatArray(names.size * 4)
        for (i in names.indices) {
            val name = names[i]
            val cut = of(name)
            chip.bind(p, name.name.lowercase(), cut?.texture ?: nothing)
            (cut?.at ?: NO_CUT).copyInto(places, i * 4)
        }
        p.four(at, places, names.size)
    }

    private fun release(block: Block?) = block?.cuts?.values?.forEach { chip.free(it.texture) } ?: Unit

    /** Puts somebody who has been read on the chip, plane by plane. */
    private fun arriving(i: Int, block: PressBlock) = iterator<Pace> {
        val cuts = HashMap<PlaneName, Cut>()
        for (name in FIGURE) cut(block, name, name !in FIGURE_NAMES)?.let {
            cuts[name] = it
            yield(Pace.More)
        }
        val made = Block(block.width.toFloat(), block.height.toFloat(), cuts)
        // The hours may have gone on meanwhile.
        if (bench.isHere(i)) folk[i] = made else release(made)
        if (bench.isShown(i)) isNew = true
        standing = null
    }

    /** Somebody lies on the chip, or the pack has not got him. */
    fun shows(figure: Int) = folk[figure] != null || bench.isMissing(figure)

    override fun work(): Boolean {
        val end = nanos() + if (hasPrinted && laying == null) SHORT else LONG
        var busy: Boolean
        var made = false
        // One piece at least, however late it is: else a phone that is held up all the time would never get anywhere.
        do {
            // People come onto the chip while the laying waits for the next flat.
            busy = place() || people()
            made = made || busy
        } while (busy && nanos() < end)
        if (made) chip.check("making")
        // More could be done at once, but the hand and the glass come first.
        if (busy) wake()
        return isNew.also { isNew = false }
    }

    /** One piece of the programs and the laying. False if there is nothing to do, or somebody is still reading. */
    private fun place(): Boolean {
        val making = opening ?: moreMaking?.takeIf { asksMore } ?: laying ?: moreMaking?.takeIf { hasPrinted } ?: return hasPrinted && chip.keepNext(::keep)
        if (making.hasNext()) return making.next() == Pace.More
        when (making) {
            opening -> opening = null
            laying -> {
                laying = null
                isNew = true
            }
            else -> {
                moreMaking = null
                if (asksMore) isNew = true
                asksMore = false
            }
        }
        return true
    }

    /** Writes something that no picture waits for. If it cannot be, it is as if nobody had asked. */
    private fun keep(what: () -> Unit) {
        try {
            worker.execute {
                try {
                    what()
                } catch (e: Exception) {
                    Log.w(TAG, "A program is not kept", e)
                }
            }
        } catch (_: ChipRefused) {
            // The city was let go meanwhile.
        }
    }

    /** One piece of what is to be done for people. False if there is nothing to do now. */
    private fun people(): Boolean {
        arriving?.let {
            if (it.hasNext()) it.next() else arriving = null
            return true
        }
        val there = coming.firstOrNull { it.second.isThere }
        if (there != null) {
            coming.remove(there)
            val (i, ask) = there
            val block = ask.take()
            if (bench.arrived(i, block?.bytes)) arriving = arriving(i, checkNotNull(block)) else if (bench.isShown(i)) isNew = true
        }
        fetch()
        return there != null
    }

    private fun fetch() {
        while (coming.size < AHEAD) {
            val i = bench.next() ?: break
            coming += i to Ask { planes.figure(i) }
        }
    }

    /* ---------------------------------------------------------------- every picture */

    override fun print(hour: Float, step: Int, width: Int, height: Int): Boolean = printBetween(hour, step.toDouble(), width, height)

    override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean =
        print(PressMoment(hour.toDouble(), maxOf(step, 0.0), step >= 0), page(width, height))

    /** Prints [moment] into the frame buffer [target], 0 for the glass. False if the wood for this [page] is not laid yet: then nothing is drawn. */
    fun print(moment: PressMoment, page: PressPage, target: Int = 0): Boolean {
        val before = last
        if (hold?.from?.wish?.weather == moment.wish?.weather || bench.isTight) hold = null
        if (hold == null && before != null && before.wish?.weather != moment.wish?.weather && !bench.isTight) hold = Hold(before, nanos())
        seat = page
        val needs = mind.needs(moment).let { if (hasPrinted) it else early(it) }
        val old = hold?.let { mind.needs(it.from) }
        turnTo(if (old == null) needs else hold!!.needs(old, needs))
        if (!page.lay.same(wanted)) begin(page.lay)
        val on = laid
        // Compute PressFrame at most once per print() instead of up to 3x when moreMaking/fade are active.
        var computed: PressFrame? = null
        fun frameNow(): PressFrame = computed ?: mind.frame(moment, page).also { computed = it }
        asksMore = moreMaking != null && frameNow().hasMore
        if (laying != null || opening != null || asksMore || on == null) return false
        fetch()
        // The first picture comes in over a finished one: nobody may be missing in it. Later ones do not wait.
        if (!hasPrinted && needs.now.any { !shows(it) }) return false
        hold?.let { h ->
            if (needs.now.any { !shows(it) } && nanos() - h.since < HOLD && old!!.now.all(::shows)) {
                val then = PressMoment(h.from.hour, moment.step, moment.moving, h.from.wish)
                print(on, mind.frame(then, page), emptySet(), target)
                last = then
                return true
            }
            if (moment.moving) goOver(on, PressMoment(h.from.hour, moment.step, true, h.from.wish), page, emptySet(), CHANGE)
            hold = null
            turnTo(needs)
            missed = emptySet()
            computed = null
        }
        val p = frameNow()
        // Whoever comes too late comes in softly, but not while the hours fly: then nobody sees where he was missing. One goes over at a time.
        var hidden = if (missed.isEmpty() || !moment.moving || before == null || abs(moment.hour - before.hour) > SLOW) emptySet() else p.figures.mapNotNullTo(HashSet()) { f -> f.figure.takeIf { it in missed && folk[it] != null } }
        if (hidden.isNotEmpty() && fade == null) {
            goOver(on, moment, page, hidden, LATE)
            hidden = emptySet()
        }
        print(on, p, hidden, target)
        missed = p.figures.mapNotNullTo(HashSet()) { f -> f.figure.takeIf { it in hidden || !shows(it) } }
        last = moment
        moves = if (p.falls) Moves.Falls else if (p.moves) Moves.Steps else Moves.Nothing
        sort = (if (p.wx1[2] > 0) 1 else 0) + (if (p.wx1[3] > 0) 2 else 0) + (if (p.wx1[1] > .02f) 4 else 0) + (if (p.nl > 0) 8 else 0) + (if (p.hasMore) 16 else 0)
        if (!hasPrinted) {
            told("the first picture")
            stock.programs?.stands()
            if (moreMaking != null) wake()
        }
        if (!hasPrinted && needs !== mind.needs(moment)) isNew = true
        hasPrinted = true
        return true
    }

    private var all: PressNeeds? = null
    private var first = NOBODY

    /** What a first picture may ask for: nobody who [PressFigure.isLate]. They come in softly as soon as it stands. */
    private fun early(needs: PressNeeds): PressNeeds {
        fun isLate(i: Int) = city.figures[i].isLate
        if (needs.now.none(::isLate) && needs.next.none(::isLate)) return needs
        if (needs !== all) first = PressNeeds(needs.now.filterNot(::isLate), needs.next.filterNot(::isLate))
        all = needs
        return first
    }

    private fun turnTo(needs: PressNeeds) {
        if (needs !== hosts) {
            hosts = needs
            company = if (guests === NOBODY) needs else PressNeeds(needs.now + guests.now.filter { it !in needs.now }, needs.next.filter { it !in guests.now })
        }
        bench.turnTo(company)
    }

    /** Asks for the people of a picture that is to be printed [aside]; null: of none any more. */
    private fun invite(who: PressNeeds?) {
        val now = who ?: NOBODY
        if (now === guests || now.now == guests.now) return
        guests = now
        hosts.let { hosts = NOBODY; turnTo(it) }
        fetch()
    }

    /** Whether there is time and memory for a picture that is not for the glass. */
    val hasTime: Boolean get() = hasPrinted && laying == null && opening == null && !hurries && !isTight

    /** Only the picture on the glass is printed from now on: see [spare]. */
    val isTight: Boolean get() = bench.isTight

    /**
     * Prints [moment] into a sheet of its own and asks for it back; the glass keeps what it has. Null: the place is not laid for this [page], or somebody who
     * belongs into the picture is still on his way: then once more after the next [work]. The page must have the same lie as the glass, or all would be laid anew.
     */
    fun aside(moment: PressMoment, page: PressPage): PressChip.Reading? {
        val on = laid
        if (!hasTime || on == null || !page.lay.same(on.lay)) return null
        val needs = mind.needs(moment)
        invite(needs)
        if (needs.now.any { !shows(it) }) return null
        val p = mind.frame(moment, page)
        if (p.hasMore && more == null) return null
        val sheet = chip.sheet(on.lay.width, on.lay.height)
        print(on, p, emptySet(), 0, sheet)
        return chip.read(on.lay.width, on.lay.height).also { chip.free(sheet) }
    }

    /** No more pictures aside: who came for them may go. */
    fun asideDone() = invite(null)

    /** Another forecast for the same city: what stands on the glass goes over into its picture. */
    fun think(mind: PressMind) {
        val before = last
        val on = laid
        val page = seat
        if (before != null && on != null && page != null && hasTime && before.moving) goOver(on, before, page, emptySet(), CHANGE)
        this.mind = mind
        hold = null
        missed = emptySet()
        guests = NOBODY
        hosts = NOBODY
        // Another mind counts its inks from the beginning.
        turn = Int.MIN_VALUE
    }

    /** The picture [p] without the [hidden], and what still goes over it. */
    private fun print(on: Laid, p: PressFrame, hidden: Set<Int>, target: Int, into: PressChip.Texture? = null) {
        if (p.paletteTurn != turn) {
            inks.clear()
            inks.put(p.palette).flip()
            chip.refill(palette, inks)
            turn = p.paletteTurn
        }
        stand(on, if (hidden.isEmpty()) p.figures else p.figures.filter { it.figure !in hidden }, p.casts)
        if (into != null) chip.aim(into) else chip.aim(target, on.lay.width, on.lay.height)
        frame(on, p)
        val f = fade ?: return
        val part = clamp((nanos() - f.since).toDouble() / f.time)
        if (part < 1) {
            chip.use(over)
            chip.bind(over, "pic", f.picture)
            over.one("part", (1 - part * part * (3 - 2 * part)).toFloat())
            chip.blend(true)
            chip.draw()
            chip.blend(false)
        }
        if (part >= 1 || into != null) endFade()
    }

    /** What was seen until now, [moment] without the [hidden], goes away in the [time] over whatever is printed from now on. */
    private fun goOver(on: Laid, moment: PressMoment, page: PressPage, hidden: Set<Int>, time: Long) {
        val picture = chip.sheet(on.lay.width, on.lay.height)
        print(on, mind.frame(moment, page), hidden, 0, picture)
        fade = Fade(picture, nanos(), time)
    }

    private fun endFade() {
        fade?.let { chip.free(it.picture) }
        fade = null
    }

    private fun begin(lay: PressLay) {
        wanted = lay
        endFade()
        hold = null
        // The picture stands on the glass meanwhile: the old sheets go before the new ones come, never both at once.
        laid?.sheets?.forEach(chip::free)
        passing.forEach(chip::free)
        passing.clear()
        // Some were laid already on a page that nobody wants any more, so begin again from the back.
        if (flatsAsked > flats.size) {
            flats.clear()
            flatsAsked = 0
        }
        val on = Laid(lay)
        laid = on
        laying = laying(on)
        flatsAhead()
        wake()
    }

    /** Prints everybody into two sheets of their own, if somebody has moved. */
    private fun stand(on: Laid, who: List<FigureAt>, inLight: Boolean) {
        if (standsInLight == inLight && standing?.let { same(it, who) } == true) return
        chip.aim(on.folk); chip.empty()
        chip.aim(on.folkInks); chip.empty()
        val p = figure
        chip.use(p)
        p.four("cam", on.at); p.two("size", on.lay.width.toFloat(), on.lay.height.toFloat())
        chip.bind(p, "J2", on.j)
        // The names of the inks: first the soft rims of all, then all bodies, so that a rim never renames the tree behind it.
        // In the light of a lamp their shadows lie down before any body has a name (3), and the rim of a body leaves them alone.
        for (mode in if (inLight) LIT else UNLIT) {
            if (mode == 0) chip.aim(on.folk) else chip.aim(on.folkInks)
            if (city.hasCasts) chip.mask(mode != 3, mode != 1)
            chip.blend(mode == 0)
            p.one("mode", mode)
            for (it in who) {
                if (mode == 3 && it.throwsX == 0f && it.throwsY == 0f) continue
                val wood = folk[it.figure] ?: continue
                val f = city.figures[it.figure]
                p.four("at", it.x, it.y, it.size, 0f); p.four("box", f.box)
                p.four("cel", (it.pose % f.columns).toFloat(), (it.pose / f.columns).toFloat(), 1f / f.columns, 1f / f.rows)
                p.one("bend", it.bend); p.one("flip", if (it.flip) 1f else 0f); p.one("flat_", it.flat)
                if (city.hasCasts) { p.two("thr", if (mode == 3) it.throwsX else 0f, if (mode == 3) it.throwsY else 0f); p.one("ins", it.inside) }
                p.numbers("lut", f.inks); p.two("sheet", wood.width, wood.height)
                cutsOf(p, "cut", FIGURE) { name -> wood.cuts[name] }
                chip.draw(34)
            }
        }
        chip.blend(false)
        if (city.hasCasts) chip.mask(colour = true, alpha = true)
        standing = who.toList()
        standsInLight = inLight
    }

    private fun same(a: List<FigureAt>, b: List<FigureAt>) = a.size == b.size && a.indices.all { k ->
        val x = a[k]
        val y = b[k]
        x.figure == y.figure && x.x == y.x && x.y == y.y && x.pose == y.pose && x.flat == y.flat && x.flip == y.flip && x.bend == y.bend && x.size == y.size &&
            x.inside == y.inside && x.throwsX == y.throwsX && x.throwsY == y.throwsY
    }

    private fun frame(on: Laid, f: PressFrame) {
        val p = if (f.hasMore) checkNotNull(more) { "a cloud or a front, and nothing to print it with" } else frame
        chip.use(p)
        chip.bind(p, "A2", on.a); chip.bind(p, "B2", on.b); chip.bind(p, "I2", on.i); chip.bind(p, "J2", on.j)
        chip.bind(p, "FA", on.folk); chip.bind(p, "FB", on.folkInks); chip.bind(p, "pap", on.paper); chip.bind(p, "pal", palette)
        chip.bind(p, "cu", clouds.getValue("cu")); chip.bind(p, "dk", clouds.getValue("dk")); chip.bind(p, FLECK, fleck)
        p.two("size", on.lay.width.toFloat(), on.lay.height.toFloat())
        p.four("cam", on.at); p.four("sky_", f.sky); p.four("band", f.band)
        p.four("wx1_", f.wx1); p.four("wx2_", f.wx2); p.four("wx3_", f.wx3)
        p.four("sunp", f.sunp); p.four("moonp", f.moonp); p.one("moonk_", f.moonk)
        p.four("qb1", f.qb1); p.four("qb2", f.qb2); p.four("qb3", f.qb3); p.three("foot", f.foot)
        p.one("nc", f.nc)
        if (f.nc > 0) { p.four("cw", f.cw, f.nc); p.four("ci", f.ci, f.nc) }
        p.four("fd", f.fd, 17)
        p.one("nl", f.nl)
        if (f.nl > 0) { p.four("lp", f.lp, f.nl); p.four("lq", f.lq, f.nl); p.three("lc", f.lc, f.nl) }
        p.one("nz", f.nz)
        if (f.nz > 0) p.three("bz", f.bz, f.nz)
        p.three("paper", f.paper); p.three("Kband", f.kBand); p.three("Kcl_", f.kCl); p.three("Kcs_", f.kCs); p.three("Ksun", f.kSun)
        p.three("Kmoon", f.kMoon); p.three("Kfog_", f.kFog); p.three("Kline_", f.kLine); p.three("Ksnow_", f.kSnow); p.three("Kwarm", f.kWarm)
        p.three("Kflake_", f.kFlake)
        if (city.panes.isNotEmpty()) {
            chip.bind(p, "pm", panes ?: nothing)
            p.two("corner", city.left, city.top)
        }
        if (f.hasMore) {
            chip.bind(p, "sk", cutClouds ?: nothing)
            p.two("nk", f.skies, if (f.skiesOverLand) 1 else 0)
            p.two("nf", f.fronts, if (f.frontOfWeather) 1 else 0)
            p.two("skz", 1f / maxOf(1, city.cloudWidth), 1f / maxOf(1, city.cloudHeight))
        }
        chip.draw()
    }

    /** Memory is short: from now on only those lie here who are in the picture. */
    override fun spare() {
        bench.spare()
        chip.rest()
        // Nothing may be printed for a long time, and what is not sent to the chip frees nothing.
        chip.flush()
    }

    companion object {
        const val TAG = "CityPress"
        private val NOBODY = PressNeeds(emptyList(), emptyList())
        /** Flats, and people, that are read at a time, or have been read and are not on the chip yet. */
        private const val AHEAD = 2
        private const val PROGRAMS = 6
        private const val FLECK = "tK"
        private val UNLIT = intArrayOf(0, 1, 2)
        private val LIT = intArrayOf(3, 0, 1, 2)
        /** Nanoseconds: so long the last weather stays for sheets that are still on their way; so long it goes over; and so long somebody who is late comes in. */
        private const val HOLD = 300_000_000L
        private const val CHANGE = 280_000_000L
        private const val LATE = 150_000_000L
        /** Hours from one picture to the next. */
        private const val SLOW = .02
        /** The grain is reckoned for every dot of the page; in so many pieces that none of them holds up the screen. */
        private const val BANDS = 8
        /** Nanoseconds that one call of [work] takes, but for its last piece: while the hand turns the hours, and while there is no picture. */
        private const val SHORT = 3_000_000L
        private const val LONG = 10_000_000L
        /** A plane that is not there: one dot of nought. */
        private val NO_CUT = floatArrayOf(0f, 0f, 1f, 1f)
        private val LOADS = listOf(PlaneName.A0, PlaneName.A1, PlaneName.A2, PlaneName.B0, PlaneName.B1, PlaneName.B2, PlaneName.C0, PlaneName.C1)
        private val NUMBERS = listOf(PlaneName.A0, PlaneName.C0, PlaneName.C1, PlaneName.I0, PlaneName.I1, PlaneName.I2, PlaneName.J0, PlaneName.J1, PlaneName.J2)
        private val FIGURE = listOf(PlaneName.A0, PlaneName.A1, PlaneName.A2, PlaneName.I0, PlaneName.I1, PlaneName.I2)
        /** Planes of numbers: read from the nearest dot. The I2 of a figure is a mask. */
        private val NAMES = setOf(PlaneName.I0, PlaneName.I1, PlaneName.I2, PlaneName.J0, PlaneName.J1, PlaneName.J2)
        private val FIGURE_NAMES = setOf(PlaneName.I0, PlaneName.I1)
    }
}
