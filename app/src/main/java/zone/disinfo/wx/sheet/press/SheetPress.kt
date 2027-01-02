package zone.disinfo.wx.sheet.press

import android.opengl.GLES30
import android.util.Log
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.press.PressChip
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.sheet.SheetPlace

/**
 * The living press for sheets, lands/gallery/sheet/press.js of the library for this chip. It knows neither the page nor a forecast: only its [file], and whom it asks what an hour is like ([hourAt]) and where the land lies
 * ([placeAt]).
 *
 * The lights of the hour, shadows, sun, moon and stars are printed into one sheet, again only when the hour has moved ([land]). From that sheet every picture is printed ([draw]): the ground, then all that falls and hangs
 * in the wind, straight onto the glass. Nothing is ever copied, and no canvas has more than one sample a dot: every cut brings its own soft rim.
 *
 * The finger moves light and weather without a step. What stands nearest and who is there never fades: it changes with a clean cut, on a beat. The clock moves only what lives.
 *
 * One object belongs to one thread and to the context that is current there. Losing the context takes everything with it.
 */
internal class SheetPress(
    private val file: SheetFile, private val hourAt: (Float) -> SheetHour, private val placeAt: (Int, Int) -> SheetPlace?, private val worker: Executor, private val wake: () -> Unit,
    private val programs: ProgramShelf? = null,
) : ScenePress {
    private val table = file.table
    val chip = PressChip(programs)
    private val shelf = SheetShelf(file, chip, worker, wake)

    /* ------------------------------------------------------------ programs */

    private lateinit var plate: PressChip.Program
    private lateinit var mixer: PressChip.Program
    private lateinit var layer: PressChip.Program
    private lateinit var body: PressChip.Program
    private lateinit var rain: PressChip.Program
    private lateinit var snow: PressChip.Program
    /** Only for a land with cuts. */
    private var cut: PressChip.Program? = null
    private var leaf: PressChip.Program? = null
    private val making = ArrayDeque<PressChip.Program>()
    /** One dot of nothing, one of everything, and one of a tone that changes nothing. */
    private lateinit var none: PressChip.Texture
    private lateinit var even: PressChip.Texture
    private lateinit var full: PressChip.Texture
    private var bare = 0

    /* ------------------------------------------------------------ what lies there */

    private var hung: SheetHung? = null
    private var hungAt: CutsAt? = null
    private var hanging: Ask<SheetCuts>? = null
    private var hangingAt: CutsAt? = null
    /** The mixed land of this hour, and what it was mixed for. */
    private var mixed: PressChip.Texture? = null
    private var isStale = true
    private var isSpare = false

    /* ------------------------------------------------------------ this moment */

    private var hour: SheetHour? = null
    private var place: SheetPlace? = null
    private lateinit var m: SheetMix
    private var planned = Float.NaN
    private var ahead: CutsAt? = null
    /** Who is in the picture, by [Somebody.who], and at which stage the nearest things stand. They change on a beat. */
    private var show: Map<String, Somebody> = emptyMap()
    private var stage = 0
    private var beat = Long.MIN_VALUE

    /** The dress of a day, while it is read; whether it is worn; and its pictures for which an hour that is kept still waits. */
    private var robing: Ask<Boolean>? = null
    private var isWorn = false
    private var awaited: List<Lying> = emptyList()

    private var t = SheetWind.TM
    private var lastStep = -1.0
    private var wind = SheetWind(table)
    private val falls = table.rain
    private val begun = System.nanoTime()

    var hasPrinted = false
        private set
    override var moves = Moves.Lives
        private set
    override var sort = 0
        private set

    /** Bytes of textures, corners and the canvas. */
    val bytes: Long get() = chip.bytes + (hung?.bytes ?: 0) + (mixed?.let { it.bytes * GLASS } ?: 0)

    /* ------------------------------------------------------------ the making */

    override fun open() {
        chip.open()
        val one = IntArray(1)
        GLES30.glGenVertexArrays(1, one, 0)
        bare = one[0]
        GLES30.glBindVertexArray(bare)
        none = chip.grey(1, 1, byteArrayOf(0), false)
        full = chip.grey(1, 1, byteArrayOf(-1), false)
        even = chip.colours(1, 1, PressChip.direct(4).apply { putInt(-0x7f7f7f80).flip() })
        plate = program("LAND", SheetShaders.LAND_V, SheetShaders.LAND_F)
        mixer = program("MIX", SheetShaders.LAY_V, SheetShaders.MIX_F)
        layer = program("LAY", SheetShaders.LAY_V, SheetShaders.LAY_F)
        body = program("BODY", SheetShaders.BODY_V, SheetShaders.BODY_F)
        rain = program("RAIN", SheetShaders.RAIN_V, SheetShaders.RAIN_F, "where")
        snow = program("SNOW", SheetShaders.SNOW_V, SheetShaders.SNOW_F, "where")
        if (table.cutLight != null) {
            cut = program("CUT", SheetShaders.CUT_V, SheetShaders.CUT_F, "hang")
            leaf = program("LEAF", SheetShaders.LEAF_V, SheetShaders.CUT_F, "hang")
        }
        chip.check("opening")
    }

    /** [asks]: textures that the corners read; [PressChip] counts only those that the dots read. */
    private fun program(name: String, vertex: String, fragment: String, vararg asks: String): PressChip.Program =
        chip.program(name, vertex, fragment, asks.toList()).also { making += it }

    /** What a program is told only once. */
    private fun settle(p: PressChip.Program) {
        if (p === mixer) p.two("shear", 0f, 0f)
        if (p !== rain) return
        val f = falls
        val ticks = f.ticks.take(8)
        val all = ticks.sumOf { it[0].toDouble() }.toFloat().let { if (it == 0f) 1f else it }
        val a = FloatArray(32)
        val b = FloatArray(32)
        ticks.forEachIndexed { i, q ->
            floatArrayOf(q[1], q[2], q[3], q[4]).copyInto(a, i * 4)
            floatArrayOf(q[0] / all, q[5], q[6], q[7]).copyInto(b, i * 4)
        }
        val v = f.veil
        val off = f.off ?: FloatArray(3)
        val spots = f.spots ?: FloatArray(6)
        p.four("land", f.land)
        p.four("face", f.face ?: FloatArray(4))
        if (v == null) p.four("veil", 0f, 0f, -1e4f, 0f) else p.four("veil", v.top, v.bottom, v.land, v.strength)
        p.four("off", off[0], off[1], off[2], 0f)
        p.one("slant", f.slant.toFloat())
        p.four("tickA", a, 8)
        p.four("tickB", b, 8)
        p.one("nticks", ticks.size)
        p.three("pathA", spots.copyOfRange(0, 3))
        p.three("pathB", spots.copyOfRange(3, 6))
        p.three("veilk", v?.ink ?: FloatArray(3))
        p.three("cdark", f.dark)
        p.three("cpale", f.pale)
        p.two("ckeep", f.keep, f.mix)
        p.one("dir", table.dir.toFloat())
        p.one("amount", min(1.0, f.amount).toFloat())
    }

    override fun work(): Boolean {
        var isNew = false
        if (making.isNotEmpty()) {
            // Batch shader link finishes within a 12 ms frame budget (loads all cached binaries in 1 tick!).
            val deadline = System.nanoTime() + 12_000_000L
            while (making.isNotEmpty()) {
                val next = making.first()
                chip.finish(next)
                settle(next)
                chip.check(next.name)
                making.removeFirst()
                if (making.isEmpty()) {
                    isNew = true
                    break
                }
                if (System.nanoTime() >= deadline) break
            }
        }
        val cuts = hanging
        if (cuts != null && cuts.isThere && making.isEmpty()) {
            hanging = null
            val made = cuts.take()
            if (hangingAt === ahead) {
                hung?.free()
                hung = SheetHung(chip, made, SheetGrain.tiles)
                hungAt = hangingAt
                hanged(made)
                wind = SheetWind(table, gap = made.head.gap, pose = made.head.pose)
                isNew = true
            }
        }
        if (robing?.isThere == true) {
            try {
                robing?.take()
                isNew = true
            } catch (e: PackRefused) {
                // The page goes on without it.
                Log.w(TAG, "The dress of ${file.land} is not worn", e)
            }
            robing = null
        }
        val uploaded = shelf.work()
        if (uploaded != null) {
            if (shelf.isNeeded(uploaded)) {
                isNew = true
                isStale = true
            }
        } else if (hasPrinted && making.isEmpty() && !shelf.isReady && hanging == null) {
            if (chip.keepNext { job -> worker.execute { runCatching(job) } }) wake()
            else chip.rest()
        }
        GLES30.glBindVertexArray(bare)
        if (!hasPrinted || uploaded != null || making.isNotEmpty()) chip.check("making")
        if (making.isNotEmpty() || shelf.isReady || hanging?.isThere == true) wake()
        return isNew
    }

    private var hungPaper: FloatArray? = null

    /** What the two programs for cuts must know of these. */
    private fun hanged(c: SheetCuts) {
        val h = c.head
        hungPaper = FloatArray(3) { h.paper[it] / 255f }
        val inks = FloatArray(160)
        val grains = FloatArray(160)
        h.inks.forEachIndexed { i, (ink, grain) ->
            ink.copyInto(inks, i * 4)
            grain.copyInto(grains, i * 4)
        }
        for (p in listOfNotNull(cut, leaf)) {
            chip.use(p)
            p.three("paper", h.paper)
            p.three("Kf", h.footWash)
            p.three("Ks", h.pull)
            p.three("Kg", h.slopeWash)
            GLES30.glUniform1fv(p.at("slope"), 40, h.slope, 0)
            p.four("ink", inks, 40)
            p.four("gr", grains, 40)
            p.one("low", h.low)
            p.four("foot", h.foot)
            p.one("on", 1f)
            p.one("fs", -1)
            p.one("mine", 1)
        }
        leaf?.let { p ->
            chip.use(p)
            p.one("soft", 1)
            val (dark, pale) = h.leaf ?: (0 to 0)
            p.two("kl", dark, pale)
        }
    }

    override fun spare() {
        isSpare = true
        undress()
        chip.rest()
        shelf.spare()
        planned = Float.NaN
        if (ahead == null) dropCuts()
    }

    private fun dropCuts() {
        hung?.free()
        hung = null
        hungAt = null
        hungPaper = null
    }

    /* ------------------------------------------------------------ what is needed */

    /** Everything that a picture of [m] is printed from. */
    private fun needs(m: SheetMix, half: Boolean): List<Lying> {
        val out = ArrayList<Lying>()
        for (p in m.plates()) out += shelf.plateOf(p, m.isTall, if (half) Way.Half else Way.Plate)
        m.steps?.let { out += Lying(it, Way.Steps) }
        if (m.weights.any { it.night > 0 } || (m.front?.night ?: 0.0) > 0) m.glow?.let { out += Lying(it, Way.Mask) }
        val wants = m.wants().values
        for ((s, _) in m.shadows { id -> wants.any { it.id == id } }) out += Lying(s.sheet.part, Way.Mask)
        if (m.hour.wet > .01) wet(m)?.let { out += Lying(it.part, Way.Mask) }
        if (m.sun != null) table.heaven.sunPath?.let { out += Lying(it.sheet.part, Way.Mask) }
        if (m.moon != null) table.heaven.path?.let { out += Lying(it.sheet.part, Way.Mask) }
        for (c in wants) c.sheets.forEach { out += Lying(it.part, Way.Sheet) }
        m.cuts?.takes(m.isTall)?.let { out += Lying(it.part, Way.Mask) }
        if (m.cuts != null) table.tone?.let { out += Lying(it, Way.Sheet) }
        falls.where?.let { out += Lying(it, Way.Mask) }
        if (half || !hasPrinted) return out
        // Where so many lights meet that there is no room for them, the weakest are read at a quarter of their dots: so little of each shows that nobody can tell.
        var sum = shelf.cost(out)
        for (e in m.weights.drop(1).reversed()) {
            if (sum <= shelf.room || e.share > WEAK) break
            val whole = shelf.plateOf(e.light.plate, m.isTall)
            val i = out.indexOf(whole)
            if (i < 0) continue
            out[i] = whole.copy(way = Way.Half)
            sum -= shelf.cost(listOf(whole)) - shelf.cost(listOf(out[i]))
        }
        return out
    }

    private fun wet(m: SheetMix): Laid? = table.wet ?: table.cutLight?.takes(m.isTall)

    /** Has the pictures of this hour read, and as far as there is room those of the hours round it: first small, so that the finger never waits, then as they are. */
    private fun plan(at: Float, width: Int, height: Int) {
        planned = at
        val seat = checkNotNull(place)
        shelf.room = if (isSpare) 0 else max(ROOM - width * height * 4L * GLASS - (table.cutLight?.let { CUTS } ?: 0), LEAST)
        val now = LinkedHashSet(needs(m, false))
        for (c in show.values) c.sheets.forEach { now += Lying(it.part, Way.Sheet) }
        now += awaited
        val soon = ArrayList<Lying>()
        var cuts = m.cuts?.cuts(m.isTall)
        if (!isSpare) {
            val near = NEAR.filter { at + it >= 0 }.map { file.mix(hourAt(at + it), seat) }
            near.flatMapTo(soon) { needs(it, true) }
            table.lights(m.hour.month).values.flatten().mapTo(soon) { shelf.plateOf(it.plate, m.isTall, Way.Half) }
            near.take(2).flatMapTo(soon) { needs(it, false) }
            // Cuts take long to read, so they are fetched while the storm is still far.
            if (cuts == null) cuts = near.firstNotNullOfOrNull { n -> n.cuts?.cuts(m.isTall) } ?: FAR.filter { at + it >= 0 }.firstNotNullOfOrNull { file.mix(hourAt(at + it), seat).cuts?.cuts(m.isTall) }
        }
        shelf.want(now, soon)
        ahead = cuts
        if (cuts != null && cuts !== hungAt && (hanging == null || hangingAt !== cuts)) {
            hangingAt = cuts
            hanging = Ask(worker, wake) { file.cuts(cuts).also { SheetGrain.tiles } }
        }
        if (cuts == null && isSpare || hungAt != null && cuts != null && hungAt !== cuts) dropCuts()
    }

    /** Whether the chip has what this picture cannot be without. The first one must be whole, or somebody would come late into it. */
    private fun isReady(): Boolean {
        if (making.isNotEmpty()) return false
        val isHung = m.cuts == null || hung != null && hungAt === m.cuts?.cuts(m.isTall)
        if (!hasPrinted) return isHung && shelf.has(needs(m, false))
        // Where the nearest things have turned they are cuts.
        return (isHung || m.stage < 2) && m.plates().all { shelf.plate(it, m.isTall) != null } && (m.steps?.let { shelf[Lying(it, Way.Steps)] != null } ?: true)
    }

    /* ------------------------------------------------------------ one picture */

    override fun print(hour: Float, step: Int, width: Int, height: Int): Boolean = printBetween(hour, step.toDouble(), width, height)

    override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean {
        val seat = placeAt(width, height) ?: return false
        val now = hourAt(hour).let { if (it.dress && !isDressed(it, seat)) it.copy(dress = false) else it.also { h -> if (!h.dress) undress() } }
        val isMoved = now != this.hour || seat !== place
        if (isMoved) {
            this.hour = now
            place = seat
            m = file.mix(now, seat)
            isStale = true
        }
        if (isMoved && (shelf.lacks(needs(m, false)) || abs(hour - planned) >= .1f) || planned.isNaN() || shelf.lacks(awaited)) plan(hour, width, height)
        if (!isReady()) return false
        tick(step)
        // Where nothing moves there are no beats: whoever comes or goes does it with the finger.
        draw(width, height, isAtOnce = step < 0 || !hasPrinted || moves == Moves.Nothing)
        if (!hasPrinted) {
            programs?.stands()
            Log.i(TAG, "${file.land} lives after ${(System.nanoTime() - begun) / 1_000_000} ms, ${bytes / 1_000_000} MB")
        }
        hasPrinted = true
        return true
    }

    /**
     * Whether an hour that is kept may be told so. Not before the first picture, for which nobody shall wait longer; not where room is short; and not before all that the dress shows in it lies there, or some would come late into it
     * and others would be gone already. Until then the land stands as on any day.
     */
    private fun isDressed(now: SheetHour, seat: SheetPlace): Boolean {
        awaited = emptyList()
        if (!hasPrinted || isSpare) return false
        if (file.robe == null) {
            isWorn = false
            if (robing == null && file.hasDress) robing = Ask(worker, wake) { file.dressed() }
            return false
        }
        if (isWorn) return true
        val all = file.mix(now, seat).wants().values.flatMap { c -> c.sheets.map { Lying(it.part, Way.Sheet) } }
        isWorn = shelf.has(all)
        if (!isWorn) awaited = all
        return isWorn
    }

    private fun undress() {
        isWorn = false
        awaited = emptyList()
    }

    /** The clock of the wind. [step] counts sevenths of a second and begins again now and then; a pause is no time. */
    private fun tick(step: Double) {
        if (step < 0) {
            if (t != SheetWind.TM) rewind()
        } else if (lastStep >= 0) t += ((step - lastStep).let { if (it < -ROUND / 2) it + ROUND else it } / 7).coerceIn(0.0, LONGEST)
        lastStep = step
    }

    private fun rewind() {
        t = SheetWind.TM
        beat = Long.MIN_VALUE
        wind = SheetWind(table, gap = hung?.cuts?.head?.gap ?: 27.0, pose = hung?.cuts?.head?.pose)
    }

    /** For the proof: the picture at exactly [t] seconds; the marked moment is [SheetWind.TM]. Never backwards. */
    fun printAt(hour: Float, t: Double, width: Int, height: Int): Boolean {
        this.t = t
        lastStep = -1.0
        val step = if (t == SheetWind.TM) -1.0 else 0.0
        return printBetween(hour, step, width, height)
    }

    /** Whoever comes or goes does it on a beat, and so do tree and wash when the storm turns them. Nobody fades. */
    private fun people(isAtOnce: Boolean) {
        val now = floor((t - SheetWind.TM) * SheetWind.BEAT + .001).toLong()
        if (!isAtOnce && now == beat) return
        beat = now
        if (stage != m.stage) {
            stage = m.stage
            isStale = true
        }
        val wants = LinkedHashMap(m.wants())
        // Somebody who is still being read does not send away who was there before.
        for ((who, c) in wants.toList()) if (c.sheet != null && shelf[Lying(c.sheet.part, Way.Sheet)] == null) show[who]?.let { wants[who] = it }
        if (wants == show) return
        val gone = show.values.map { it.id }.toSet()
        val here = wants.values.map { it.id }.toSet()
        if (m.casts.any { it.of != null && (it.of in gone) != (it.of in here) }) isStale = true
        show = wants
        ids = here
    }

    private var ids: Set<String> = emptySet()

    private val view = FloatArray(4)
    private val g = FloatArray(16)
    private val gi = IntArray(4)
    private val boxes = FloatArray(16)
    private val shareScratch = FloatArray(4)
    private val nightsScratch = FloatArray(4)
    private val nkScratch = FloatArray(20)
    private val washesScratch = FloatArray(20)
    private val bodyAt = FloatArray(4)
    private var w = 0f
    private var h = 0f
    private var dot = 0f

    private fun draw(width: Int, height: Int, isAtOnce: Boolean) {
        val seat = checkNotNull(place)
        val hour = checkNotNull(hour)
        wind.strength = hour.wind
        w = width.toFloat()
        h = height.toFloat()
        view[0] = seat.left
        view[1] = seat.top
        view[2] = 1 / seat.width
        view[3] = 1 / seat.height
        dot = seat.width / width
        m.boxes().forEachIndexed { i, b -> b.copyInto(boxes, i * 4) }
        people(isAtOnce)
        val mixed = this.mixed
        if (isStale || mixed == null || mixed.width != width || mixed.height != height) land(width, height)

        val near = wind.near(t)
        for (i in 0..3) {
            val n = near.getOrNull(i)
            val q = n?.let(wind::gustAt)
            g[i * 4] = q?.at?.toFloat() ?: 1e6f
            g[i * 4 + 1] = q?.let { it.strength * hour.wind }?.toFloat() ?: 0f
            g[i * 4 + 2] = q?.holds?.toFloat() ?: 1f
            g[i * 4 + 3] = q?.pace?.toFloat() ?: 400f
            gi[i] = n ?: -1
        }

        chip.aim(0, width, height)
        chip.blend(false)
        GLES30.glBindVertexArray(bare)
        chip.use(plate)
        chip.bind(plate, "plate", checkNotNull(this.mixed))
        plate.four("view", view)
        plate.two("sheet", table.width, table.height)
        chip.draw()
        chip.blend(true)

        // Far, then under the cuts, then near.
        flakes(0)
        shower(VEIL)
        shower(STROKES, 0)
        if (m.robe != null) company(0)
        company(1)
        val hung = hung?.takeIf { m.cuts != null && hungAt === m.cuts?.cuts(m.isTall) }
        var isWet = false
        var isMid = false
        if (hung != null) {
            isLaidOut = false
            cut?.let { blow(it, hung) }
            leaf?.let { blow(it, hung) }
            hung.cuts.draws.forEachIndexed { i, d ->
                // What the ground answers lies on the wet yard and under everything that stands on it.
                if (!isWet && d.mode == SheetCuts.Mode.Solid && d.from > 0) {
                    isWet = true
                    shower(GROUND)
                }
                if (d.isMid && !isMid) {
                    isMid = true
                    shower(STROKES, 1)
                }
                if (d.count > 0 && (d.who == null || d.who in ids) && d.flakes != OLD) print(hung, i, d)
            }
        }
        if (!isWet) shower(GROUND)
        if (!isMid) shower(STROKES, 1)
        flakes(1)
        company(2)
        flakes(2)
        company(3)
        shower(STROKES, 2)
        flakes(3, hail = false)
        GLES30.glBindVertexArray(bare)
        if (!hasPrinted) chip.check("printing")

        val isRain = m.rain != null
        val isSnow = hour.snow * table.snow.amount >= FAINT || hour.hail * table.hail.amount >= FAINT
        moves = if (isRain || isSnow || hung != null) Moves.Lives else if (show.values.any { it.turns != null }) Moves.Steps else Moves.Nothing
        sort = (if (isRain) 1 else 0) + (if (isSnow) 2 else 0) + (if (hung != null) 4 else 0) + if (m.front != null) 8 else 0
    }

    private fun PressChip.Program.nights(lit: SheetMix.Lit) = nights(lit.night, lit.nk)

    private fun PressChip.Program.nights(night: Double, nk: FloatArray) {
        one("night", night.toFloat())
        four("nk", nk)
    }

    private fun PressChip.Program.front(isHidden: Boolean = true) {
        if (isHidden) four("fr", m.fr) else four("fr", m.fr[0], m.fr[1], 0f, m.fr[3])
        one("near", stage.toFloat())
    }

    private fun stepsIn(p: PressChip.Program) = chip.bind(p, "steps", m.steps?.let { shelf[Lying(it, Way.Steps)] } ?: none)

    /* ------------------------------------------------------------ the land of an hour */

    /** Once for each change. */
    private fun land(width: Int, height: Int) {
        val to = mixed?.takeIf { it.width == width && it.height == height } ?: run {
            mixed?.let(chip::free)
            chip.sheet(width, height).also {
                // Edges and strokes read it softly.
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                mixed = it
            }
        }
        fun on(part: Int?) = part?.let { shelf.plate(it, m.isTall) } ?: none
        GLES30.glBindVertexArray(bare)
        chip.aim(to)
        chip.blend(false)
        chip.use(mixer)
        val share = shareScratch.apply { fill(0f) }
        val nights = nightsScratch.apply { fill(0f) }
        val nk = nkScratch.apply { fill(1f) }
        val washes = washesScratch.apply { fill(0f) }
        for (i in 0..3) {
            val e = m.weights.getOrNull(i)
            chip.bind(mixer, "l$i", on(e?.light?.plate))
            if (e == null) continue
            share[i] = e.share.toFloat()
            nights[i] = e.night.toFloat()
            SheetMix.nk(e.light).copyInto(nk, i * 4)
            e.light.wash?.copyInto(washes, i * 4)
        }
        val f = m.front
        f?.let { SheetMix.nk(it.light).copyInto(nk, 16) }
        f?.light?.wash?.copyInto(washes, 16)
        // Where a tree changes, the fourth light gives its place to the land of the front without one.
        m.pair?.let { chip.bind(mixer, "l3", on(it.second)) }
        chip.bind(mixer, "l4", on(f?.light?.plate))
        chip.bind(mixer, "open", on(m.open))
        chip.bind(mixer, "glow", m.glow?.let { shelf[Lying(it, Way.Mask)] } ?: none)
        stepsIn(mixer)
        mixer.four("w", share)
        mixer.four("nb", nights)
        mixer.one("nf", f?.night?.toFloat() ?: 0f)
        mixer.four("nk", nk, 5)
        mixer.four("wa", washes, 5)
        mixer.one("bare", if (m.open != null && m.pair == null) 1 else 0)
        mixer.one("pair", if (m.pair != null) 1 else 0)
        mixer.one("og", m.og.toFloat())
        mixer.front()
        mixer.four("view", view)
        mixer.two("sheet", table.width, table.height)
        mixer.four("at", 0f, 0f, 0f, 0f)
        // Atmospheric tint: warm ochre smoke/AQI veil when smoky, or civil/nautical cobalt-rose twilight.
        val sm = m.hour.smoke.toFloat().coerceIn(0f, 1f)
        val sunDeg = m.hour.sun.toFloat()
        val twi = if (sunDeg in -12f..0f && m.hour.cloud < 0.55) {
            (1f - kotlin.math.abs(sunDeg + 5f) / 7f).coerceIn(0f, 1f) * (1f - m.hour.cloud.toFloat() * 0.8f) * 0.16f
        } else 0f
        if (sm > 0.04f) {
            mixer.four("atmo", 0.74f, 0.57f, 0.36f, (sm * 0.45f).coerceAtMost(0.45f))
        } else if (twi > 0.01f) {
            mixer.four("atmo", 0.25f, 0.24f, 0.42f, twi)
        } else {
            mixer.four("atmo", 0f, 0f, 0f, 0f)
        }
        chip.draw()

        chip.blend(true)
        for ((s, k) in m.shadows { it in ids }) lay(s.sheet, Way.Mask, 0, k, s.ink, 9f, m.shear(s))
        // The yard stays wet after the rain: so much ink as the ground takes.
        if (m.hour.wet > .01) wet(m)?.let { lay(it, Way.Mask, 0, min(1.0, m.hour.wet), table.wetInk, 2f) }
        heaven()
        isStale = false
    }

    private fun heaven() {
        val sky = table.heaven
        sky.stars?.let {
            bodyAt[0] = 0f; bodyAt[1] = 0f; bodyAt[2] = .7f; bodyAt[3] = 1f
            bodies(2, bodyAt, it.ink, m.stars, it.count * 4, it.top, it.bottom)
        }
        m.sun?.let { s ->
            val b = checkNotNull(sky.sun)
            bodyAt[0] = s.x.toFloat(); bodyAt[1] = s.y.toFloat(); bodyAt[2] = b.radius; bodyAt[3] = 1f
            bodies(0, bodyAt, b.ink, s.strength)
            sky.sunPath?.let { water(it, s) }
        }
        m.moon?.let { s ->
            val b = checkNotNull(sky.moon)
            val moon = checkNotNull(m.hour.moon)
            bodyAt[0] = s.x.toFloat(); bodyAt[1] = s.y.toFloat(); bodyAt[2] = b.radius; bodyAt[3] = moon.lit
            bodies(1, bodyAt, b.ink, s.strength, phase = moon.age)
            sky.path?.let { water(it, s) }
        }
    }

    private fun water(p: LightPath, s: SheetMix.Shine) {
        if (s.onWater > FAINT) lay(p.sheet, Way.Mask, 1, s.onWater, p.ink, 9f, isHidden = m.hidesHeaven)
    }

    private fun bodies(kind: Int, at: FloatArray, ink: FloatArray, strength: Double, count: Int = 1, top: Float = 0f, bottom: Float = 0f, phase: Float = 0.5f) {
        if (strength < FAINT) return
        val p = body
        chip.use(p)
        stepsIn(p)
        p.four("view", view)
        p.two("sheet", table.width, table.height)
        p.two("size", w, h)
        p.front(m.hidesHeaven)
        p.four("body", at)
        p.four("words", boxes, 4)
        p.two("yy", top, bottom)
        val clock = m.hour.clock
        p.one("turn", (-(if (clock > 12) clock - 24 else clock) * .2618).toFloat())
        p.one("kind", kind)
        p.three("ink", ink)
        p.one("k", strength.toFloat())
        p.one("dot_", dot)
        p.one("phase", phase)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, count)
    }

    /** One sheet laid on: a shadow, a light, one of the company. */
    private fun lay(sheet: Laid, way: Way, mode: Int, strength: Double, ink: FloatArray, upTo: Float, shear: FloatArray? = null, grow: Double = -1.0, lit: SheetMix.Lit? = null, isHidden: Boolean = true) {
        val p = layer
        chip.use(p)
        chip.bind(p, "pic", shelf[Lying(sheet.part, way)] ?: return)
        stepsIn(p)
        p.four("view", view)
        p.two("sheet", table.width, table.height)
        p.four("at", sheet.at)
        p.front(isHidden)
        p.one("mode", mode)
        p.one("mine", 0)
        p.one("a", strength.toFloat())
        p.one("grow", grow.toFloat())
        p.one("step_", upTo)
        p.three("ink", ink)
        p.nights(lit?.night ?: 0.0, (lit ?: m.under).nk)
        p.two("shear", shear?.get(0) ?: 0f, shear?.get(1) ?: 0f)
        if (mode == 0) GLES30.glBlendFunc(GLES30.GL_ZERO, GLES30.GL_SRC_COLOR) else GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        chip.draw()
    }

    private fun company(step: Int) {
        if (ids.isEmpty()) return
        GLES30.glBindVertexArray(bare)
        for (c in table.company) if (c.step == step && c.id in ids && c.sheet != null) somebody(c, c.sheet)
        for (c in m.robe?.company.orEmpty()) if (c.step == step && c.id in ids) (if (c.turns != null) c.turns.at(beat) else c.sheet)?.let { somebody(c, it) }
    }

    private fun somebody(c: Somebody, sheet: Laid) {
        val lit = m.lit(c, sheet)
        lay(sheet, Way.Sheet, 2, 1.0, if (c.ownInk) ONE else lit.tint, if (c.isOver) 9f else c.step.toFloat(), grow = c.grows?.let { min(1.0, it.of(m.hour)) } ?: -1.0, lit = lit.takeIf { !c.ownInk })
    }

    /* ------------------------------------------------------------ what falls */

    /** The veil far off, the strokes of one depth, or what the ground answers. Their number is the same on every glass. */
    private fun shower(act: Int, step: Int = 0) {
        val (before, behind) = m.rain ?: return
        val f = falls
        val isStorm = m.front?.light?.kind == Kind.Storm
        if (act == VEIL && !(f.veil != null && isStorm) || act == GROUND && f.ticks.isEmpty() && f.spots == null) return
        val many = when (act) { VEIL -> 70.0; STROKES -> MANY[step]; else -> if (f.ticks.isEmpty()) 109.2 else 780.0 }
        val p = rain
        isLaidOut = false
        chip.use(p)
        chip.bind(p, "plate", checkNotNull(mixed))
        chip.bind(p, "where", f.where?.let { shelf[Lying(it, Way.Mask)] } ?: full)
        stepsIn(p)
        val at = wind.rainClock(t, f.pace)
        p.one("act", act)
        p.one("step_", step)
        p.four("G", g, 4)
        p.four("view", view)
        p.one("t", t.toFloat())
        p.one("rt", at.toFloat())
        p.one("rate", max(.02, (wind.rainClock(t + .01, f.pace) - at) * 100).toFloat())
        p.one("dot_", dot)
        if (act == VEIL) p.two("share", 0f, 1.18f) else p.two("share", before.toFloat(), behind.toFloat())
        p.front()
        p.nights(m.falling)
        p.one("drift", (f.drift * table.dir * wind.gone(t)).toFloat())
        p.two("sheet", table.width, table.height)
        p.four("box", boxes, 4)
        p.two("size", w, h)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glBindVertexArray(bare)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, (many * max(1.0, f.amount)).roundToInt())
    }

    private fun flakes(step: Int, hail: Boolean = true) {
        snow(step, table.snow, m.hour.snow, SNOW[step], false)
        if (hail) snow(step, table.hail, m.hour.hail, HAIL[step], true)
    }

    /** Snow and hail of one depth. [z]: the first flake, how many, the smallest and the largest. */
    private fun snow(step: Int, f: Fall, amount: Double, z: FloatArray, isHail: Boolean) {
        val much = amount * f.amount
        if (much < FAINT) return
        val p = snow
        chip.use(p)
        chip.bind(p, "where", (f.where ?: falls.where)?.let { shelf[Lying(it, Way.Mask)] } ?: full)
        stepsIn(p)
        p.four("land", f.land)
        p.one("slant", (f.slant * (.6 + .4 * m.hour.wind)).toFloat())
        p.one("hail", if (isHail) 1 else 0)
        p.three("flake", f.flake ?: hungPaper ?: PAPER)
        p.nights(m.falling)
        p.one("first", z[0].toInt() * 2)
        p.two("rr", z[2], z[3])
        p.one("step_", step)
        p.four("view", view)
        p.four("words", boxes, 4)
        p.one("t", t.toFloat())
        p.one("dir", table.dir.toFloat())
        p.one("gone", wind.gone(t).toFloat())
        p.one("amount", min(1.0, much).toFloat())
        p.one("drift", (f.drift * table.dir * wind.gone(t)).toFloat())
        p.one("dot_", dot)
        p.one("footy", checkNotNull(place).foot)
        p.two("sheet", table.width, table.height)
        p.two("size", w, h)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glBindVertexArray(bare)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES, 0, 24, (z[1] * max(1.0, much)).roundToInt())
    }

    /* ------------------------------------------------------------ what hangs in the wind */

    /** Tells a program for cuts this moment. */
    private fun blow(p: PressChip.Program, hung: SheetHung) {
        val head = hung.cuts.head
        val f = checkNotNull(m.front)
        val tb = SheetWind.beat(t)
        val takes = f.light.takes(m.isTall)
        val since = max(0.0, t - SheetWind.TM)
        chip.use(p)
        p.front()
        p.nights(f.night, SheetMix.nk(f.light))
        p.four("takesat", takes?.at ?: UNIT)
        p.four("G", g, 4)
        GLES30.glUniform4i(p.at("Gi"), gi[0], gi[1], gi[2], gi[3])
        p.one("pose", wind.poseAt(tb))
        p.one("t", t.toFloat())
        p.one("tb", tb.toFloat())
        p.one("dot_", dot)
        // A leaf that a drop strikes is thrown down for a beat.
        if (p === leaf) p.one("hits", if (tb == SheetWind.TM) 0f else .03f)
        p.one("creep", (head.creep * (1 - exp(-since / 75))).toFloat())
        p.one("lid", (head.lid * (1 - exp(-since * .13 / 14))).toFloat())
        p.one("dir", table.dir.toFloat())
        p.one("drift", wind.gone(t).toFloat())
        p.one("slip", wind.slipAt(t).toFloat())
        p.four("words", boxes, 4)
        p.one("footy", checkNotNull(place).foot)
        p.two("sheet", table.width, table.height)
        p.four("view", view)
        p.two("size", w, h)
    }

    /** The textures for the cuts lie on the units that both programs for them read. Whatever is printed in between puts others there. */
    private var isLaidOut = false

    private fun layOut(p: PressChip.Program, hung: SheetHung) {
        isLaidOut = true
        chip.bind(p, "hang", hung.hangers)
        chip.bind(p, "tK", hung.grains[0])
        chip.bind(p, "tF", hung.grains[1])
        chip.bind(p, "tQ", hung.grains[2])
        chip.bind(p, "tone", table.tone?.let { shelf[Lying(it, Way.Sheet)] } ?: even)
        chip.bind(p, "takes", m.cuts?.takes(m.isTall)?.let { shelf[Lying(it.part, Way.Mask)] } ?: none)
        chip.bind(p, "plate", checkNotNull(mixed))
        stepsIn(p)
    }

    private fun print(hung: SheetHung, i: Int, d: SheetCuts.Draw) {
        val isLeaf = d.mode == SheetCuts.Mode.Leaf
        val p = checkNotNull(if (isLeaf) leaf else cut)
        chip.use(p)
        if (!isLaidOut) layOut(p, hung)
        p.one("mode", d.mode.number)
        p.one("fs", if (isLeaf) -1 else d.flakes ?: -1)
        p.one("on", if (d.isBehind && !isLeaf) 2f else if (d.isTop && !isLeaf) 0f else 1f)
        when (d.mode) {
            SheetCuts.Mode.Edge -> GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ZERO)
            SheetCuts.Mode.Solid, SheetCuts.Mode.Leaf -> GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_SRC_ALPHA)
            else -> GLES30.glBlendFunc(GLES30.GL_ZERO, GLES30.GL_SRC_COLOR)
        }
        GLES30.glBindVertexArray(if (isLeaf) hung.leaves[i] else hung.corners)
        if (isLeaf) GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES, 0, CutsAtRest.LEAF.size, d.count) else GLES30.glDrawElements(GLES30.GL_TRIANGLES, d.count, GLES30.GL_UNSIGNED_INT, d.from * 4)
    }

    private companion object {
        const val TAG = "SheetPress"
        const val VEIL = 0
        const val STROKES = 1
        const val GROUND = 2
        val MANY = doubleArrayOf(950.0, 900.0, 780.0)
        val SNOW = listOf(floatArrayOf(0f, 640f, .42f, 1f), floatArrayOf(640f, 150f, .75f, 1.3f), floatArrayOf(790f, 110f, 1.3f, 2.4f), floatArrayOf(900f, 8f, 3f, 4.6f))
        val HAIL = listOf(floatArrayOf(0f, 140f, .45f, .8f), floatArrayOf(140f, 170f, .7f, 1.1f), floatArrayOf(310f, 110f, 1f, 1.6f), floatArrayOf(0f, 0f, 1f, 1f))
        val PAPER = floatArrayOf(227.24f / 255, 216.55f / 255, 187.83f / 255)
        val ONE = floatArrayOf(1f, 1f, 1f)
        val UNIT = floatArrayOf(0f, 0f, 1f, 1f)
        /** These only the old finished picture has. */
        const val OLD = 9
        const val FAINT = SheetMix.FAINT
        /** A light of no more than this share may be printed from its small copy. */
        const val WEAK = .25

        /** The steps begin again after so many. */
        const val ROUND = 16384.0
        /** Longer than this between two pictures is a pause, and the wind waits. */
        const val LONGEST = .25

        /** Hours round this one whose lights are read ahead, the likeliest first, and those that are asked only whether there is a storm. */
        val NEAR = floatArrayOf(1f, -1f, 2f, -2f, 3f)
        val FAR = floatArrayOf(4f, 5f, 6f, 8f, -3f)

        /** What textures, corners and the canvas may take together; how many canvases of the glass there are, the mixed land and the three of a window that is printed again and again; and what is kept free for cuts. */
        const val ROOM = 70_000_000L
        const val GLASS = 4
        const val CUTS = 6_000_000L
        const val LEAST = 24_000_000L
    }
}
