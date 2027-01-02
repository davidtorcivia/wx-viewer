package zone.disinfo.wx.sheet.press

import android.opengl.GLES30
import android.util.Log
import java.io.IOException
import java.util.concurrent.Executor
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.PressChip
import zone.disinfo.wx.print.ChipRefused

/** Something that a worker reads. What went wrong comes out of [take]. */
internal class Ask<T>(worker: Executor, wake: () -> Unit, read: () -> T) {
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

    fun take(): T = checkNotNull(got).getOrElse { throw if (it is IOException) it else ChipRefused("The sheets cannot be read: $it") }
}

/** How a picture of a pack lies on the chip. */
internal enum class Way {
    /** The land in one light, and the same at a quarter of its dots: it stands in while the finger runs ahead of the reading. */
    Plate, Half,
    /** With its alpha. */
    Sheet,
    /** Only its red, read softly. */
    Mask,
    /** The map of steps, read dot by dot. */
    Steps,
}

/** [tall] is said only of a plate that looks different there. */
internal data class Lying(val part: Int, val way: Way, val tall: Boolean = false)

/**
 * What of a pack lies on the chip. The press says what it needs now and what it may need soon, best first ([want]); this reads it a little at a time and lets go of the last of the list when room grows short.
 * It belongs to the thread of the glass; only the reading is done elsewhere.
 */
internal class SheetShelf(private val file: SheetFile, private val chip: PressChip, private val worker: Executor, private val wake: () -> Unit) {
    private val lies = HashMap<Lying, PressChip.Texture>()
    private val reading = LinkedHashMap<Lying, Ask<Dots>>()
    private var plan: List<Lying> = emptyList()
    private var needed = emptySet<Lying>()

    /** Bytes that the pictures may take. What is needed now is laid down in any case. */
    var room = 40_000_000L

    operator fun get(key: Lying): PressChip.Texture? = lies[key]

    fun plate(part: Int, tall: Boolean): PressChip.Texture? = lies[plateOf(part, tall)] ?: lies[plateOf(part, tall, Way.Half)]

    fun plateOf(part: Int, tall: Boolean, way: Way = Way.Plate) = Lying(part, way, tall && (file.table.pieces(part, true).isNotEmpty() || file.table.pieces(part, false).isNotEmpty()))

    private fun cost(key: Lying): Long = when (key.way) {
        Way.Plate, Way.Sheet -> file.size(key.part) * 4L
        Way.Half -> file.size(key.part, 2) * 4L
        Way.Mask, Way.Steps -> file.size(key.part).toLong()
    }

    fun cost(keys: Collection<Lying>): Long = keys.toSet().sumOf(::cost)

    /** [now] is needed for this picture, [soon] may be needed for one of the next, the likeliest first. */
    fun want(now: Set<Lying>, soon: List<Lying>) {
        needed = now
        var sum = now.sumOf(::cost)
        plan = now.toList() + soon.filter { it !in now }.distinct().filter { key -> (sum + cost(key) <= room).also { if (it) sum += cost(key) } }
        ask()
    }

    fun has(keys: Collection<Lying>): Boolean = keys.all { it in lies }

    /** Something of these is not among what was last said to be needed: it might be let go. */
    fun lacks(keys: Collection<Lying>): Boolean = !needed.containsAll(keys)

    private fun ask() {
        while (reading.size < READERS) {
            val next = plan.firstOrNull { it !in lies && it !in reading } ?: return
            // Whatever is needed now must not wait behind something that is not.
            reading[next] = Ask(worker, wake) { read(next) }
        }
    }

    private fun read(key: Lying): Dots = when (key.way) {
        Way.Plate -> file.plate(key.part, key.tall)
        Way.Half -> file.plate(key.part, key.tall, 2)
        else -> file.dots(key.part)
    }

    /** Lays down one picture that has been read, and asks for the next; what it was, or null if none was there. */
    fun work(): Lying? {
        val (key, ask) = reading.entries.firstOrNull { it.value.isThere }?.toPair() ?: return null.also { ask() }
        reading.remove(key)
        val dots = try {
            ask.take()
        } catch (e: PackRefused) {
            // A dress that is broken spoils no land, and none of it is asked for again.
            if (!file.isOfDress(key.part) || e.why == Refusal.Closed) throw e
            Log.w("SheetShelf", "The dress is taken off", e)
            file.undress(e)
            plan = plan.filterNot { file.isOfDress(it.part) }
            needed = needed.filterNotTo(HashSet()) { file.isOfDress(it.part) }
            return key
        }
        if (key in plan && key !in lies) {
            make(cost(key))
            lies[key] = lay(key, dots)
        }
        ask()
        return key
    }

    fun isNeeded(key: Lying) = key in needed || key.way == Way.Half && key.copy(way = Way.Plate) in needed

    /** Something that is read already waits to be laid down. */
    val isReady: Boolean get() = reading.values.any { it.isThere }

