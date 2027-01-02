package zone.disinfo.wx.sheet.press

import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.Grey
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.city.press.ofDress
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.sheet.SheetDress
import zone.disinfo.wx.sheet.SheetFraming
import zone.disinfo.wx.sheet.SheetFront
import zone.disinfo.wx.sheet.SheetInks
import zone.disinfo.wx.sheet.SheetMind
import zone.disinfo.wx.sheet.SheetPack
import zone.disinfo.wx.sheet.SheetPlace
import zone.disinfo.wx.sheet.SheetState
import zone.disinfo.wx.sheet.SheetStrip

/** An opened `<land>.sheets`. What it says is checked; its parts are unpacked when somebody asks, and only as large as they said. */
internal class SheetFile(file: ByteArray, private val store: Int, val parts: List<SheetReader.Part>, val table: SheetLand, override val sha256: String, private val pictures: SheetPictures) : SheetPack {
    @Volatile private var file: ByteArray? = file

    override val land: String get() = table.land
    override val width: Float get() = table.width
    override val height: Float get() = table.height
    override val tall: SheetFraming get() = table.tall
    override val short: SheetFraming get() = table.short
    override val slant: Float get() = (-table.dir * table.rain.slant).toFloat()

    override fun close() {
        file = null
        robe = null
        laid = null
    }

    /* ------------------------------------------------------------ the dress of a day */

    @Volatile private var given: SheetDress? = null
    @Volatile private var worn: SheetDress? = null

    /** The dress, once somebody has read it. */
    @Volatile var robe: Robe? = null
        private set

    /** The same for its parts: some may still be asked for after it has been taken off. */
    @Volatile private var laid: Robe? = null

    /** A picture of it cannot be had: the land goes on as on any day. [why] is handed on as it is, for a phone that was short of memory has found nothing wrong with the dress. */
    override fun undress(why: PackRefused) {
        robe = null
        worn?.refused(why)
        worn = null
    }

    fun isOfDress(part: Int): Boolean = part >= parts.size

    /** There is a dress that nobody has read yet. */
    val hasDress: Boolean get() = given != null

    override fun wear(dress: SheetDress) {
        check(given == null && laid == null) { "$land has a dress" }
        given = dress
    }

    @Synchronized
    override fun dressed(): Boolean {
        if (robe != null) return true
        val dress = given ?: return false
        // Whatever comes of it, it is asked only once.
        given = null
        open()
        robe = try {
            ofDress { SheetReader.dress(dress.read(), this) }.also { laid = it }
        } catch (e: PackRefused) {
            dress.refused(e)
            throw e
        }
        worn = dress
        return true
    }

    private fun open(): ByteArray = file ?: SheetReader.refuse(Refusal.Closed, "$land was let go")

    /* ------------------------------------------------------------ parts */

    /** Those of the dress are numbered on behind those of the land. */
    private fun part(i: Int): SheetReader.Part = if (i < parts.size) parts[i] else (laid ?: SheetReader.refuse(Refusal.Closed, "$land has no dress")).parts[i - parts.size]

    private fun bytes(i: Int, p: SheetReader.Part): ByteArray = if (i < parts.size) open().copyOfRange(store + p.at, store + p.at + p.size) else (laid ?: SheetReader.refuse(Refusal.Closed, "$land has no dress")).run { file.copyOfRange(store + p.at, store + p.at + p.size) }

    /** The dots of a picture that is read at one dot for [shrink]. */
    fun size(part: Int, shrink: Int = 1): Int = part(part).run { (width / shrink) * (height / shrink) }

    fun dots(part: Int, shrink: Int = 1): Dots {
        val p = part(part)
        val bytes = bytes(part, p)
        // Its own first bytes say how much room it wants. That is asked before anybody unpacks it.
        val told = SheetReader.size(bytes) ?: SheetReader.refuse(Refusal.Damaged, "part $part of $land is no picture")
        if (told != p.width to p.height) SheetReader.refuse(Refusal.Damaged, "part $part of $land has ${told.first} x ${told.second} dots, not ${p.width} x ${p.height}")
        val d = try {
            pictures.read(bytes, part, shrink)
        } catch (e: OutOfMemoryError) {
            SheetReader.refuse(Refusal.Big, "no room for part $part of $land")
        } ?: SheetReader.refuse(Refusal.Damaged, "part $part of $land cannot be read")
        if (shrink == 1 && (d.width != p.width || d.height != p.height) || d.width > p.width || d.height > p.height) SheetReader.refuse(Refusal.Damaged, "part $part of $land came out as ${d.width} x ${d.height}")
        return d
    }

    fun grey(part: Int): Grey = dots(part).grey()

    private fun flat(part: Int): ByteArray = parts[part].let { SheetReader.unpacked(open(), store + it.at, it.size, it.raw, "part $part of $land") }

