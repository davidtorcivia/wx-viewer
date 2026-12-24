package zone.disinfo.wx.print

import android.graphics.Bitmap
import android.opengl.GLES30
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the wood of the river comes from. Called on a worker thread. */
internal interface LiveBlocks {
    /** The picture of this name, unscaled; null if the cutting has none. */
    fun picture(name: String): Bitmap?
    fun tiles(): Tiles
    fun cutter(): Cutter
}

/**
 * Work in small pieces, one after the other: [worker] makes a piece ready, then [wake] is called, and the next [work]
 * finishes it on the thread that everything else here belongs to.
 */
internal class Making(private val worker: Executor, private val wake: () -> Unit) {
    private class Piece(val ready: () -> Any?, val lay: (Any?) -> Unit)

    private val pieces = ArrayDeque<Piece>()
    @Volatile private var waiting: Result<Any?>? = null
    private var asked = false

    /** The worker begins at once if it has nothing else to do. Nobody may come by again before something has been made. */
    fun add(ready: () -> Any?, lay: (Any?) -> Unit) {
        pieces += Piece(ready, lay)
        ask()
    }

    /** Finishes the piece that is ready. False if there is none. */
    fun work(): Boolean {
        val done = waiting ?: return false
        waiting = null
        asked = false
        pieces.removeFirst().lay(done.getOrElse { throw ChipRefused("The wood cannot be read: $it") })
        ask()
        return true
    }

    private fun ask() {
        if (asked) return
        val next = pieces.firstOrNull() ?: return
        asked = true
        worker.execute {
            waiting = try {
                Result.success(next.ready())
            } catch (e: Exception) {
                Result.failure(e)
            } catch (e: OutOfMemoryError) {
                Result.failure(e)
            }
            wake()
        }
    }
}

/**
 * Which of the two cuttings lie on the press: 0 is the calm day and 1 the storm, which lasts until the hour [swap]. Both
 * are needed from [turn] hours before it until [turn] hours after it. The making and the throwing away is up to [lay],
 * which ends with [isLaid], and [drop].
 */
internal class Cuttings(private val swap: Float, private val turn: Float, private val lay: (Int) -> Unit, private val drop: (Int) -> Unit) {
    private val coming = BooleanArray(2)
    private val lies = BooleanArray(2)
    private var from = 0f
    private var tight = false

    /** Whether the picture of the hour that is turned to shows cutting [k]. */
    fun needs(k: Int): Boolean = abs(from) < turn || (k == 1) == from < 0

    /** Orders what this hour needs, and what it soon will, and throws away what is far. */
    fun turnTo(hour: Float) {
        from = hour - swap
        // What is seen comes first.
        val seen = if (from < 0) 1 else 0
        order(seen)
        order(1 - seen)
        clear()
    }

    private fun order(k: Int) {
        if (lies[k] || coming[k] || !needs(k) && (tight || abs(from) >= NEAR)) return
        coming[k] = true
        lay(k)
    }

    fun isLaid(k: Int) {
        coming[k] = false
        lies[k] = true
        clear()
    }

    /** From now on only what is seen may lie here, and the rest goes at once: perhaps no other picture is printed for long. */
    fun spare() {
        tight = true
        clear()
    }

    private fun clear() {
        for (k in 0..1) if (lies[k] && !needs(k) && (tight || abs(from) > FAR)) {
            lies[k] = false
            drop(k)
        }
    }

    private companion object {
        const val NEAR = 5f
        const val FAR = 6.5f
    }
}

/**
 * The living river: prints the packed wood blocks with the inks of an hour, a whole picture in one draw. The programs
 * are in [LiveShaders], the inks in [LightScript], what a frame is told in [Forme].
 *
 * The storm and the calm day are two cuttings of one drawing. Only the one that is wanted lies on the press; the other
 * one comes when the hour of the change is near and goes when it is far, because each takes about 75 MB of the chip.
 * They are made in many small pieces, so that a swipe goes on meanwhile: [work] does one at a time, and whenever a
 * worker has the next one ready it calls [wake].
 *
 * One object belongs to one thread and to the context that is current there. Losing the context takes everything with it.
 */