    /** Lets go of pictures until there is room for so many bytes more: first those that nobody has asked for, then the least likely. */
    private fun make(bytes: Long) {
        var sum = lies.keys.sumOf(::cost) + bytes
        if (sum <= room) return
        val places = plan.withIndex().associate { (i, key) -> key to i }
        for (key in lies.keys.filter { it !in needed }.sortedByDescending { places[it] ?: Int.MAX_VALUE }) {
            if (sum <= room) return
            sum -= cost(key)
            chip.free(checkNotNull(lies.remove(key)))
        }
    }

    /** Keeps no more than is needed now. */
    fun spare() {
        room = 0
        plan = needed.toList()
        make(0)
    }

    private fun lay(key: Lying, d: Dots): PressChip.Texture = when (key.way) {
        // Past the edge of the land it goes on, turned over.
        Way.Plate, Way.Half, Way.Sheet -> turned(chip.colours(d.width, d.height, d.bytes))
        Way.Mask -> chip.grey(d.width, d.height, d.grey().bytes, true, GLES30.GL_MIRRORED_REPEAT)
        Way.Steps -> chip.grey(d.width, d.height, d.grey().bytes, false)
    }

    /** [PressChip] leaves a texture that it has just made bound. */
    private fun turned(t: PressChip.Texture) = t.also {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_MIRRORED_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_MIRRORED_REPEAT)
    }

    private companion object {
        /** So many are read at once: each takes twice its size in memory meanwhile. */
        const val READERS = 2
    }
}

/** The cuts of a light on the chip: corners with their rims, leaves, the table of hangers, and the three grains. */
internal class SheetHung(private val chip: PressChip, val cuts: SheetCuts, tiles: List<ByteArray>) {
    private val one = IntArray(1)
    private val buffers = ArrayList<Int>()
    val corners: Int
    /** For each draw in leaves its own way of reading them, nought for the others. */
    val leaves: IntArray
    val hangers = cuts.head.let { chip.numbers(SheetCuts.ROW * 3, it.rows, it.table) }
    val grains = tiles.map { chip.grey(SheetGrain.SIDE, SheetGrain.SIDE, it, false, GLES30.GL_REPEAT) }
    /** Bytes that [PressChip] does not count. */
    val bytes = cuts.bytes

    init {
        corners = array {
            buffer(GLES30.GL_ARRAY_BUFFER, cuts.corners, cuts.corners.capacity())
            at(0, 2, GLES30.GL_SHORT, false, 8, 0)
            at(1, 1, GLES30.GL_UNSIGNED_SHORT, false, 8, 4)
            at(2, 2, GLES30.GL_UNSIGNED_BYTE, true, 8, 6)
            buffer(GLES30.GL_ARRAY_BUFFER, cuts.rims, cuts.rims.capacity())
            at(3, 4, GLES30.GL_BYTE, true, 4, 0)
            val t = PressChip.direct(cuts.triangles.size * 4).apply { asIntBuffer().put(cuts.triangles) }
            buffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, t, t.capacity())
        }
        val l = PressChip.floats(cuts.leaves)
        GLES30.glBindVertexArray(0)
        val leaf = buffer(GLES30.GL_ARRAY_BUFFER, l, cuts.leaves.size * 4)
        leaves = IntArray(cuts.draws.size) { i ->
            val d = cuts.draws[i]
            if (d.mode != SheetCuts.Mode.Leaf || d.count == 0) 0
            else array {
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, leaf)
                val from = d.from * 32
                at(0, 2, GLES30.GL_FLOAT, false, 32, from, 1)
                at(1, 4, GLES30.GL_FLOAT, false, 32, from + 8, 1)
                at(2, 1, GLES30.GL_FLOAT, false, 32, from + 24, 1)
                at(3, 1, GLES30.GL_FLOAT, false, 32, from + 28, 1)
            }
        }
        GLES30.glBindVertexArray(0)
    }

    private inline fun array(fill: () -> Unit): Int {
        GLES30.glGenVertexArrays(1, one, 0)
        val id = one[0]
        GLES30.glBindVertexArray(id)
        fill()
        return id
    }

    private fun buffer(kind: Int, data: java.nio.Buffer, size: Int): Int {
        GLES30.glGenBuffers(1, one, 0)
        val id = one[0]
        buffers += id
        GLES30.glBindBuffer(kind, id)
        GLES30.glBufferData(kind, size, data, GLES30.GL_STATIC_DRAW)
        return id
    }

    private fun at(place: Int, count: Int, type: Int, isShare: Boolean, step: Int, from: Int, every: Int = 0) {
        GLES30.glEnableVertexAttribArray(place)
        GLES30.glVertexAttribPointer(place, count, type, isShare, step, from)
        GLES30.glVertexAttribDivisor(place, every)
    }

    fun free() {
        GLES30.glBindVertexArray(0)
        val arrays = (leaves.filter { it != 0 } + corners).toIntArray()
        GLES30.glDeleteVertexArrays(arrays.size, arrays, 0)
        GLES30.glDeleteBuffers(buffers.size, buffers.toIntArray(), 0)
        chip.free(hangers)
        grains.forEach(chip::free)
    }
}