    fun cuts(at: CutsAt): SheetCuts = SheetCuts.read(flat(at.head), flat(at.corners), "the cuts of $land")

    /** The land in one light, with the pieces that only this framing shows laid into it. */
    fun plate(part: Int, tall: Boolean, shrink: Int = 1): Dots {
        val on = dots(part, shrink)
        for (piece in table.pieces(part, tall)) lay(dots(piece.part, shrink), piece.at, on)
        return on
    }

    private fun lay(p: Dots, at: FloatArray, on: Dots) {
        // Where the piece begins and how many of its dots go to one of the land.
        val kx = on.width / width
        val ky = on.height / height
        val x0 = at[0] * kx
        val y0 = at[1] * ky
        val sx = p.width / (at[2] * kx)
        val sy = p.height / (at[3] * ky)
        val left = max(0, floor(x0).toInt())
        val right = min(on.width, floor(x0 + at[2] * kx + .999f).toInt())
        if (right <= left) return
        val from = Soft(p)
        val to = ByteArray((right - left) * 4)
        val dot = FloatArray(4)
        for (y in max(0, floor(y0).toInt()) until min(on.height, floor(y0 + at[3] * ky + .999f).toInt())) {
            val row = on.bytes.duplicate()
            row.position((y * on.width + left) * 4)
            row.get(to)
            for (x in left until right) {
                from.at((x + .5f - x0) * sx, (y + .5f - y0) * sy, dot)
                val a = dot[3] / 255f
                if (a <= 0f) continue
                val i = (x - left) * 4
                for (c in 0..2) to[i + c] = (dot[c] * a + (to[i + c].toInt() and 255) * (1 - a)).roundToInt().toByte()
            }
            row.position((y * on.width + left) * 4)
            row.put(to)
        }
    }

    /** Reads a picture softly, as the chip does: x and y in dots, a dot's middle at a half. Beyond its edge the last dot goes on. */
    class Soft(private val d: Dots) {
        private val b: ByteBuffer = d.bytes

        fun at(x: Float, y: Float, out: FloatArray) {
            val u = (x - .5f).coerceIn(0f, d.width - 1f)
            val v = (y - .5f).coerceIn(0f, d.height - 1f)
            val i = u.toInt()
            val j = v.toInt()
            val p = u - i
            val q = v - j
            val o = (j * d.width + i) * 4
            if (p < .002f && q < .002f) {
                for (c in 0..3) out[c] = (b.get(o + c).toInt() and 255).toFloat()
                return
            }
            val r = if (i + 1 < d.width) 4 else 0
            val s = if (j + 1 < d.height) d.width * 4 else 0
            for (c in 0..3) {
                val above = (b.get(o + c).toInt() and 255) * (1 - p) + (b.get(o + r + c).toInt() and 255) * p
                val below = (b.get(o + s + c).toInt() and 255) * (1 - p) + (b.get(o + s + r + c).toInt() and 255) * p
                out[c] = above * (1 - q) + below * q
            }
        }
    }

    /* ------------------------------------------------------------ letters */

    /** A small copy of a plate, three colours 0..1 for eight units of the land each way. */
    class Small(val width: Int, val height: Int, val colours: FloatArray)

    /** Kept. The proof lays those of the web press here. */
    val smalls = ConcurrentHashMap<Int, Small>()
    private val maps = ConcurrentHashMap<Int, Grey>()

    /** The last few: inks, the edge and the names at the top ask for the same hour one after the other. */
    @Volatile private var mixes: List<SheetMix> = emptyList()

    fun mix(hour: SheetHour, place: SheetPlace): SheetMix = robe.let { r -> mixes.find { it.place === place && it.told == hour && it.given === r } ?: SheetMix(table, hour, place, ::leaves, r).also { mixes = (listOf(it) + mixes).take(4) } }

    /** A map of steps at half a dot to a unit, always the nearest dot: whether a tree stands before the moon. */
    private fun leaves(part: Int): Grey {
        maps[part]?.let { return it }
        val d = grey(part)
        val w = width.toInt() / 2
        val h = height.toInt() / 2
        return Grey(w, h, ByteArray(w * h) { i -> d.bytes[((i / w + .5) * d.height / h).toInt() * d.width + ((i % w + .5) * d.width / w).toInt()] }).also { maps[part] = it }
    }

    override fun ready(state: SheetState, place: SheetPlace) {
        val m = mix(SheetHour.of(state), place)
        (m.weights.map { it.light.plate } + listOfNotNull(m.front?.light?.plate, m.open)).forEach(::small)
    }