internal class LivePress(
    file: RiverFile,
    private val blocks: LiveBlocks,
    worker: Executor,
    wake: () -> Unit,
) : ScenePress {
    private val script = LightScript(file)
    private val woods = arrayOf(LiveWood(file, false), LiveWood(file, true))
    private val strokes = file.row("rain")

    private class Program(val id: Int, val units: List<String>) {
        private val places = HashMap<String, Int>()
        fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    }

    private class Texture(val id: Int, val w: Int, val h: Int, val target: Int = GLES30.GL_TEXTURE_2D)

    /** One cutting on the press. Every texture in it is one it owns alone. */
    private class Laid(val wood: LiveWood) {
        lateinit var cover: List<Texture>
        lateinit var back: Texture
        lateinit var backInk: Texture
        lateinit var front: Texture
        lateinit var frontInk: Texture
        /** The place with its people, whose ink it is, and where they stand. */
        lateinit var peopled: Texture
        lateinit var peopledInk: Texture
        lateinit var people: Texture
        lateinit var grain: Texture
        lateinit var paper: Texture
        lateinit var maps: Texture
        lateinit var figures: Texture
        /** The strip that has a second cut, as it was cut first and second, for every texture in [turned]. */
        lateinit var turned: List<Texture>
        lateinit var strips: List<List<Texture>>
        var second = false
        /** Pose, x, y and way of everybody who is printed now, and how many; below 0 the place itself is not yet. */
        val stand = IntArray(Light.MAX_FIGURES * 4)
        var standing = -1

        val owned = ArrayList<Texture>()
        /** Needed only while it is made. */
        val spare = HashMap<String, Texture>()
    }

    private val making = Making(worker, wake)
    private val programs = HashMap<String, Program>()
    private val shared = HashMap<String, Texture>()
    private val laid = arrayOfNulls<Laid>(2)
    private val bench = Cuttings(script.swap, TURN, ::lay, ::drop)
    private var frames = IntArray(0)
    private var array = 0
    private var plain = 0
    private lateinit var nothing: Texture
    private var transfer: ByteBuffer? = null

    private val here = script.light()
    private val there = script.light()
    private val forme = Forme(script)
    private val inks: FloatBuffer = direct(forme.palette.size * 4).asFloatBuffer()
    private var rain: Texture? = null
    private val fallen = FloatArray(5)
    private val people = People(script)

    /* ---------------------------------------------------------------- every frame */

    override fun print(hour: Float, step: Int, width: Int, height: Int) = print(hour, step, width, height, 0)

    /**
     * Prints the picture of [hour] into the frame buffer [target]. [step] counts the steps of reeds, water, smoke and
     * rain; below 0 they stand still. False if the wood for this hour is not on the press yet: then nothing is drawn.
     */
    fun print(hour: Float, step: Int, width: Int, height: Int, target: Int): Boolean {
        val from = hour - script.swap
        val turning = abs(from) < TURN
        bench.turnTo(hour)
        val a = if (bench.needs(1)) laid[1] else laid[0]
        val b = if (bench.needs(0)) laid[0] else laid[1]
        if (a == null || b == null) return false
        script.at(if (turning) minOf(hour, script.swap - .001f) else hour, here)
        fall(here, step, width, height)
        if (turning) {
            // The other cutting is never faded in: it comes in behind a slanted, ragged front, like the rain.
            script.at(maxOf(hour, script.swap), there)
            val t = (from + TURN) / (2 * TURN)
            frame(here, a, step, width, height, target, -1f, t)
            frame(there, b, step, width, height, target, 1f, t)
        } else frame(here, a, step, width, height, target, 0f, 0f)
        return true
    }

    private fun frame(light: Light, on: Laid, step: Int, width: Int, height: Int, target: Int, side: Float, turn: Float) {
        forme.fill(light, on.wood, step)
        turnStrip(on, forme.second)
        people(light, on, step)
        GLES30.glBindVertexArray(plain)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target)
        GLES30.glViewport(0, 0, width, height)
        val p = use("FRAME")
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        val palette = shared.getValue("pal")
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, palette.id)
        inks.clear()
        inks.put(forme.palette).flip()
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, palette.w, palette.h, GLES30.GL_RGBA, GLES30.GL_FLOAT, inks)
        bind(p, 0, on.cover[0]); bind(p, 1, on.cover[1]); bind(p, 2, on.cover[2])
        bind(p, 3, on.peopled); bind(p, 4, on.peopledInk); bind(p, 5, on.front); bind(p, 6, on.frontInk)
        bind(p, 7, on.grain); bind(p, 8, on.paper); bind(p, 9, on.maps)
        bind(p, 10, shared.getValue("smoke")); bind(p, 11, rain ?: nothing); bind(p, 12, palette)
        bind(p, 13, shared.getValue("tS")); bind(p, 14, on.people); bind(p, 15, shared.getValue("clouds"))

        // The sheet is 412 dp wide; a longer page gets more sky over the hills, a shorter one loses some.
        val tall = (412f * height / width).let { if (abs(it - 892) < .5f) 892f else it }
        GLES30.glUniform4f(p.at("fit"), tall - 892, 1e5f, 738f, 1f)
        GLES30.glUniform1f(p.at("fith"), tall)
        GLES30.glUniform2f(p.at("size"), width.toFloat(), height.toFloat())
        GLES30.glUniform2f(p.at("px"), 412f / width, tall / height)
        GLES30.glUniform4f(p.at("curt"), side, turn, here.slant, 0f)
        GLES30.glUniform3fv(p.at("paper"), 1, forme.paper, 0)
        GLES30.glUniform3fv(p.at("tint"), 1, on.wood.tint, 0)
        GLES30.glUniform4fv(p.at("nk"), 10, on.wood.streakiness, 0)
        GLES30.glUniform1i(p.at("slope"), if (light.storm) 1 else 0)
        four(p, "sunp", forme.sun); four(p, "moonp", forme.moon); four(p, "sky2", forme.sky); four(p, "glt", forme.glint)
        four(p, "wnd", forme.wind); four(p, "smk", forme.smoke); four(p, "misc", forme.misc); four(p, "misc2", forme.misc2)
        four(p, "hill", forme.hill); four(p, "foot", forme.foot); four(p, "nearw", forme.near)
        GLES30.glUniform4fv(p.at("mst"), 3, forme.mist, 0)
        GLES30.glUniform1i(p.at("nb"), forme.bars)
        GLES30.glUniform4fv(p.at("bars"), 8, forme.bar, 0)
        GLES30.glUniform4fv(p.at("bars2"), 8, forme.bar2, 0)
        GLES30.glUniform1i(p.at("nc"), forme.clouds)
        GLES30.glUniform4fv(p.at("cw"), 3, forme.cloudAt, 0)
        GLES30.glUniform4fv(p.at("cv"), 3, forme.cloudCut, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun four(p: Program, name: String, v: FloatArray) = GLES30.glUniform4fv(p.at(name), 1, v, 0)

    /** Draws the strokes of the rain, unless they stand as they did. */
    private fun fall(light: Light, step: Int, width: Int, height: Int) {
        if (light.rain <= .01f) return
        var to = rain
        if (to == null || to.w != width || to.h != height) {
            to?.let(::delete)
            to = target(width, height, true).also { rain = it }
            fallen.fill(Float.NaN)
        }
        val white = light.v[whiteAt]
        val from = light.v[fromAt]
        val time = if (step < 0) 0f else step + 1f
        if (fallen[0] == light.slant && fallen[1] == time && fallen[2] == light.rain && fallen[3] == white && fallen[4] == from) return
        fallen[0] = light.slant; fallen[1] = time; fallen[2] = light.rain; fallen[3] = white; fallen[4] = from
        aim(to)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val p = use("RAIN")
        GLES30.glUniform4f(p.at("u"), light.slant, time, light.rain, 1 + .25f * maxOf(0f, light.rain - .8f))
        GLES30.glUniform2f(p.at("v"), width / 412f, 0f)
        GLES30.glUniform1f(p.at("u2"), white)
        GLES30.glUniform1f(p.at("u3"), from)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(GLES30.GL_MAX)
        GLES30.glBindVertexArray(array)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 20, strokes.size / STROKE)
        GLES30.glBindVertexArray(plain)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private val whiteAt = script.column("rain.white")
    private val fromAt = script.column("rain.from")

    /** Prints everybody into the place, if somebody has moved. Only where somebody was or is now is it printed again. */
    private fun people(light: Light, on: Laid, step: Int) {
        val wood = on.wood
        people.fill(light, wood, step)
        val n = people.count
        val stand = people.stand
        var same = n == on.standing
        for (i in 0 until n * 4) same = same && stand[i] == on.stand[i]
        if (same) return
        val p = use("FIGURES")
        aim(on.peopled, on.peopledInk, on.people)
        bind(p, 0, on.back); bind(p, 1, on.backInk); bind(p, 2, on.figures); bind(p, 3, shared.getValue("fig_id")); bind(p, 4, shared.getValue("fig_shape"))
        if (on.standing < 0) nobody(p) else {
            GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
            for (i in 0 until on.standing) {
                place(wood, on.stand, i)
                nobody(p)
            }
        }
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        for (i in 0 until n) {
            val pose = stand[i * 4]
            val way = stand[i * 4 + 3]
            place(wood, stand, i)
            GLES30.glUniform4i(p.at("q"), stand[i * 4 + 1], stand[i * 4 + 2], wood.sheetX(pose), wood.sheetY(pose))
            GLES30.glUniform4i(p.at("z"), wood.width(pose), way and 1, wood.height(pose), way shr 1)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        stand.copyInto(on.stand)
        on.standing = n
    }

    private fun place(wood: LiveWood, stand: IntArray, i: Int) =
        GLES30.glScissor(stand[i * 4 + 1], stand[i * 4 + 2], wood.width(stand[i * 4]), wood.height(stand[i * 4]))

    private fun nobody(p: Program) {
        GLES30.glUniform4i(p.at("q"), 0, 0, 0, 0)
        GLES30.glUniform4i(p.at("z"), 0, 0, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun turnStrip(on: Laid, second: Boolean) {
        if (on.second == second) return
        val from = on.strips[if (second) 1 else 0]
        for (i in from.indices) copy(from[i], 0, on.turned[i], on.wood.stripTop, on.wood.stripHeight)
        on.second = second
        on.standing = -1
    }

    private fun copy(from: Texture, fromRow: Int, to: Texture, toRow: Int, rows: Int) {
        aim(from)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, to.id)
        GLES30.glCopyTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, toRow, 0, fromRow, from.w, rows)
    }

    /* ---------------------------------------------------------------- what lies on the press */

    /** The phone is short of memory: what the picture on the screen does not need goes now, and only that lies here from now on. */
    override fun spare() {
        bench.spare()
        // Nothing may be printed for a long time, and what is not sent to the chip frees nothing.
        GLES30.glFlush()
    }

    /** How many cuttings lie on the press. */
    private val lying: Int get() = laid.count { it != null }

    private fun drop(k: Int) {
        laid[k]?.owned?.forEach(::delete)
        laid[k] = null
    }

    /** Lays down one piece that the worker has made ready and asks for the next. True if a cutting is ready that was not. */
    override fun work(): Boolean {
        val had = lying
        if (making.work()) check("making")
        return lying > had
    }

    private fun piece(ready: () -> Any? = { null }, lay: (Any?) -> Unit) = making.add(ready, lay)

    /** Reads a picture on the worker and hands its texture to [use]. */
    private fun picture(name: String, smooth: Boolean = false, use: (Texture) -> Unit) = piece({ blocks.picture(name)?.let(::bytes) }) { got ->
        @Suppress("UNCHECKED_CAST")
        val p = got as Triple<Int, Int, ByteBuffer>?
        use(if (p == null) nothing else texture(p.first, p.second, GLES30.GL_RGBA8, p.third, smooth))
    }

    /** The bytes of a picture in one piece of memory that every picture uses in turn. */
    private fun bytes(b: Bitmap): Triple<Int, Int, ByteBuffer> {
        val size = b.rowBytes * b.height
        kotlin.check(b.rowBytes == b.width * 4) { "${b.config} is not 4 bytes a dot" }
        val to = transfer?.takeIf { it.capacity() >= size } ?: direct(maxOf(size, LiveWood.WIDTH * LiveWood.HEIGHT * 4)).also { transfer = it }
        to.clear()
        b.copyPixelsToBuffer(to)
        to.flip()
        return Triple(b.width, b.height, to).also { b.recycle() }
    }

    /** Programs, tiles and what both cuttings share. */
    override fun open() {
        fun limit(what: Int) = IntArray(1).also { GLES30.glGetIntegerv(what, it, 0) }[0]
        if (limit(GLES30.GL_MAX_TEXTURE_IMAGE_UNITS) < 16) throw ChipRefused("No 16 texture units")
        if (limit(GLES30.GL_MAX_TEXTURE_SIZE) < 4096) throw ChipRefused("No textures of 4096")
        frames = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }
        val arrays = IntArray(2).also { GLES30.glGenVertexArrays(2, it, 0) }
        plain = arrays[0]
        array = arrays[1]
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glDisable(GLES30.GL_DITHER)
        nothing = texture(1, 1, GLES30.GL_RGBA8, direct(4), false)
        shared["pal"] = texture(Forme.WIDTH, Forme.HEIGHT, GLES30.GL_RGBA32F, null, false)
        shower()
        GLES30.glBindVertexArray(plain)
        for ((name, text) in listOf(
            "FRAME" to LiveShaders.FRAME, "COVER" to LiveShaders.COVER, "GRAIN" to LiveShaders.GRAIN, "NUMBERS" to LiveShaders.NUMBERS,
            "TONE" to LiveShaders.TONE, "PAPER" to LiveShaders.PAPER, "MAPS" to LiveShaders.MAPS, "FIGURES" to LiveShaders.FIGURES,
        )) piece { program(name, LiveShaders.VERTEX, text) }
        piece { program("RAIN", LiveShaders.RAIN, LiveShaders.RAIN_INK) }
        piece({ tiles() }) { got ->
            @Suppress("UNCHECKED_CAST")
            for ((name, size, bytes) in got as List<Triple<String, Pair<Int, Int>, ByteBuffer>>)
                shared[name] = texture(size.first, size.second, GLES30.GL_R8, bytes, true, GLES30.GL_REPEAT)
        }
        picture("smoke", true) { shared["smoke"] = it }
        picture("clouds", true) { shared["clouds"] = it }
        for (name in listOf("fig_load", "fig_id", "fig_shape")) picture(name) { shared[name] = it }
        check("open")
    }

    private fun tiles(): List<Triple<String, Pair<Int, Int>, ByteBuffer>> {
        val t = blocks.tiles()
        fun noise(a: FloatArray) = direct(a.size).also { b -> for (x in a) b.put((x * 31.875f + 128).roundToInt().coerceIn(0, 255).toByte()); b.flip() }
        fun ink(a: FloatArray) = direct(a.size).also { b -> for (x in a) b.put((x * 255).roundToInt().coerceIn(0, 255).toByte()); b.flip() }
        val n = 512 to 512
        return listOf(
            Triple("tS", 512 to 4096, noise(t.streak)), Triple("tK", n, noise(t.fleck)), Triple("tF", n, noise(t.teeth)), Triple("tQ", n, noise(t.felt)),
            Triple("tB", n, noise(t.arcs)), Triple("tD", 1024 to 1024, ink(t.breaks)), Triple("tG", n, ink(t.pricks)),
        )
    }

    /** Every stroke of the rain has a rank, so that less rain is fewer strokes, not paler ones. */
    private fun shower() {
        val id = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
        GLES30.glBindVertexArray(array)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, id)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, strokes.size * 4, floats(strokes), GLES30.GL_STATIC_DRAW)
        for (i in 0..1) {
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, 4, GLES30.GL_FLOAT, false, STROKE * 4, i * 16)
            GLES30.glVertexAttribDivisor(i, 1)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /** Orders the making of one cutting. Its pictures are read one at a time and go as soon as they have been used. */
    private fun lay(k: Int) {
        val wood = woods[k]
        val name = wood.name
        val w = LiveWood.WIDTH
        val h = LiveWood.HEIGHT
        val on = Laid(wood)
        val spare = on.spare
        fun own(t: Texture) = t.also { on.owned += it }
        fun full() = own(target(w, h, true))
        fun numbers() = own(target(w, h, false))
        fun read(vararg names: String) = names.forEach { n -> picture("${name}_$n") { spare[n] = it } }
        fun gone(vararg names: String) = names.forEach { n -> spare.remove(n)?.let { if (it !== nothing) delete(it) } }

        /** The grain of a block sheet, or the ink numbers of one, from row [top] on. */
        fun grain(load: String, id: String, third: String, front: Boolean, top: Int, to: Texture) = draw("GRAIN", listOf(to), {
            GLES30.glUniform2f(it.at("px"), 412f / w, 892f / h)
            GLES30.glUniform2i(it.at("off"), 0, top)
            GLES30.glUniform1i(it.at("front"), if (front) 1 else 0)
        }) { n ->
            when (n) {
                "iL" -> spare.getValue(load)
                "iI" -> spare.getValue(id)
                "iT" -> spare.getValue(third)
                "iU" -> spare.getValue(third + "_id")
                else -> spare[n] ?: shared.getValue(n)
            }
        }
        fun numbers(id: String, third: String, front: Boolean, to: Texture) =
            draw("NUMBERS", listOf(to), { GLES30.glUniform1i(it.at("front"), if (front) 1 else 0) }) { spare.getValue(if (it == "iI") id else third + "_id") }

        piece({ wood.lattice() }) {
            spare["lat"] = lattice(wood, it as FloatArray)
            spare["tab"] = texture(LiveWood.PLANK_COLUMNS, LiveWood.PLANK_ROWS, GLES30.GL_RGBA32F, floats(wood.planks), false)
        }
        read("a", "b", "c")
        piece {
            on.grain = own(target(w, h, true))
            draw("TONE", listOf(on.grain), { p ->
                GLES30.glUniform2f(p.at("px"), 412f / w, 892f / h)
                GLES30.glUniform4fv(p.at("rg"), 10, wood.wipePlanks, 0)
                GLES30.glUniform4fv(p.at("rh"), 10, wood.wipeHairs, 0)
                GLES30.glUniform4fv(p.at("rs"), 10, wood.wipeStreaks, 0)
            }) { n -> if (n[0] == 'i') spare.getValue(n[1].lowercase()) else spare[n] ?: shared.getValue(n) }
        }
        read("d")
        piece {
            on.cover = List(3) { full() }
            draw("COVER", on.cover) { spare.getValue(it[1].lowercase()) }
            gone("a", "b", "c", "d")
        }
        read("third", "third_id")
        for (front in listOf(false, true)) {
            val sheet = if (front) "R" else "W"
            read("${sheet}_load", "${sheet}_id")
            piece {
                val load = full()
                val ink = numbers()
                grain("${sheet}_load", "${sheet}_id", "third", front, 0, load)
                numbers("${sheet}_id", "third", front, ink)
                if (front) { on.front = load; on.frontInk = ink } else { on.back = load; on.backInk = ink }
                gone("${sheet}_load", "${sheet}_id")
            }
        }
        // The second cut of the strip: only the sheets it is on. The storm changes its hills, the calm day its pines.
        val top = wood.stripTop
        val rows = wood.stripHeight
        read("v_a", "v_b", "v_c", "v_d", "v_W_load", "v_W_id", "v_third", "v_third_id")
        piece {
            gone("third", "third_id")
            val covers = if (wood.storm) on.cover.take(1) else on.cover
            on.turned = covers + on.back + on.backInk
            val first = on.turned.map { from -> own(target(w, rows, false)).also { copy(from, top, it, 0, rows) } }
            val cover = List(3) { target(w, rows, false) }
            draw("COVER", cover) { spare.getValue("v_" + it[1].lowercase()) }
            val load = own(target(w, rows, false))
            val ink = own(target(w, rows, false))
            grain("v_W_load", "v_W_id", "v_third", false, top, load)
            numbers("v_W_id", "v_third", false, ink)
            cover.forEachIndexed { i, t -> if (i < covers.size) own(t) else delete(t) }
            on.strips = listOf(first, cover.take(covers.size) + load + ink)
            gone("v_a", "v_b", "v_c", "v_d", "v_W_load", "v_W_id", "v_third", "v_third_id")
        }
        piece {
            val sheet = shared.getValue("fig_load")
            on.figures = own(target(sheet.w, sheet.h, false))
            draw("GRAIN", listOf(on.figures), {
                GLES30.glUniform2f(it.at("px"), 412f / w, 892f / h)
                GLES30.glUniform2i(it.at("off"), 0, 0)
                GLES30.glUniform1i(it.at("front"), 0)
            }) { n ->
                when (n) {
                    "iL" -> sheet
                    "iI" -> shared.getValue("fig_id")
                    "iT", "iU" -> nothing
                    else -> spare[n] ?: shared.getValue(n)
                }
            }
            on.peopled = full()
            on.peopledInk = numbers()
            on.people = own(texture(w, h, GLES30.GL_R8, null, true))
        }
        val s = LiveWood.HAIR_SCALE
        piece({ blocks.cutter().use { c -> ByteArray(412 * s * 892 * s).also { c.cut(wood.hairs(), s.toFloat(), 0, 0, 412 * s, 892 * s, it) } } }) {
            val hairs = texture(412 * s, 892 * s, GLES30.GL_R8, direct((it as ByteArray).size).apply { put(it).flip() }, true)
            on.paper = full()
            draw("PAPER", listOf(on.paper), { p -> GLES30.glUniform2f(p.at("px"), 412f / w, 892f / h) }) { n -> if (n == "iH") hairs else spare[n] ?: shared.getValue(n) }
            delete(hairs)
        }
        read("m")
        picture("cloud") { cloud ->
            on.maps = own(target(412, 892, true))
            draw("MAPS", listOf(on.maps)) { if (it == "a") cloud else spare.getValue("m") }
            delete(cloud)
            gone("m", "lat", "tab")
            transfer = null
            laid[k] = on
            bench.isLaid(k)
        }
    }

    private fun lattice(wood: LiveWood, data: FloatArray): Texture {
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        val kind = GLES30.GL_TEXTURE_2D_ARRAY
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(kind, id)
        GLES30.glTexImage3D(kind, 0, GLES30.GL_RGBA16F, LiveWood.LATTICE_WIDTH, LiveWood.LATTICE_HEIGHT, wood.latticeLayers, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, floats(data))
        look(kind, true, GLES30.GL_MIRRORED_REPEAT)
        return Texture(id, LiveWood.LATTICE_WIDTH, LiveWood.LATTICE_HEIGHT, kind)
    }

    /* ---------------------------------------------------------------- small tools */

    private fun direct(size: Int) = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())

    private fun floats(a: FloatArray): FloatBuffer = direct(a.size * 4).asFloatBuffer().apply { put(a).flip() }

    private fun texture(w: Int, h: Int, inside: Int, data: Buffer?, smooth: Boolean, wrap: Int = GLES30.GL_CLAMP_TO_EDGE): Texture {
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        val format = if (inside == GLES30.GL_R8) GLES30.GL_RED else GLES30.GL_RGBA
        val type = if (inside == GLES30.GL_RGBA32F) GLES30.GL_FLOAT else GLES30.GL_UNSIGNED_BYTE
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, inside, w, h, 0, format, type, data)
        look(GLES30.GL_TEXTURE_2D, smooth, wrap)
        return Texture(id, w, h)
    }

    private fun look(kind: Int, smooth: Boolean, wrap: Int) {
        val filter = if (smooth) GLES30.GL_LINEAR else GLES30.GL_NEAREST
        GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_WRAP_T, wrap)
    }

    private fun target(w: Int, h: Int, smooth: Boolean) = texture(w, h, GLES30.GL_RGBA8, null, smooth)

    private val one = IntArray(1)

    private fun delete(t: Texture) {
        one[0] = t.id
        GLES30.glDeleteTextures(1, one, 0)
    }

    private fun aim(first: Texture, second: Texture? = null, third: Texture? = null) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frames[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, first.id, 0)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT1, GLES30.GL_TEXTURE_2D, second?.id ?: 0, 0)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT2, GLES30.GL_TEXTURE_2D, third?.id ?: 0, 0)
        GLES30.glDrawBuffers(if (third != null) 3 else if (second != null) 2 else 1, OUTPUTS, 0)
        GLES30.glViewport(0, 0, first.w, first.h)
    }

    private fun program(name: String, vertex: String, fragment: String) {
        val id = GLES30.glCreateProgram()
        for ((kind, text) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val shader = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(shader, text)
            GLES30.glCompileShader(shader)
            if (IntArray(1).also { GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, it, 0) }[0] == 0) throw ChipRefused("$name does not compile: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glAttachShader(id, shader)
            GLES30.glDeleteShader(shader)
        }
        GLES30.glLinkProgram(id)
        if (IntArray(1).also { GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, it, 0) }[0] == 0) throw ChipRefused("$name does not link: ${GLES30.glGetProgramInfoLog(id)}")
        val units = samplers(fragment)
        val p = Program(id, units)
        GLES30.glUseProgram(id)
        units.forEachIndexed { i, sampler -> GLES30.glUniform1i(p.at(sampler), i) }
        programs[name] = p
    }

    private fun use(name: String) = programs.getValue(name).also { GLES30.glUseProgram(it.id) }

    /** Textures are bound by their place in [Program.units]. */
    private fun bind(p: Program, unit: Int, t: Texture) {
        kotlin.check(unit < p.units.size)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(t.target, t.id)
    }

    private inline fun draw(name: String, to: List<Texture>, set: (Program) -> Unit = {}, texture: (String) -> Texture) {
        val p = use(name)
        aim(to[0], to.getOrNull(1), to.getOrNull(2))
        p.units.forEachIndexed { i, sampler -> bind(p, i, texture(sampler)) }
        set(p)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun check(what: String) {
        val e = GLES30.glGetError()
        if (e != GLES30.GL_NO_ERROR) throw ChipRefused("$what: GL error 0x${Integer.toHexString(e)}")
    }

    companion object {
        /** The other cutting comes in from this long before the change until this long after it, in hours. */
        const val TURN = .35f
        /** Numbers of one stroke of rain. */
        private const val STROKE = 8
        private val OUTPUTS = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1, GLES30.GL_COLOR_ATTACHMENT2)

        /** The samplers of a program, in the order they are declared: that is the unit each one reads. */
        fun samplers(text: String): List<String> =
            Regex("""uniform sampler2D(?:Array)? ([^;]+);""").findAll(text).flatMap { it.groupValues[1].split(',') }.map { it.trim() }.toList()
    }
}
