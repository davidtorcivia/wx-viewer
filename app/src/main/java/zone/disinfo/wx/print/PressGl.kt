package zone.disinfo.wx.print

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * The press on the graphics chip, in an off-screen context of its own. The programs are in [PressShaders]; the look is
 * that of [PressCpu], which prints instead whenever [open] or [print] gives up.
 *
 * One object belongs to one thread: open, print and close it there.
 */
internal class PressGl private constructor(
    private val display: EGLDisplay,
    private val context: EGLContext,
    private val surface: EGLSurface,
    private val cutters: () -> Cutter,
    private val pool: ExecutorService?,
) : AutoCloseable {
    /** Milliseconds by stage of the last [print]. Only true to life when [measure] made the chip finish each stage. */
    val times = LinkedHashMap<String, Double>()
    var measure = false
    val renderer: String get() = GLES30.glGetString(GLES30.GL_RENDERER) + ", " + GLES30.glGetString(GLES30.GL_VERSION)

    private val programs = HashMap<String, Program>()
    private val tiles = HashMap<String, Int>()
    private val spare = ThreadLocal.withInitial(cutters)
    private var program: Program? = null
    private var unit = 0

    private class Program(val id: Int) {
        private val places = HashMap<String, Int>()
        fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    }

    /** The part of the page a target shows, in page pixels. */
    private class Window(val x: Int, val y: Int, val w: Int, val h: Int, val scale: Float, val pageW: Int, val pageH: Int)

    private class Upload(val x: Int, val y: Int, val w: Int, val h: Int, val data: ByteArray, var texture: Int = 0)

    private class Box(var x0: Int, var y0: Int, var x1: Int, var y1: Int)

    private class Failure(message: String) : RuntimeException(message)

    /**
     * Blocking. Returns the pixels, as red, green, blue, opaque bytes from the top row down, of the part of the page
     * that begins at pixel ([left], [top]); null if the chip could not do it, and then this object must be closed.
     * At most [area] pixels are worked on at once; each takes about 100 bytes of graphics memory.
     */
    fun print(plates: Plates, scale: Float, left: Int, top: Int, width: Int, height: Int, area: Int = 700_000): ByteBuffer? = try {
        times.clear()
        val job = Job(plates, scale)
        val out = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        val pageW = (plates.sheet.width * scale).roundToInt()
        val pageH = (plates.sheet.height * scale).roundToInt()
        val pad = PressCpu.margin(plates.sheet, scale)
        val x0 = max(0, left - pad)
        val w = min(pageW, left + width + pad) - x0
        val rows = max(64, min(area / w, limit) - 2 * pad)
        for (y in 0 until height step rows) {
            val y0 = max(0, top + y - pad)
            val h = min(pageH, top + min(height, y + rows) + pad) - y0
            out.position(y * width * 4)
            job.window(Window(x0, y0, w, h, scale, pageW, pageH), left - x0, top + y - y0, width, min(rows, height - y), out)
        }
        job.free()
        out.rewind()
        out
    } catch (e: Failure) {
        Log.w(TAG, "The graphics chip could not print", e)
        null
    }

    private val limit by lazy { IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0] }

    private fun check(what: String) {
        val e = GLES30.glGetError()
        if (e != GLES30.GL_NO_ERROR) throw Failure("$what: GL error 0x${Integer.toHexString(e)}")
    }

    private inline fun <T> stage(name: String, work: () -> T): T {
        val t = System.nanoTime()
        return work().also {
            if (measure) GLES30.glFinish()
            times[name] = (times[name] ?: 0.0) + (System.nanoTime() - t) / 1e6
        }
    }

    private fun texture(w: Int, h: Int, inside: Int, format: Int, type: Int, data: java.nio.Buffer?, smooth: Boolean, repeat: Boolean = false): Int {
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + SPARE_UNIT)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, inside, w, h, 0, format, type, data)
        val filter = if (smooth) GLES30.GL_LINEAR else GLES30.GL_NEAREST
        val wrap = if (repeat) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
        return id
    }

    private fun floats(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a).rewind() }

    /** A grid of numbers: [channels] 1, 2 or 4, kept in half precision. */
    private fun grid(a: FloatArray, w: Int, h: Int, channels: Int, smooth: Boolean = true, repeat: Boolean = false): Int = when (channels) {
        1 -> texture(w, h, GLES30.GL_R16F, GLES30.GL_RED, GLES30.GL_FLOAT, floats(a), smooth, repeat)
        2 -> texture(w, h, GLES30.GL_RG16F, GLES30.GL_RG, GLES30.GL_FLOAT, floats(a), smooth, repeat)
        else -> texture(w, h, GLES30.GL_RGBA16F, GLES30.GL_RGBA, GLES30.GL_FLOAT, floats(a), smooth, repeat)
    }

    /** Uploads [t] once; they stay for as long as this press is open. */
    fun load(t: Tiles) {
        if (tiles.isNotEmpty()) return
        tiles["u_streak"] = grid(t.streak, 512, 4096, 1, smooth = true, repeat = true)
        tiles["u_fleck"] = grid(t.fleck, 512, 512, 1, smooth = false)
        tiles["u_teeth"] = grid(t.teeth, 512, 512, 1, smooth = false)
        tiles["u_felt"] = grid(t.felt, 512, 512, 1, smooth = false)
        tiles["u_arcs"] = grid(t.arcs, 512, 512, 1, smooth = false)
        tiles["u_pricks"] = grid(t.pricks, 512, 512, 1, smooth = false)
        tiles["u_breaks"] = grid(t.breaks, 1024, 1024, 1, smooth = false)
    }

    private fun delete(vararg id: Int) = GLES30.glDeleteTextures(id.size, id, 0)

    private fun build(name: String, fragment: String) {
        val id = GLES30.glCreateProgram()
        for ((kind, text) in listOf(GLES30.GL_VERTEX_SHADER to PressShaders.VERTEX, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val shader = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(shader, text)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1).also { GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, it, 0) }[0]
            if (ok == 0) throw Failure("$name does not compile: ${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glAttachShader(id, shader)
            GLES30.glDeleteShader(shader)
        }
        GLES30.glLinkProgram(id)
        if (IntArray(1).also { GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, it, 0) }[0] == 0) throw Failure("$name does not link: ${GLES30.glGetProgramInfoLog(id)}")
        programs[name] = Program(id)
    }

    private fun at(name: String) = checkNotNull(program).at(name)
    private fun number(name: String, v: Int) = GLES30.glUniform1i(at(name), v)
    private fun real(name: String, v: Float) = GLES30.glUniform1f(at(name), v)
    private fun real(name: String, a: Float, b: Float, c: Float) = GLES30.glUniform3f(at(name), a, b, c)
    private fun real(name: String, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(at(name), a, b, c, d)

    private fun bind(name: String, texture: Int) {
        val place = at(name)
        if (place < 0) return
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(place, unit++)
    }

    private fun bindTiles(vararg names: String) = names.forEach { bind(it, tiles.getValue(it)) }

    private inner class Job(val plates: Plates, val scale: Float) {
        val sheet = plates.sheet
        /** Which target, and which channel of it, a block prints into. */
        val slot = IntArray(sheet.blocks.size).also { s ->
            plates.keys.forEachIndexed { i, b -> s[b] = i }
            plates.colours.forEachIndexed { i, b -> s[b] = i }
        }
        val groups = (plates.colours.size + 3) / 4
        val washes = HashMap<Wash, IntArray>()
        val leans = HashMap<Int, Int>()
        val owned = ArrayList<Int>()
        val dry: List<Int>
        val knife: Int
        val tone: Int

        init {
            if (groups > MAX_GROUPS || plates.keys.size > MAX_KEYS) throw Failure("Too many blocks")
            val began = System.nanoTime()
            for ((wash, p) in plates.washes) washes[wash] = intArrayOf(
                own(grid(p.grid, wash.columns, wash.rows, 2)),
                own(lines(p)),
                own(grid(p.waver, 48, p.waverRows, 1)),
            )
            for ((b, f) in plates.leans) leans[b] = own(grid(f.data, f.w, f.h, 2))
            knife = own(grid(plates.knife.data, plates.knife.w, plates.knife.h, 2))
            tone = own(grid(plates.tone.data, plates.tone.w, plates.tone.h, 2))
            val w = ceil(sheet.width / 5.0).toInt() + 3
            val h = ceil(sheet.height / 5.0).toInt() + 3
            dry = List(2) { part ->
                val d = FloatArray(w * h * 4)
                for (c in 0..3) plates.keys.getOrNull(part * 4 + c)?.let { k ->
                    val f = plates.dry.getValue(k).data
                    for (i in f.indices) d[i * 4 + c] = f[i]
                }
                own(grid(d, w, h, 4))
            }
            times["fields"] = (System.nanoTime() - began) / 1e6
        }

        fun own(texture: Int) = texture.also { owned += it }

        fun free() = delete(*owned.toIntArray())

        /** Path, pull, steps and unrest behind one another, in full precision because they are places on the page. */
        private fun lines(p: WashPlate): Int {
            val all = p.wash.path + p.pull + p.steps + p.unrest
            val rows = (all.size + 1023) / 1024
            return texture(1024, rows, GLES30.GL_R32F, GLES30.GL_RED, GLES30.GL_FLOAT, floats(all.copyOf(rows * 1024)), false)
        }

        private lateinit var win: Window
        private val frames = ArrayList<Int>()

        private fun target(kind: Int = GLES30.GL_RGBA16F): Int = when (kind) {
            GLES30.GL_RGBA8 -> texture(win.w, win.h, kind, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null, false)
            GLES30.GL_R16F -> texture(win.w, win.h, kind, GLES30.GL_RED, GLES30.GL_HALF_FLOAT, null, false)
            GLES30.GL_RG16F -> texture(win.w, win.h, kind, GLES30.GL_RG, GLES30.GL_HALF_FLOAT, null, false)
            else -> texture(win.w, win.h, kind, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null, false)
        }

        private fun frame(vararg textures: Int): Int {
            val id = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
            frames += id
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id)
            textures.forEachIndexed { i, t -> GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0 + i, GLES30.GL_TEXTURE_2D, t, 0) }
            GLES30.glDrawBuffers(textures.size, IntArray(textures.size) { GLES30.GL_COLOR_ATTACHMENT0 + it }, 0)
            val state = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (state != GLES30.GL_FRAMEBUFFER_COMPLETE) throw Failure("Target refused: 0x${Integer.toHexString(state)}")
            return id
        }

        private fun clear() {
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        }

        private fun use(name: String) {
            val p = programs.getValue(name)
            program = p
            unit = 0
            GLES30.glUseProgram(p.id)
            real("u_win", win.x.toFloat(), win.y.toFloat(), win.w.toFloat(), win.h.toFloat())
            GLES30.glUniform2i(at("u_page"), win.pageW, win.pageH)
            real("u_scale", scale)
        }

        private fun draw(x0: Int, y0: Int, x1: Int, y1: Int) {
            val l = max(x0, win.x)
            val t = max(y0, win.y)
            val r = min(x1, win.x + win.w)
            val b = min(y1, win.y + win.h)
            if (l >= r || t >= b) return
            real("u_rect", l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }

        private fun all() = draw(win.x, win.y, win.x + win.w, win.y + win.h)

        private fun channel(slot: Int) = real("u_channel", if (slot and 3 == 0) 1f else 0f, if (slot and 3 == 1) 1f else 0f, if (slot and 3 == 2) 1f else 0f, if (slot and 3 == 3) 1f else 0f)

        /** Cuts every block inside the window, on all threads there are, and hands the coverage to the chip. */
        private fun masks(): List<Upload?> {
            fun cut(cuts: List<Cut>): Upload? {
                val b = boxOf(cuts, scale, win.x, win.y, win.x + win.w, win.y + win.h) ?: return null
                val w = b[2] - b[0]
                val h = b[3] - b[1]
                val data = ByteArray(w * h)
                spare.get()!!.cut(cuts, scale, b[0], b[1], w, h, data)
                return Upload(b[0], b[1], w, h, data)
            }
            val lists = sheet.steps.map { it.cuts } + listOf(plates.hairs)
            val done = stage("cut") { pool?.invokeAll(lists.map { Callable { cut(it) } })?.map { it.get() } ?: lists.map { cut(it) } }
            stage("upload") {
                for (m in done) if (m != null) {
                    m.texture = texture(m.w, m.h, GLES30.GL_R8, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(m.data), true)
                }
            }
            return done
        }

        /** Four blocks, or four key blocks: every cut made in them, in order. Nothing else is bound meanwhile. */
        private fun blocks(key: Boolean, group: Int, masks: List<Upload?>, boxes: Array<Box?>): Int {
            val out = target()
            frame(out)
            clear()
            GLES30.glEnable(GLES30.GL_BLEND)
            val inked = ArrayList<Box>()
            sheet.steps.forEachIndexed { i, step ->
                val m = masks[i] ?: return@forEachIndexed
                if (step is Step.Reserve) {
                    if (key && step.spareKey || inked.none { it.x0 < m.x + m.w && m.x < it.x1 && it.y0 < m.y + m.h && m.y < it.y1 }) return@forEachIndexed
                    use("RESERVE")
                    GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
                    GLES30.glBlendFunc(GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA)
                    bind("u_mask", m.texture)
                    GLES30.glUniform2i(at("u_org"), m.x, m.y)
                    draw(m.x, m.y, m.x + m.w, m.y + m.h)
                    return@forEachIndexed
                }
                step as Step.Print
                val block = sheet.blocks[step.block]
                if (block.isKey != key || slot[step.block] shr 2 != group) return@forEachIndexed
                use(if (key) "KEY" else "COLOUR")
                GLES30.glBlendEquation(if (key) GLES30.GL_MAX else GLES30.GL_FUNC_ADD)
                GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
                bind("u_mask", m.texture)
                bindTiles("u_streak", "u_fleck", "u_teeth", "u_felt")
                val e = if (key) 0 else (step.rough * scale).toInt() + 2
                if (!key) {
                    bind("u_knife", knife)
                    real("u_rough", step.rough * scale)
                }
                GLES30.glUniform2i(at("u_org"), m.x, m.y)
                channel(slot[step.block])
                real("u_load", step.load)
                wash(step.wash, block)
                val b = Box(m.x - e, m.y - e, m.x + m.w + e, m.y + m.h + e)
                draw(b.x0, b.y0, b.x1, b.y1)
                inked += b
                val o = boxes[step.block]
                if (o == null) boxes[step.block] = Box(b.x0, b.y0, b.x1, b.y1) else {
                    o.x0 = min(o.x0, b.x0); o.y0 = min(o.y0, b.y0)
                    o.x1 = max(o.x1, b.x1); o.y1 = max(o.y1, b.y1)
                }
            }
            GLES30.glDisable(GLES30.GL_BLEND)
            return out
        }

        private fun wash(wash: Wash?, block: Block) {
            number("u_washed", if (wash != null) 1 else 0)
            // Every sampler needs a texture, used or not.
            val t = wash?.let { washes.getValue(it) } ?: intArrayOf(knife, knife, knife)
            bind("u_grid", t[0])
            bind("u_lines", t[1])
            bind("u_waver", t[2])
            if (wash == null) return
            val p = plates.washes.getValue(wash)
            GLES30.glUniform4i(at("u_at"), wash.left, wash.top, wash.columns, wash.rows)
            val pull = wash.columns
            GLES30.glUniform4i(at("u_line"), pull, pull + p.pull.size, pull + p.pull.size + p.steps.size, p.pull.size)
            seed(block)
            real("u_wet", wash.streaks, p.softness, wash.hair, p.top)
            real("u_push", p.push, p.dry, wash.flats.toFloat())
            number("u_vary", if (p.varies) 1 else 0)
        }

        private fun seed(b: Block) = real("u_seed", b.offsets[0].toFloat(), b.offsets[1].toFloat(), b.offsets[2].toFloat(), b.offsets[3].toFloat())

        private fun lay(at: Int, box: Box) {
            val b = sheet.blocks[at]
            val c = checkNotNull(b.plank)
            channel(slot[at])
            real("u_ink", b.ink[0], b.ink[1], b.ink[2])
            real("u_place", b.slipX * scale, b.slipY * scale, b.turn, tan(b.slant.coerceIn(-.05f, .05f)))
            seed(b)
            real("u_plank", b.offsets[1] * 3 + b.shift, b.ringX * 3, b.ringY * 3, b.flat * .9f)
            val a = c.fleckAngle * PI / 180
            real("u_way", cos(a).toFloat(), sin(a).toFloat(), 1 / c.feltSize, b.flaws)
            real("u_c0", c.grain, c.pitch, c.hairs, c.flecks)
            real("u_c1", c.felt, c.teeth, c.figure, c.arcs)
            GLES30.glUniform2f(at("u_c2"), c.breaks, c.pricks)
            val (rx, ry) = PressCpu.rim(b, scale)
            GLES30.glUniform2i(at("u_rim"), rx, ry)
            val e = ceil(hypot(b.slipX, b.slipY) * scale + abs(b.turn) * win.pageH / 2).toInt() + 3
            draw(box.x0 - e, box.y0 - e, box.x1 + e, box.y1 + e)
        }

        fun window(window: Window, left: Int, top: Int, width: Int, rows: Int, out: ByteBuffer) {
            win = window
            GLES30.glViewport(0, 0, win.w, win.h)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            val masks = masks()
            val boxes = arrayOfNulls<Box>(sheet.blocks.size)
            val used = ArrayList<Int>()
            fun keep(t: Int) = t.also { used += it }

            val keys = stage("print") { List((plates.keys.size + 3) / 4) { keep(blocks(true, it, masks, boxes)) } }
            val colours = stage("print") { List(groups) { keep(blocks(false, it, masks, boxes)) } }

            val ink = keep(target())
            val under = keep(target(GLES30.GL_RG16F))
            val over = keep(target(GLES30.GL_R16F))
            val cover = keep(target(GLES30.GL_R16F))
            val trap = keep(target())
            stage("keys") {
                frame(ink, under)
                clear()
                if (keys.isNotEmpty()) {
                    use("SQUEEZE")
                    bind("u_keys0", keys[0])
                    bind("u_keys1", keys.last())
                    bind("u_dry0", dry[0])
                    bind("u_dry1", dry[1])
                    bindTiles("u_fleck", "u_teeth", "u_felt")
                    number("u_count", plates.keys.size)
                    number("u_reach", max(1, (.62f * scale).roundToInt()))
                    real("u_thirst", sheet.thirst)
                    plates.keys.forEachIndexed { i, k ->
                        val b = sheet.blocks[k]
                        real("u_ink[$i]", b.ink[0], b.ink[1], b.ink[2], b.strength)
                        GLES30.glUniform4i(at("u_seeds[$i]"), b.offsets[0], b.offsets[1], b.offsets[2], b.offsets[3])
                    }
                    all()
                }
            }
            if (colours.isNotEmpty()) stage("lay") {
                frame(cover)
                use("COVER")
                bind("u_under", under)
                for (i in 0 until MAX_GROUPS) bind("u_g$i", colours[min(i, groups - 1)])
                number("u_count", groups)
                all()
                val sheetFrame = frame(ink, over)
                GLES30.glClearBufferfv(GLES30.GL_COLOR, 1, FloatArray(4), 0)
                val trapFrame = frame(trap)
                for (g in 0 until groups) {
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, trapFrame)
                    use("TRAP")
                    bind("u_blocks", colours[g])
                    bind("u_cover", cover)
                    all()
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sheetFrame)
                    GLES30.glEnable(GLES30.GL_BLEND)
                    GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
                    GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
                    use("LAY")
                    bind("u_blocks", trap)
                    bind("u_under", under)
                    bindTiles("u_streak", "u_fleck", "u_teeth", "u_felt", "u_arcs", "u_breaks", "u_pricks")
                    val next = unit
                    for (at in plates.colours) if (slot[at] shr 2 == g) boxes[at]?.let {
                        unit = next
                        bind("u_lean", leans.getValue(at))
                        lay(at, it)
                    }
                    GLES30.glDisable(GLES30.GL_BLEND)
                }
            }
            val page = keep(target(GLES30.GL_RGBA8))
            stage("paper") {
                val hairs = keep(target(GLES30.GL_R16F))
                frame(hairs)
                clear()
                masks.last()?.let {
                    GLES30.glEnable(GLES30.GL_BLEND)
                    GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
                    GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
                    use("RESERVE")
                    bind("u_mask", it.texture)
                    GLES30.glUniform2i(at("u_org"), it.x, it.y)
                    draw(it.x, it.y, it.x + it.w, it.y + it.h)
                    GLES30.glDisable(GLES30.GL_BLEND)
                }
                frame(page)
                use("PAPER")
                bind("u_inks", ink)
                bind("u_over", over)
                bind("u_under", under)
                bind("u_tone", tone)
                bind("u_hairs", hairs)
                bindTiles("u_fleck", "u_teeth", "u_felt")
                real("u_sheet", plates.paper[0] / 255, plates.paper[1] / 255, plates.paper[2] / 255)
                all()
            }
            stage("read") { GLES30.glReadPixels(left, top, width, rows, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, out) }
            delete(*used.toIntArray())
            delete(*masks.mapNotNull { it?.texture }.toIntArray())
            GLES30.glDeleteFramebuffers(frames.size, frames.toIntArray(), 0)
            frames.clear()
            check("window")
        }
    }

    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context) // takes every texture and program with it
        EGL14.eglReleaseThread()
        // The display itself is shared with the rest of the app, which may be drawing with it.
    }

    companion object {
        private const val TAG = "PressGl"
        private const val SPARE_UNIT = 15
        const val MAX_GROUPS = 10
        const val MAX_KEYS = 8

        /** Null, with a line in the log, when this phone lacks anything the press needs. [pool] only helps to cut. */
        fun open(cutters: () -> Cutter, pool: ExecutorService? = null): PressGl? {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            var context: EGLContext = EGL14.EGL_NO_CONTEXT
            var surface: EGLSurface = EGL14.EGL_NO_SURFACE
            try {
                val version = IntArray(2)
                if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) throw Failure("No display")
                val configs = arrayOfNulls<EGLConfig>(1)
                val found = IntArray(1)
                val wanted = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
                )
                if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, found, 0) || found[0] < 1) throw Failure("No OpenGL ES 3")
                context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
                if (context == EGL14.EGL_NO_CONTEXT) throw Failure("No context")
                surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
                if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, context)) throw Failure("No surface")
                return PressGl(display, context, surface, cutters, pool).apply { prepare() }
            } catch (e: Failure) {
                Log.w(TAG, "Printing on the processor instead", e)
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
                return null
            }
        }

        /** What the press needs of a phone beyond OpenGL ES 3 itself; null when all is there, else what is missing. */
        fun lacking(extensions: String, maxTexture: Int, units: Int): String? = when {
            "GL_EXT_color_buffer_half_float" !in extensions && "GL_EXT_color_buffer_float" !in extensions -> "half-float targets"
            maxTexture < 4096 -> "textures of 4096"
            units < 16 -> "16 texture units"
            else -> null
        }
    }

    private fun prepare() {
        fun limit(what: Int) = IntArray(1).also { GLES30.glGetIntegerv(what, it, 0) }[0]
        val extensions = (0 until limit(GLES30.GL_NUM_EXTENSIONS)).joinToString(" ") { GLES30.glGetStringi(GLES30.GL_EXTENSIONS, it).orEmpty() }
        lacking(extensions, limit(GLES30.GL_MAX_TEXTURE_SIZE), limit(GLES30.GL_MAX_TEXTURE_IMAGE_UNITS))?.let { throw Failure("No $it") }
        build("COLOUR", PressShaders.COLOUR)
        build("KEY", PressShaders.KEY)
        build("RESERVE", PressShaders.RESERVE)
        build("SQUEEZE", PressShaders.SQUEEZE)
        build("COVER", PressShaders.COVER)
        build("TRAP", PressShaders.TRAP)
        build("LAY", PressShaders.LAY)
        build("PAPER", PressShaders.PAPER)
        val array = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }
        GLES30.glBindVertexArray(array[0])
        check("prepare")
    }
}