    override fun warm(each: () -> Unit) {
        val l = table
        for (part in (l.lights.map { it.plate } + listOfNotNull(l.gustLand(false), l.gustLand(true), l.open(false), l.open(true))).distinct()) if (!smalls.containsKey(part)) {
            small(part)
            each()
        }
        if (l.heaven.moon != null) l.maps.forEach(::leaves)
    }

    /** Reads the plate if nobody has asked before: a few hundredths of a second, so for a worker. */
    fun small(part: Int): Small {
        smalls[part]?.let { return it }
        val d = dots(part, 4)
        val w = (width / 8).toInt()
        val h = (height / 8).toInt()
        val out = FloatArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) {
            val x0 = x * d.width / w
            val x1 = max(x0 + 1, (x + 1) * d.width / w)
            val y0 = y * d.height / h
            val y1 = max(y0 + 1, (y + 1) * d.height / h)
            for (c in 0..2) {
                var sum = 0
                for (v in y0 until y1) for (u in x0 until x1) sum += d.bytes.get((v * d.width + u) * 4 + c).toInt() and 255
                out[(y * w + x) * 3 + c] = sum / 255f / ((x1 - x0) * (y1 - y0))
            }
        }
        return Small(w, h, out).also { smalls[part] = it }
    }

    /** Every plate that the letters ask of is there; until then nobody may wait for one on the main thread. */
    private fun isRead(m: SheetMix, behind: Boolean): Boolean =
        (if (behind) listOf(checkNotNull(m.front).light.plate) else m.weights.map { it.light.plate } + listOfNotNull(m.open.takeIf { m.og > 0 })).all { smalls.containsKey(it) }

    /** What the strip of hours says of the sky, as long as the plates are not read; without that the height of the sun. */
    private fun guess(m: SheetMix, behind: Boolean): SheetInks {
        val sky = strip(if (behind) listOf(checkNotNull(m.front).let { SheetMix.Weight(it.light, 1.0, it.night) }) else m.weights)?.sky
        val ink = LETTERS[if (sky == null) (if (m.hour.sun < 0) 0 else 1) else lightness(DoubleArray(3) { c -> sky.map { (it shr (16 - 8 * c) and 255) / 255.0 }.average() }).let { l -> if ((l + .05) / (LIGHT[1] + .05) > (LIGHT[0] + .05) / (l + .05)) 1 else 0 }]
        return SheetInks(ink, ink, LETTERS[0])
    }

    /** The ink that stands off better at its worst: `inkFor` of press.js. The ink [before] stays until the other is a fifth better, so nothing flickers. */
    private fun ink(m: SheetMix, box: FloatArray, behind: Boolean, before: Int?): Int {
        val worst = contrasts(m, box, behind)
        val best = if (worst[1] > worst[0]) 1 else 0
        val was = LETTERS.indexOf(before ?: 0)
        return LETTERS[if (was >= 0 && was != best && worst[best] < worst[was] * 1.2) was else best]
    }

    /** How far the pale and the dark ink stand off at the worst of 40 places in a box, against the mixed ground, night and all. [behind]: the ground behind the edge of the storm. */
    fun contrasts(m: SheetMix, box: FloatArray, behind: Boolean): DoubleArray {
        val front = m.front
        val of = if (behind && front != null) listOf(SheetMix.Weight(front.light, 1.0, front.night)) else m.weights
        val og = if (behind) 0.0 else m.og
        // Whatever is mixed here: which picture, how much of it, how much night, and which.
        class Ground(val small: Small, val share: Double, val night: Double, val nk: FloatArray, val wash: FloatArray?)
        val grounds = of.map { Ground(small(it.light.plate), it.share * (1 - og), it.night, SheetMix.nk(it.light), it.light.wash) } +
            if (og > 0) listOf(Ground(small(checkNotNull(m.open)), og, m.weights[0].night, SheetMix.nk(m.weights[0].light), null)) else emptyList()
        val worst = doubleArrayOf(99.0, 99.0)
        for (j in 0 until 5) for (i in 0 until 8) {
            val x = box[0] + (box[2] - box[0]) * (i + .5f) / 8
            val y = box[1] + (box[3] - box[1]) * (j + .5f) / 5
            val c = DoubleArray(3)
            for (g in grounds) {
                val s = g.small
                val at = (min(s.height - 1, (SheetMix.fold(y) / 8).toInt()) * s.width + (x / 8).toInt().coerceIn(0, s.width - 1)) * 3
                val grey = s.colours[at] * .299 + s.colours[at + 1] * .587 + s.colours[at + 2] * .114
                for (e in 0..2) {
                    var p = s.colours[at + e].toDouble()
                    g.wash?.let { p += (grey * it[e] - p) * it[3] }
                    c[e] += g.share * (p * (1 - g.night) + p.pow(g.nk[3].toDouble()) * g.nk[e] * g.night)
                }
            }
            val light = lightness(c)
            for (k in 0..1) worst[k] = min(worst[k], (max(LIGHT[k], light) + .05) / (min(LIGHT[k], light) + .05))
        }
        return worst
    }

    private fun box(m: SheetMix, i: Int) = m.boxes()[i]

    override fun inks(state: SheetState, place: SheetPlace, before: SheetInks?): SheetInks = mix(SheetHour.of(state), place).let { if (isRead(it, false)) inks(it, false, before) else guess(it, false) }

    /** The same, but it reads what is missing, so for a worker; [before], the inks that stand there now, stay until the others are clearly better. */
    fun inks(hour: SheetHour, place: SheetPlace, before: SheetInks?): SheetInks = inks(mix(hour, place), false, before)

    /** The line at the foot is always pale. */
    private fun inks(m: SheetMix, behind: Boolean, before: SheetInks?) = SheetInks(ink(m, box(m, 0), behind, before?.small), ink(m, box(m, 1), behind, before?.number), LETTERS[0])

    override fun front(state: SheetState, place: SheetPlace, before: SheetInks?): SheetFront? = mix(SheetHour.of(state), place).let { m -> front(m) { if (isRead(m, true)) inks(m, true, before) else guess(m, true) } }

    /** The same, but it reads what is missing. */
    fun front(hour: SheetHour, place: SheetPlace, before: SheetInks?): SheetFront? = mix(hour, place).let { m -> front(m) { inks(m, true, before) } }

    private inline fun front(m: SheetMix, behind: () -> SheetInks): SheetFront? {
        if (m.front == null) return null
        // Only the number is parted, so the edge is looked for from its one side to its other.
        val b = box(m, 1)
        val room = 4 / m.place.z
        return SheetFront(behind(), m.isLeft) { y -> m.edgeAt(y.toDouble(), b[0] - room, b[2] + room).toFloat() }
    }

    override fun strip(state: SheetState): SheetStrip? {
        // Colours of the strip belong to the hour, not to a glass.
        val m = SheetMix(table, SheetHour.of(state), SheetPlace(tall.x, tall.foot - 752 / tall.z, 412 / tall.z, 752 / tall.z, emptyList(), tall.foot))
        val f = m.front
        return strip(m.weights.map { SheetMix.Weight(it.light, it.share * (1 - (f?.way ?: 0.0)), it.night) } + listOfNotNull(f?.let { SheetMix.Weight(it.light, it.way, it.night) }))
    }

    private fun strip(of: List<SheetMix.Weight>): SheetStrip? {
        val shares = of.filter { it.light.strip != null && it.share > 0 }
        val all = shares.sumOf { it.share }
        if (all <= 0) return null
        // A light without a night of its own goes through that of its plate, here too.
        fun mix(ink: (StripInks) -> IntArray): Int {
            var out = 255
            for (c in 0..2) out = out shl 8 or shares.sumOf { w ->
                val v = ink(checkNotNull(w.light.strip))[c] / 255.0
                val nk = SheetMix.nk(w.light)
                255 * (v * (1 - w.night) + v.pow(nk[3].toDouble()) * nk[c] * w.night) * w.share / all
            }.roundToInt().coerceIn(0, 255)
            return out
        }
        val rows = shares.maxOf { checkNotNull(it.light.strip).sky.size }
        return SheetStrip(mix { it.ground }, mix { it.far }, IntArray(rows) { r -> mix { it.sky[if (rows == 1) 0 else (r * (it.sky.size - 1f) / (rows - 1)).roundToInt()] } })
    }

    /* ------------------------------------------------------------ pictures */

    override fun still(state: SheetState, place: SheetPlace, width: Int, height: Int): Pixels = still(SheetHour.of(state), place, width, height)

    fun still(hour: SheetHour, place: SheetPlace, width: Int, height: Int): Pixels = SheetStill(this, mix(hour, place)).print(width, height)

    override fun press(mind: SheetMind, worker: Executor, wake: () -> Unit): ScenePress = press(mind, worker, null, wake)

    override fun press(mind: SheetMind, worker: Executor, programs: ProgramShelf?, wake: () -> Unit): ScenePress = SheetPress(this, { SheetHour.of(mind.state(it)) }, mind::place, worker, wake, programs)

    private companion object {
        /** Pale and dark. */
        val LETTERS = intArrayOf(0xfffaf3de.toInt(), 0xff3a342b.toInt())
        val LIGHT = DoubleArray(2) { k -> lightness(DoubleArray(3) { (LETTERS[k] shr (16 - 8 * it) and 255) / 255.0 }) }

        fun lightness(c: DoubleArray): Double {
            fun even(v: Double) = if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
            return .2126 * even(c[0]) + .7152 * even(c[1]) + .0722 * even(c[2])
        }
    }
}
