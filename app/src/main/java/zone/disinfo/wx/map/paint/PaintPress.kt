package zone.disinfo.wx.map.paint

import android.opengl.GLES11Ext
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

/** Paper that the paint leaves bare, such as under the ring of the place: its middle on the ground (web mercator, 0 to 1), its half size in dp. */
data class PaintGap(val x: Double, val y: Double, val halfWidth: Float, val halfHeight: Float) {
    /** Middle and half size in dp from the middle of the map; null where it lies beyond the picture. */
    fun on(c: PaintCamera, rim: Float = PaintPlan.MARGIN): FloatArray? {
        val east = (x - c.x).let { it - Math.rint(it) } * c.scale
        val south = (y - c.y) * c.scale
        val a = Math.toRadians(c.bearing)
        val dx = east * cos(a) + south * sin(a)
        val dy = south * cos(a) - east * sin(a)
        if (abs(dx) > c.width / 2 + rim + halfWidth + SOFT || abs(dy) > c.height / 2 + rim + halfHeight + SOFT) return null
        return floatArrayOf(dx.toFloat(), dy.toFloat(), max(1f, halfWidth), max(1f, halfHeight))
    }

    private companion object {
        /** dp over which its rim runs out. */
        const val SOFT = 16f
    }
}

/** Shares of snow and ice (0 to 255 each, two channels) where the radar cannot tell them, such as freezing rain from a model. */
internal class PaintKinds(val pixels: RadarPixels)

/** All that one picture of the weather needs. [time]: seconds since 1970. */
internal class PaintScene(
    val timeline: PaintTimeline,
    val time: Double,
    val gaps: List<PaintGap> = emptyList(),
    val kinds: PaintKinds? = null,
    val palette: PaintPalette = PaintPalette.Approved,
    /** The weather runs: the next picture is wanted at once. */
    val running: Boolean = false,
    /** Motion is unwelcome: another scan is there at once and does not flow in. */
    val still: Boolean = false,
    /** Height of the system's status bar, dp: there the land is printed faintly, so that its clock can be read. */
    val bar: Float = 0f,
    /** Ground under a warning, null where there is none. */
    val hatch: PaintHatch? = null,
    /** What lies there in place of the rain, null for the rain. */
    val air: PaintAir? = null,
    /** How far the hairs of the wind have gone, in rounds; [PaintLoop] counts them. */
    val blown: Float = 0f,
) {
    /** The scans of the radar are to be seen. */
    val wet get() = air?.kind?.wet != false

    /** So much of the paint gives way under the red lines of a warning. */
    val yields get() = air?.kind?.inks?.yields ?: 0f

    /** The same moment as another list of scans tells it. */
    fun of(other: PaintTimeline) = PaintScene(other, time, gaps, kinds, palette, running, still, bar, hatch, air, blown)

    fun swayed(blown: Float) = PaintScene(timeline, time, gaps, kinds, palette, running, still, bar, hatch, air, blown)

    companion object {
        /** Bare paper, until the first scan is there. */
        val Paper = paper(false)

        fun paper(night: Boolean) = PaintScene(PaintTimeline(emptyList()), 0.0, palette = PaintPalette.of(night))
    }
}

/** The hatching on its way from [old] to [new], [over] of the way. Null is none: then the lines come or go and stand still. */
internal data class PaintInking(val old: PaintHatch?, val new: PaintHatch?, val over: Float) {
    companion object {
        val None = PaintInking(null, null, 1f)
    }
}

/**
 * What `print.frag` is told of the hatching for one picture, null without any. [old] and [new] are the two grounds it reads, the same one
 * twice when nothing goes over; [over]: how far. [ruling]: units from line to line, how far the lines between these have come, dp of a unit,
 * dots of a dp.
 */
internal class PaintLines private constructor(
    val old: PaintHatch, val new: PaintHatch, val strength: Float, val over: Float, val oldAt: FloatArray, val newAt: FloatArray,
    val dp: FloatArray, val spread: FloatArray, val past: FloatArray, val ruling: FloatArray, val band: Float,
) {
    companion object {
        /** dp from the border at which the crossed lines have mostly become single ones: afar, over some counties, close by. */
        private const val AFAR = 13f
        private const val MIDWAY = 27f
        private const val CLOSE = 38f
        /** How strong the ink is afar, where the whole land may be under a warning and the storm comes first. */
        private const val QUIET = .7f

        fun of(camera: PaintCamera, inking: PaintInking, dot: Float): PaintLines? {
            val there = inking.over >= 1f
            val new = inking.new ?: inking.old?.takeIf { !there } ?: return null
            val old = inking.old?.takeIf { !there } ?: new
            val coming = if (inking.new == null) 1 - inking.over else if (inking.old == null) inking.over else 1f
            val zoom = camera.zoom.toFloat()
            val near = PaintTimeline.smooth(5f, 7.5f, zoom)
            val p = PaintPlan(camera)
            return PaintLines(
                old, new, coming * (QUIET + (1 - QUIET) * near), if (old === new) 1f else inking.over, old.ground.place(p), new.ground.place(p),
                floatArrayOf(2.0.pow(camera.zoom - new.ground.step).toFloat(), 2.0.pow(camera.zoom - old.ground.step).toFloat()),
                p.spread, p.past(PaintHatch.GAP), floatArrayOf(PaintHatch.GAP.toFloat(), PaintTimeline.smooth(.1f, .9f, p.between), p.unit.toFloat(), dot),
                AFAR + (MIDWAY - AFAR) * near + (CLOSE - MIDWAY) * PaintTimeline.smooth(8f, 10.4f, zoom),
            )
        }
    }
}

/**
 * The paint on the graphics chip. It belongs to the thread whose context is current. The passes, in order: a scan is
 * turned once into a sheet (scan, smaller); on a coarse net what falls at this moment (field), three earlier shores, and
 * the broad waves of the paper (lay); then the brush (paint) and the pen (mark) into a picture of their own; and the
 * picture with the land's ink over it into the window (print). See docs/painted-map.md for what each costs.
 */
internal class PaintPress(
    private val text: (String) -> String,
    private val programs: ProgramShelf? = null,
) {
    private class Texture(val id: Int, val width: Int, val height: Int, val bytes: Int)
    private class Sheet(val rain: Texture, val flow: Texture?, val mean: Texture?, val scan: PaintScan, val hasSnow: Boolean) {
        val bytes = rain.bytes + (flow?.bytes ?: 0) + (mean?.bytes ?: 0)
        val all = listOfNotNull(rain, flow, mean)
    }

    /** A scan that is only partly on the chip. */
    private class Half {
        var wide: Texture? = null
        var local: Texture? = null
        val all get() = listOfNotNull(wide, local)
    }

    private inner class Program(vertex: String, fragment: String) {
        val id = GLES30.glCreateProgram()
        private val places = HashMap<String, Int>()
        private val unitBySampler: HashMap<String, Int>

        init {
            val v = whole(vertex, text)
            val f = whole(fragment, text)
            val key = programs?.key(chipIdentity, v, f)
            var loaded = false
            if (key != null && canBinary) {
                val kept = programs.take(key)
                if (kept != null) {
                    val buf = ByteBuffer.allocateDirect(kept.bytes.size).order(ByteOrder.nativeOrder()).put(kept.bytes)
                    buf.position(0)
                    GLES30.glProgramBinary(id, kept.format, buf, kept.bytes.size)
                    GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, oneInt, 0)
                    if (oneInt[0] != 0) loaded = true else programs.drop(key)
                }
            }
            if (!loaded) {
                val parts = listOf(shader(GLES30.GL_VERTEX_SHADER, v, vertex), shader(GLES30.GL_FRAGMENT_SHADER, f, fragment))
                for (p in parts) GLES30.glAttachShader(id, p)
                GLES30.glBindAttribLocation(id, 0, "a_at")
                if (key != null && canBinary) GLES30.glProgramParameteri(id, GLES30.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GLES30.GL_TRUE)
                GLES30.glLinkProgram(id)
                for (p in parts) GLES30.glDeleteShader(p)
                GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, oneInt, 0)
                if (oneInt[0] == 0) throw ChipRefused("$fragment: ${GLES30.glGetProgramInfoLog(id)}")
                if (key != null && canBinary) unkept.add(key to id)
            }
            val names = samplers(v + f)
            unitBySampler = HashMap(names.size * 2)
            // Bind sampler units once at link time so hot draw calls skip redundant glUniform1i.
            GLES30.glUseProgram(id)
            currentProgram = id
            names.forEachIndexed { idx, name ->
                unitBySampler[name] = idx
                val loc = at(name)
                if (loc >= 0) GLES30.glUniform1i(loc, idx)
            }
        }

        fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }

        fun texture(name: String, t: Int, target: Int = GLES30.GL_TEXTURE_2D) {
            val unit = unitBySampler[name] ?: return
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
            GLES30.glBindTexture(target, t)
        }

        fun whole(name: String, a: Int) = GLES30.glUniform1i(at(name), a)

        fun put(name: String, a: Float) = GLES30.glUniform1f(at(name), a)
        fun put(name: String, a: Float, b: Float) = GLES30.glUniform2f(at(name), a, b)
        fun put(name: String, a: Float, b: Float, c: Float) = GLES30.glUniform3f(at(name), a, b, c)
        fun put(name: String, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(at(name), a, b, c, d)

        fun put(name: String, vararg v: Float) {
            when (v.size) {
                1 -> GLES30.glUniform1f(at(name), v[0])
                2 -> GLES30.glUniform2f(at(name), v[0], v[1])
                3 -> GLES30.glUniform3f(at(name), v[0], v[1], v[2])
                4 -> GLES30.glUniform4f(at(name), v[0], v[1], v[2], v[3])
                else -> error(name)
            }
        }

        fun row(name: String, v: FloatArray) = GLES30.glUniform1fv(at(name), v.size, v, 0)
        fun fours(name: String, v: FloatArray) = GLES30.glUniform4fv(at(name), v.size / 4, v, 0)
    }

    private class Net(val columns: Int, val rows: Int, val rain: Texture, val way: Texture, val was: List<Texture>, val lay: List<Texture>) {
        val all = listOf(rain, way) + was + lay
        val keys = arrayOfNulls<Any>(was.size)
    }

    private var chipIdentity = ""
    private var canBinary = false
    private var stood = false
    private val unkept = ArrayDeque<Pair<String, Int>>()
    private val shelfIo by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "paint-shelf").apply { isDaemon = true } }
    }
    private var shelfIoStarted = false

    private val oneInt = IntArray(1)
    private val clearBuf = FloatArray(4)
    private val held = IntArray(4)
    private val heldLevel = IntArray(4)
    private var heldCount = 0
    private var boundFbo = -1
    private var currentProgram = 0

    private lateinit var pulp: Program
    private lateinit var scan: Program
    private lateinit var smaller: Program
    private lateinit var field: Program
    private lateinit var lay: Program
    private lateinit var paint: Program
    private lateinit var mark: Program
    private lateinit var print: Program
    /** Made lazily on first use: opening Rain compiles only 8 programs instead of 14. */
    private val printNight by lazy { Program("print.vert", "printnight.frag") }
    private val hush by lazy { Program("sheet.vert", "hush.frag") }
    private val airLay by lazy { Program("sheet.vert", "airlay.frag") }
    private val air by lazy { Program("sheet.vert", "air.frag") }
    private val hair by lazy { Program("hair.vert", "hair.frag") }
    private val sky by lazy { Program("sheet.vert", "sky.frag") }
    private val cloud by lazy { Program("sheet.vert", "cloud.frag") }
    private val strike by lazy { Program("strike.vert", "strike.frag") }
    private lateinit var fine: Texture
    private lateinit var broad: Texture
    private lateinit var still: Texture
    private var frame = 0
    private var corners = 0
    private var net: Net? = null
    private var netPlan: PaintPlan? = null
    private var picture: Texture? = null
    private val picturePool = ArrayList<Texture>(2)
    /** The picture half blurred and quite blurred, for the print of the night, and whether they are those of the picture that is there. */
    private var hushed: List<Texture> = emptyList()
    private var isHushed = false
    /** What is painted now is for the print of the night. */
    private var dark = false
    private val sheets = LinkedHashMap<PaintScan, Sheet>(8, .75f, true)
    private var kinds: Pair<PaintKinds, Texture>? = null
    /** The hours of a layer of the air on the chip and the hairs in them, only while they are shown. */
    private val hours = LinkedHashMap<AirHour, Hour>()
    private class Hour(val numbers: Texture, val sky: Texture?, val way: Texture?) {
        /** Its hairs, 0 until they are first drawn: most minutes show those of one hour only. */
        var hairs = 0
        val all = listOfNotNull(numbers, sky, way)
    }
    /** What the brush of the air reads: a net of its own, for the rain is there too while the one goes over into the other. */
    private var airNet: List<Texture> = emptyList()
    private val airNetPool = ArrayList<List<Texture>>(2)
    /** What was laid on it last: while the map rests and only the hairs drift, it is not laid again. */
    private var laid: Any? = null
    private var hairs: Texture? = null
    /** The lightning on the chip, and the picture of it. */
    private var strokes: Pair<PaintStrokes, Int>? = null
    private var sparks: Texture? = null
    /** The hatched ground, the older one only while it goes over into the newer. */
    private val hatches = LinkedHashMap<PaintHatch, Texture>()
    private var needed = emptySet<PaintScan>()
    /** Scans on their way to a sheet, and through what the pixels go to the chip. */
    private val halves = LinkedHashMap<PaintScan, Half>()
    private var making: PaintScan? = null
    private var way: ByteBuffer? = null
    private var finest = 0

    /** The camera of the picture that is ready, null before the first. */
    var camera: PaintCamera? = null
        private set
    /** dp by which it is larger than the map on each side. */
    var rim = PaintPlan.MARGIN
        private set

    /** Bytes of textures now held. */
    val bytes get() = sheets.values.sumOf { it.bytes } + (net?.all?.sumOf { it.bytes } ?: 0) + (picture?.bytes ?: 0) + picturePool.sumOf { it.bytes } + hushed.sumOf { it.bytes } + halves.values.sumOf { h -> h.all.sumOf { it.bytes } } + (kinds?.second?.bytes ?: 0) + hatches.values.sumOf { it.bytes } + hours.entries.sumOf { (h, on) -> on.all.sumOf { it.bytes } + (h.hairs?.data?.capacity()?.takeIf { on.hairs != 0 } ?: 0) } + airNet.sumOf { it.bytes } + airNetPool.sumOf { l -> l.sumOf { it.bytes } } + (hairs?.bytes ?: 0) + (sparks?.bytes ?: 0) + (strokes?.first?.data?.let { it.size * 4 } ?: 0) + fine.bytes + broad.bytes

    /** Throws [ChipRefused] when the chip lacks something. */
    fun open() {
        val number = oneInt
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, number, 0)
        finest = number[0]
        lacking(GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty(), finest)?.let { throw ChipRefused(it) }
        chipIdentity = "${GLES30.glGetString(GLES30.GL_RENDERER).orEmpty()}\n${GLES30.glGetString(GLES30.GL_VERSION).orEmpty()}"
        GLES30.glGetIntegerv(GLES30.GL_NUM_PROGRAM_BINARY_FORMATS, number, 0)
        canBinary = programs != null && number[0] > 0
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glDisable(GLES30.GL_DITHER)
        GLES30.glGenFramebuffers(1, number, 0)
        frame = number[0]
        GLES30.glGenBuffers(1, number, 0)
        corners = number[0]
        val square = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
        square.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, corners)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 32, square, GLES30.GL_STATIC_DRAW)
        pulp = Program("sheet.vert", "pulp.frag")
        scan = Program("sheet.vert", "scan.frag")
        smaller = Program("sheet.vert", "smaller.frag")
        field = Program("sheet.vert", "field.frag")
        lay = Program("sheet.vert", "lay.frag")
        paint = Program("sheet.vert", "paint.frag")
        mark = Program("mark.vert", "mark.frag")
        print = Program("print.vert", "print.frag")
        broad = paper(256, 1)
        fine = paper(512, 0)
        still = texture(1, 1, GLES30.GL_RGB8, 3, true)
        upload(still, RadarPixels(1, 1, 3, byteArrayOf(-128, -128, 0), null))
        check("Opening")
    }

    /** Marks the cached shader binaries as proven after a successful frame swap. */
    fun stands() {
        if (stood) return
        stood = true
        programs?.stands()
    }

    /** Saves one newly compiled program binary off the GL thread. True while more remain. */
    fun keepNext(): Boolean {
        val shelf = programs ?: return false
        val (key, progId) = unkept.removeFirstOrNull() ?: return false
        GLES30.glGetProgramiv(progId, GLES30.GL_PROGRAM_BINARY_LENGTH, oneInt, 0)
        val length = oneInt[0]
        if (length > 0 && length <= 8_000_000) {
            val bytes = ByteArray(length)
            val buf = ByteBuffer.wrap(bytes)
            val fmt = IntArray(1)
            val written = IntArray(1)
            GLES30.glGetProgramBinary(progId, length, written, 0, fmt, 0, buf)
            val actual = written[0]
            if (actual > 0) {
                val payload = if (actual == bytes.size) bytes else bytes.copyOf(actual)
                shelfIoStarted = true
                shelfIo.execute { shelf.keep(key, ProgramShelf.Kept(fmt[0], payload)) }
            }
        }
        return unkept.isNotEmpty()
    }

    fun close() {
        if (shelfIoStarted) shelfIo.shutdown()
    }

    private fun shader(kind: Int, source: String, name: String): Int {
        val s = GLES30.glCreateShader(kind)
        GLES30.glShaderSource(s, source)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw ChipRefused("$name: ${GLES30.glGetShaderInfoLog(s)}")
        return s
    }

    private fun check(what: String) {
        val e = GLES30.glGetError()
        if (e != GLES30.GL_NO_ERROR) throw ChipRefused("$what: GL error 0x${Integer.toHexString(e)}")
    }

    private fun texture(w: Int, h: Int, format: Int, bytes: Int, smooth: Boolean, wrap: Boolean = false, levels: Int = 1): Texture {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE15)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, levels, format, w, h)
        // New textures are rare, so the chip is asked each time. Too little memory: what lies ready goes, then once more.
        val e = GLES30.glGetError()
        if (e != GLES30.GL_NO_ERROR && e != GLES30.GL_OUT_OF_MEMORY) throw ChipRefused("A texture of $w x $h: GL error 0x${Integer.toHexString(e)}")
        if (e == GLES30.GL_OUT_OF_MEMORY) {
            spare()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE15)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, levels, format, w, h)
            check("A texture of $w x $h")
        }
        fun set(what: Int, to: Int) = GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, what, to)
        val near = if (smooth) GLES30.GL_LINEAR else GLES30.GL_NEAREST
        set(GLES30.GL_TEXTURE_MIN_FILTER, if (levels > 1) GLES30.GL_LINEAR_MIPMAP_LINEAR else near)
        set(GLES30.GL_TEXTURE_MAG_FILTER, near)
        val edge = if (wrap) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE
        set(GLES30.GL_TEXTURE_WRAP_S, edge)
        set(GLES30.GL_TEXTURE_WRAP_T, edge)
        return Texture(id[0], w, h, w * h * bytes * (if (levels > 1) 4 else 3) / 3)
    }

    private fun free(all: List<Texture>) = GLES30.glDeleteTextures(all.size, IntArray(all.size) { all[it].id }, 0)

    /** Always three bytes a dot; an old grey picture of the server has no news of snow. */
    private fun upload(t: Texture, p: RadarPixels) {
        val grey = p.channels < 3
        val size = p.width * p.height * 3
        // One buffer for all, so that no memory of megabytes comes and goes while the finger is on the glass.
        val data = way?.takeIf { it.capacity() >= size } ?: ByteBuffer.allocateDirect(size).also { way = it }
        data.clear()
        if (p.channels == 3) data.put(p.pixels, 0, size)
        else for (i in 0 until p.width * p.height) for (c in 0..2) data.put(if (grey && c > 0) 0 else p.pixels[i * p.channels + c])
        data.flip()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE15)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, p.width, p.height, GLES30.GL_RGB, GLES30.GL_UNSIGNED_BYTE, data)
    }

    private fun raw(p: RadarPixels, smooth: Boolean): Texture {
        if (max(p.width, p.height) > finest) throw ChipRefused("A scan of ${p.width} x ${p.height} is too large")
        return texture(p.width, p.height, GLES30.GL_RGB8, 3, smooth).also { upload(it, p) }
    }

    private fun raw(p: PaintSky): Texture {
        if (max(p.width, p.height) > finest) throw ChipRefused("Clouds of ${p.width} x ${p.height} are too large")
        val t = texture(p.width, p.height, GLES30.GL_RGBA8, 4, true)
        val data = ByteBuffer.allocateDirect(p.bytes.size).put(p.bytes)
        data.flip()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE15)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, p.width, p.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, data)
        return t
    }

    private fun aim(to: List<Texture>, level: Int = 0, width: Int = max(1, to[0].width shr level), height: Int = max(1, to[0].height shr level)) {
        if (boundFbo != frame) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
            boundFbo = frame
        }
        val count = to.size
        for (i in 0 until 4) {
            val tid = if (i < count) to[i].id else 0
            val lvl = if (i < count) level else 0
            if (held[i] != tid || heldLevel[i] != lvl) {
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0 + i, GLES30.GL_TEXTURE_2D, tid, lvl)
                held[i] = tid
                heldLevel[i] = lvl
            }
        }
        if (heldCount != count) {
            GLES30.glDrawBuffers(count, DRAW_BUFFERS[count], 0)
            heldCount = count
        }
        GLES30.glViewport(0, 0, width, height)
    }

    /** The old picture is not wanted, which spares the chip from fetching it. */
    private fun forget(n: Int) = GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, n, DRAW_BUFFERS[n], 0)

    private fun use(p: Program): Program {
        if (currentProgram != p.id) {
            GLES30.glUseProgram(p.id)
            currentProgram = p.id
        }
        return p
    }
    private fun sheet() = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

    private fun paper(size: Int, kind: Int): Texture {
        val t = texture(size, size, GLES30.GL_RGBA8, 4, true, true, log2(size.toFloat()).roundToInt() + 1)
        use(pulp).whole("u_broad", kind)
        aim(listOf(t))
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) throw ChipRefused("Cannot make the paper")
        sheet()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE15)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        return t
    }

    private fun sheet(s: PaintScan): Sheet {
        while (true) sheets[s]?.let { return it } ?: step(s)
    }

    /**
     * One part of the way of a scan onto the chip: the national picture, the near one, then the sheet with its levels. Each
     * is a few milliseconds, so while the weather runs one part goes with each picture, ahead of its time.
     */
    private fun step(s: PaintScan) {
        making = s
        val half = halves.getOrPut(s) { Half() }
        val local = s.local
        if (half.wide == null) {
            half.wide = raw(s.wide, false)
            if (local != null) return
        } else if (local != null && half.local == null) {
            half.local = raw(local, false)
            return
        }
        halves.remove(s)
        finish(s, checkNotNull(half.wide), half.local)
    }

    /** The scans that the coming minutes of [scene] will need, one part at a time. True while there is more to make. */
    fun ahead(scene: PaintScene): Boolean {
        val next = scene.timeline.after(scene.time, AHEAD)
        halves.entries.removeAll { (s, h) -> (s !in next && s !in needed).also { if (it) free(h.all) } }
        val wanted = next.firstOrNull { it !in sheets } ?: return false
        step(wanted)
        return next.any { it !in sheets }
    }

    private fun finish(s: PaintScan, wide: Texture, local: Texture?): Sheet {
        val at = requireNotNull(s.wide.bounds)
        val (w, h) = size(s)
        val levels = min(LEVELS, floor(log2(max(w, h).toFloat())).toInt() + 1)
        val t = texture(w, h, GLES30.GL_RGBA8, 4, true, false, levels)
        use(scan).run {
            texture("u_wide", wide.id)
            texture("u_local", (local ?: wide).id)
            put("u_wideAt", 0f, 0f, 1f, 1f)
            put("u_size", w.toFloat(), h.toFloat())
            val b = s.local?.bounds
            put("u_hasLocal", if (local == null) 0f else 1f, if (b == null) 1f else (RIM / (b.east - b.west)).toFloat(), if (b == null) 1f else (RIM / (b.north - b.south)).toFloat())
            put("u_localAt", *(s.local?.bounds?.let { within(at, it) } ?: FloatArray(4)))
            row("u_steps", PaintLevels.rain)
        }
        aim(listOf(t))
        sheet()
        // Each copy is made from the one before; the chip may only see that one meanwhile.
        use(smaller).texture("u_scan", t.id)
        smaller.whole("u_from", 0)
        for (i in 1 until levels) {
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_BASE_LEVEL, i - 1)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, i - 1)
            aim(listOf(t), i)
            sheet()
        }
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_BASE_LEVEL, 0)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, levels - 1)
        free(listOfNotNull(wide, local))
        val made = Sheet(t, s.flow?.let { raw(it, true) }, s.mean?.let { raw(it, true) }, s, containsSnow(s.wide) || (s.local != null && containsSnow(s.local)))
        sheets[s] = made
        // The longest unused go first, but never one that this picture needs.
        var sum = sheets.values.sumOf { it.bytes }
        val old = sheets.values.iterator()
        while (sum > SHEETS && old.hasNext()) {
            val o = old.next()
            if (o.scan in needed || o === made) continue
            sum -= o.bytes
            free(o.all)
            old.remove()
        }
        return made
    }

    private fun net(p: PaintPlan): Net {
        net?.let { if (it.columns == p.columns && it.rows == p.rows) return it else free(it.all) }
        fun one() = texture(p.columns, p.rows, GLES30.GL_RGBA16F, 8, true)
        return Net(p.columns, p.rows, one(), one(), List(3) { one() }, List(4) { one() }).also { net = it }
    }

    /** What falls at [m] into [to]; with [over] below 1 only so much of it, over what is there. */
    private fun field(p: PaintPlan, m: PaintMoment?, to: List<Texture>, kinds: Texture?, kindsAt: RadarBounds?, over: Float, nobody: Boolean = false) {
        val a = m?.let { sheet(it.a) }
        val b = m?.b?.let { sheet(it) } ?: a
        aim(to)
        if (over < 1f) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendColor(0f, 0f, 0f, over)
            GLES30.glBlendFunc(GLES30.GL_CONSTANT_ALPHA, GLES30.GL_ONE_MINUS_CONSTANT_ALPHA)
        } else {
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        if (m == null || a == null || b == null) {
            // Without a scan: plain paper while one may still come, the ruling where nobody ever looks.
            if (over >= 1f) {
                clearBuf[0] = 0f; clearBuf[1] = 0f; clearBuf[2] = 0f; clearBuf[3] = if (nobody) 0f else 1f
                GLES30.glClearBufferfv(GLES30.GL_COLOR, 0, clearBuf, 0)
                if (to.size > 1) {
                    clearBuf[2] = if (nobody) 1f else 0f; clearBuf[3] = 1f
                    GLES30.glClearBufferfv(GLES30.GL_COLOR, 1, clearBuf, 0)
                }
            }
            GLES30.glDisable(GLES30.GL_BLEND)
            return
        }
        if (over >= 1f) forget(to.size)
        use(field).run {
            fun lay(name: String, t: Int, at: RadarBounds) {
                texture(name, t)
                put("${name}At", *p.place(at.west, at.south, at.east, at.north))
            }
            val whereA = requireNotNull(a.scan.wide.bounds)
            lay("u_a", a.rain.id, whereA)
            lay("u_b", b.rain.id, requireNotNull(b.scan.wide.bounds))
            put("u_aOpen", *a.scan.open)
            put("u_bOpen", *b.scan.open)
            val whole = a.scan.nation ?: NOWHERE
            put("u_nation", *p.place(whole.west, whole.south, whole.east, whole.north))
            val fa = a.flow ?: still
            lay("u_fa", fa.id, a.scan.flow?.bounds ?: whereA)
            val steady = if (m.b == null) a.mean?.let { it to a.scan.mean?.bounds } ?: (fa to a.scan.flow?.bounds) else (b.flow ?: still) to b.scan.flow?.bounds
            lay("u_fb", steady.first.id, steady.second ?: whereA)
            lay("u_kinds", (kinds ?: still).id, kindsAt ?: whereA)
            put("u_hasKinds", if (kinds == null) 0f else 1f)
            put("u_middle", p.halfColumns.toFloat(), p.halfRows.toFloat())
            put("u_sky", *p.sky)
            put("u_time", m.go, m.gap, m.lead)
            put("u_flow", (a.scan.cell / 960).toFloat(), (b.scan.cell / 960).toFloat(), p.unitsEast, p.unitsSouth)
            put("u_cell", PaintPlan.CELL.toFloat())
            val coarse = p.coarse((whereA.north - whereA.south) / a.rain.height)
            put("u_coarse", coarse)
            put("u_far", (coarse / 2).coerceIn(0f, 1f))
            put("u_ages", 1f)
        }
        sheet()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * Paints [scene] for [camera] at [density] dots a dp. While [from] is given, the picture is on its way from what fell there to what falls
     * here, [over] of the way: so a new scan flows in and does not jump, and neither does weather that begins anew. Of two minutes the marks of
     * the pen, clouds and earlier shores belong to the nearer one, and the marks are gone in the middle.
     */
    fun paint(scene: PaintScene, camera: PaintCamera, density: Float, from: PaintScene? = null, over: Float = 1f, rim: Float = PaintPlan.MARGIN) {
        isHushed = false
        dark = scene.palette.night
        // The rain, and what goes over into it, has the narrow one.
        this.rim = if (from == null && scene.air != null) rim else PaintPlan.MARGIN
        val other = from?.takeIf { over < 1f && it.air?.kind != scene.air?.kind }
        needed = emptySet()
        hours(listOfNotNull(scene.air, other?.air))
        when {
            // One layer goes over into another: the one below is whole, and the other lies on it as far as it is there.
            other != null && scene.air == null -> {
                rain(scene, camera, density, null, 1f)
                air(other, camera, density, 1 - over)
            }
            other != null -> {
                if (other.air == null) rain(other, camera, density, null, 1f) else air(other, camera, density, 1f)
                air(scene, camera, density, over)
            }
            scene.air != null -> air(scene, camera, density, 1f, from, over)
            else -> rain(scene, camera, density, from, over)
        }
        this.camera = camera
    }

    /** The picture into which everything is painted, pooled across MARGIN/ROAM transitions to avoid GPU alloc thrash. */
    private fun canvas(p: PaintPlan, density: Float): Texture {
        val w = (p.width * density).roundToInt()
        val h = (p.height * density).roundToInt()
        picture?.let { if (it.width == w && it.height == h) return it }
        val idx = picturePool.indexOfFirst { it.width == w && it.height == h }
        val next = if (idx >= 0) picturePool.removeAt(idx) else texture(w, h, GLES30.GL_RGBA8, 4, true)
        picture?.let { old ->
            picturePool.add(0, old)
            while (picturePool.size > 2) free(listOf(picturePool.removeAt(picturePool.lastIndex)))
        }
        picture = next
        return next
    }

    /**
     * A layer of the air, [share] of it over what is there. As with the rain all that is broad is laid once a cell of the net, and the brush reads that:
     * whatever the layer, only its numbers, its [AirInks] and its hairs differ.
     */
    private fun air(scene: PaintScene, camera: PaintCamera, density: Float, share: Float, from: PaintScene? = null, over: Float = 1f) {
        val layer = scene.air ?: return
        val p = PaintPlan(camera, rim)
        val out = canvas(p, density)
        val cloudy = layer.kind == PaintAir.Kind.CLOUD
        val wantedSize = if (cloudy) 3 else 2
        val net = airNet.firstOrNull()?.takeIf { it.width == p.columns && it.height == p.rows && airNet.size == wantedSize }?.let { airNet } ?: run {
            val poolIdx = airNetPool.indexOfFirst { it.size == wantedSize && it[0].width == p.columns && it[0].height == p.rows }
            val next = if (poolIdx >= 0) airNetPool.removeAt(poolIdx) else {
                fun net(finer: Int) = texture(p.columns * finer, p.rows * finer, GLES30.GL_RGBA16F, 8, true)
                listOf(net(1), net(1)) + if (cloudy) listOf(net(FINER)) else emptyList()
            }
            if (airNet.isNotEmpty()) {
                airNetPool.add(0, airNet)
                while (airNetPool.size > 2) free(airNetPool.removeAt(airNetPool.lastIndex))
            }
            laid = null
            next.also { airNet = it }
        }
        if (layer.kind.wet) {
            storm(scene, layer, camera, p, net, from, over)
            return brush(scene, layer, strokes(scene, layer, p, camera, out), p, out, net, share)
        }
        val minutes = layer.minutes.filter { (m, _) -> m.a in hours }
        // Until its numbers are there, and beneath the first that come softly, it is paper with the grain it has under the rain.
        if (minutes.firstOrNull()?.second != 1f) {
            net.forEach(::clear)
            laid = null
            brush(scene, layer, null, p, out, net, share)
        }
        for ((minute, there) in minutes) {
            lay(layer, minute, p, net)
            brush(scene, layer, hairs(scene, minute, p, camera, out), p, out, net, there * share)
        }
    }

    private fun inks(layer: PaintAir) = layer.kind.inks.let { if (dark) it.night ?: it else it }

    /** What is broad in [minute] of a layer, onto the net. */
    private fun lay(layer: PaintAir, minute: AirMinute, p: PaintPlan, net: List<Texture>) {
        val key = listOf(minute, inks(layer), layer.celsius, p.camera, p.rim)
        if (laid == key) return
        laid = key
        val here = hours.getValue(minute.a)
        val next = minute.b?.takeIf { minute.over > 0f }?.let { hours[it] }
        lay(layer, p, net, here.numbers, next?.numbers, minute.over, minute.a.ground.place(p), inks(layer).ladder(minute.a.ground.zoom, layer.celsius), inks(layer).at)
        if (net.size > 2) clouds(minute, here, next, p, net[2])
    }

    /** The storm that the radar sees, from the net on which the rain lies too. It flows from one list of scans into the next as the rain does. */
    private fun storm(scene: PaintScene, layer: PaintAir, camera: PaintCamera, p: PaintPlan, net: List<Texture>, from: PaintScene?, over: Float) {
        val n = net(p)
        if (netPlan?.sameNet(p) != true) n.keys.fill(null)
        netPlan = p
        laid = null
        val now = scene.timeline.at(scene.time)
        val before = if (from != null && over < 1f) from.timeline.at(from.time) else null
        needed = setOfNotNull(now?.a, now?.b, before?.a, before?.b)
        val both = listOf(n.rain, n.way)
        if (from != null && over < 1f) {
            field(p, before, both, null, null, 1f)
            field(p, now, both, null, null, over.coerceAtLeast(.004f))
        } else {
            field(p, now, both, null, null, 1f, scene.timeline.nobody)
        }
        val steps = checkNotNull(inks(layer).shores)
        val ladder = FloatArray(AirInks.STEPS) { if (it == 0) 0f else steps.number(PaintLevels.dbz(it / 2f)) }
        lay(layer, p, net, n.rain, n.way, 0f, floatArrayOf(0f, 0f, (1 / (PaintPlan.CELL * n.columns)).toFloat(), (1 / (PaintPlan.CELL * n.rows)).toFloat()), inks(layer).ladder(camera.zoom, false), ladder)
    }

    private fun lay(layer: PaintAir, p: PaintPlan, net: List<Texture>, here: Texture, next: Texture?, over: Float, ground: FloatArray, ladder: Ladder, at: FloatArray) {
        val inks = inks(layer)
        use(airLay).run {
            texture("u_here", here.id)
            texture("u_next", (next ?: here).id)
            texture("u_broad", broad.id)
            texture("u_fine", fine.id)
            put("u_net", p.paperX, p.paperY, PaintPlan.CELL.toFloat(), p.unit.toFloat())
            put("u_ground", *ground)
            put("u_ladder", ladder.step, ladder.from, if (ladder.swaps) 1f else 0f, if (next == null) 0f else over)
            put("u_mix", p.between)
            put("u_least", inks.least)
            put("u_wander", inks.wander)
            val strokes = inks.strokes(p.camera.zoom)
            put("u_brush", inks.brush[0], inks.brush[1] * strokes, inks.brush[2] * strokes)
            put("u_tone", inks.thread[1], max(inks.thread[2], inks.thread[1] + .01f), if (inks.shores == null) 0f else if (layer.kind.wet) 2f else 1f, if (layer.kind.wet || layer.kind == PaintAir.Kind.CLOUD) 1f else 0f)
            put("u_thin", inks.thin(p.camera.zoom))
            row("u_at", at)
            GLES30.glUniform3fv(at("u_coats"), AirInks.STEPS, inks.coats, 0)
        }
        aim(net.take(2))
        forget(2)
        sheet()
    }

    /** The clouds between two pictures of the satellites, onto a finer net. */
    private fun clouds(minute: AirMinute, here: Hour, next: Hour?, p: PaintPlan, to: Texture) {
        val a = minute.a.sky ?: return clear(to)
        val b = minute.b?.sky?.takeIf { next?.sky != null }
        use(sky).run {
            fun lay(name: String, t: Int, at: RadarBounds) {
                texture(name, t)
                put("${name}At", *p.place(at.west, at.south, at.east, at.north))
            }
            lay("u_here", checkNotNull(here.sky).id, a.bounds)
            lay("u_next", (next?.sky ?: here.sky).id, b?.bounds ?: a.bounds)
            val way = next?.way?.takeIf { b != null }
            lay("u_way", (way ?: still).id, b?.way?.bounds ?: a.bounds)
            put("u_middle", p.halfColumns * FINER.toFloat(), p.halfRows * FINER.toFloat())
            put("u_sky", *p.sky)
            put("u_time", if (b == null) 0f else minute.over, if (b == null) 0f else (b.time - a.time).toFloat(), if (way == null || b == null) 0f else (b.cell / 960).toFloat(), (PaintPlan.CELL / FINER * p.unit).toFloat())
            put("u_cell", (PaintPlan.CELL / FINER).toFloat())
        }
        aim(listOf(to))
        forget(1)
        sheet()
    }

    private fun clear(t: Texture) {
        aim(listOf(t))
        GLES30.glClearBufferfv(GLES30.GL_COLOR, 0, ZERO4, 0)
    }

    /**
     * The hairs of [minute] over the whole picture, null when it has none: ink in red, lifted in green. They are soft enough that [HAIR] dots a dp
     * show all of them, which costs the chip little more than half. From one hour to the next they change over in the middle of it, for in most minutes one
     * set of them is all the chip should have to draw.
     */
    private fun hairs(scene: PaintScene, minute: AirMinute, p: PaintPlan, camera: PaintCamera, out: Texture): Texture? {
        val next = if (minute.b == null) 0f else PaintTimeline.smooth(.35f, .65f, minute.over)
        val sets = listOfNotNull(minute.a to 1 - next, minute.b?.let { it to next })
            .filter { (h, there) -> there > 0f && (h.hairs?.corners ?: 0) > 0 && h in hours }
        if (sets.isEmpty()) return null
        val part = min(1f, HAIR * p.width / out.width)
        val wide = (out.width * part).roundToInt()
        val high = (out.height * part).roundToInt()
        val to = hairs?.takeIf { it.width == wide && it.height == high } ?: run {
            hairs?.let { free(listOf(it)) }
            texture(wide, high, GLES30.GL_RG8, 2, true).also { hairs = it }
        }
        aim(listOf(to))
        GLES30.glClearBufferfv(GLES30.GL_COLOR, 0, ZERO4, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_COLOR)
        for ((hour, there) in sets) {
            use(hair).run {
                put("u_move", *hour.ground.move(camera))
                put("u_view", p.width / wide, -p.width / 2, p.height / 2, p.unit.toFloat())
                put("u_half", p.width / 2, p.height / 2)
                put("u_sway", scene.blown, there, PaintHairs.PACE)
            }
            val on = hours.getValue(hour)
            if (on.hairs == 0) {
                val number = IntArray(1)
                GLES30.glGenBuffers(1, number, 0)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, number[0])
                val data = checkNotNull(hour.hairs).data
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.capacity(), data.duplicate().rewind(), GLES30.GL_STATIC_DRAW)
                on.hairs = number[0]
            } else GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, on.hairs)
            for ((i, size) in intArrayOf(4, 2, 4).withIndex()) {
                GLES30.glEnableVertexAttribArray(i)
                GLES30.glVertexAttribPointer(i, size, if (i == 2) GLES30.GL_BYTE else GLES30.GL_SHORT, false, PaintHairs.EACH, i * 4 + min(i, 1) * 4)
            }
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, checkNotNull(hour.hairs).corners)
            for (i in 0..2) GLES30.glDisableVertexAttribArray(i)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
        return to
    }

    /** The lightning of the last two hours before the minute that is shown, as large as the picture and true to the dot; null when there is none. */
    private fun strokes(scene: PaintScene, layer: PaintAir, p: PaintPlan, camera: PaintCamera, out: Texture): Texture? {
        val s = layer.strokes?.takeIf { it.count > 0 } ?: return null
        val held = strokes?.takeIf { it.first === s } ?: run {
            strokes?.let { GLES30.glDeleteBuffers(1, intArrayOf(it.second), 0) }
            val number = IntArray(1)
            GLES30.glGenBuffers(1, number, 0)
            val data = ByteBuffer.allocateDirect(s.data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(s.data)
            data.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, number[0])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, s.data.size * 4, data, GLES30.GL_STATIC_DRAW)
            (s to number[0]).also { strokes = it }
        }
        val to = sparks?.takeIf { it.width == out.width && it.height == out.height } ?: run {
            sparks?.let { free(listOf(it)) }
            texture(out.width, out.height, GLES30.GL_RGBA8, 4, false).also { sparks = it }
        }
        aim(listOf(to))
        GLES30.glClearBufferfv(GLES30.GL_COLOR, 0, ZERO4, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendEquation(GLES30.GL_MAX)
        use(strike).run {
            put("u_from", (camera.x - s.x).toFloat(), (camera.y - s.y).toFloat(), camera.scale.toFloat(), ((scene.time - s.time) / 60).toFloat())
            put("u_turn", *p.turned)
            put("u_half", p.width / 2, p.height / 2)
            put("u_dot", dot(camera.zoom), p.width / out.width)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, held.second)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, PaintStrokes.EACH, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glVertexAttribDivisor(0, 1)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, s.count)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBlendEquation(GLES30.GL_FUNC_ADD)
        GLES30.glDisable(GLES30.GL_BLEND)
        return to
    }

    private fun brush(scene: PaintScene, layer: PaintAir, hairs: Texture?, p: PaintPlan, out: Texture, net: List<Texture>, share: Float) {
        val inks = inks(layer)
        val ladder = inks.ladder(layer.minutes.firstOrNull()?.first?.a?.ground?.zoom ?: p.camera.zoom, layer.celsius)
        val shores = inks.shores
        val thin = if (shores != null) inks.thin(p.camera.zoom) else 1f
        val cloudy = layer.kind == PaintAir.Kind.CLOUD
        use(if (cloudy) cloud else air).run {
            texture("u_lie", net[0].id)
            texture("u_wash", net[1].id)
            texture("u_fine", fine.id)
            put("u_view", p.width / out.width, -p.width / 2, p.height / 2, p.unit.toFloat())
            put("u_turn", *p.turned)
            put("u_net", p.paperX, p.paperY, (1 / (PaintPlan.CELL * p.columns)).toFloat(), (1 / (PaintPlan.CELL * p.rows)).toFloat())
            put("u_mix", p.between)
            put("u_calm", p.calm)
            put("u_share", share)
            put("u_pale", *FloatArray(3) { inks.pale[it] * thin })
            put("u_deep", *FloatArray(3) { inks.deep[it] * thin })
            if (cloudy) {
                texture("u_cloud", net[2].id)
                put("u_thick", .6f + 2.4f * PaintTimeline.smooth(5f, 8.5f, p.camera.zoom.toFloat()), inks.tex[0])
            } else {
                texture("u_hairs", (hairs ?: still).id)
                put("u_ladder", ladder.step, ladder.from, if (ladder.swaps) 1f else 0f, 0f)
                put("u_rim", *inks.rim)
                put("u_tex", *inks.tex)
                put("u_dots", 1f / out.width, 1f / out.height)
                whole("u_shores", shores?.coats?.size ?: 0)
                fours("u_shore", FloatArray(AirInks.COATS * 4) { shores?.coats?.getOrNull(it / 4)?.get(it % 4) ?: 0f })
                put("u_widest", *(shores?.widest ?: FloatArray(2)))
                put("u_thread", if (hairs == null) 0f else if (shores != null) 1f else inks.thread[0] * inks.thin(p.camera.zoom), inks.thread[1], inks.thread[2])
            }
            put("u_noRadarInk", *scene.palette.noRadar)
            put("u_paper", *scene.palette.paper)
            put("u_ring", *(scene.gaps.firstNotNullOfOrNull { it.on(p.camera, p.rim) } ?: floatArrayOf(1e5f, 1e5f, 1f, 1f)))
        }
        aim(listOf(out))
        if (share >= 1f) {
            forget(1)
        } else {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE)
        }
        sheet()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** What is shown of the layers goes onto the chip once, and what is not shown any more leaves it. */
    private fun hours(airs: List<PaintAir>) {
        val wanted = airs.flatMap { a -> a.minutes.flatMap { (m, _) -> listOfNotNull(m.a, m.b) } }
        for ((hour, on) in hours.filterKeys { k -> wanted.none { it === k } }) {
            free(on.all)
            if (on.hairs != 0) GLES30.glDeleteBuffers(1, intArrayOf(on.hairs), 0)
            hours.remove(hour)
        }
        if (airs.none { it.kind.wet }) {
            strokes?.let { GLES30.glDeleteBuffers(1, intArrayOf(it.second), 0) }
            sparks?.let { free(listOf(it)) }
            strokes = null
            sparks = null
        }
        if (airs.isEmpty()) {
            if (airNet.isNotEmpty()) free(airNet)
            hairs?.let { free(listOf(it)) }
            airNet = emptyList()
            hairs = null
            laid = null
        }
        for (h in wanted) hours.getOrPut(h) {
            val t = texture(h.ground.columns, h.ground.rows, GLES30.GL_RGBA16F, 8, true)
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, t.width, t.height, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, h.packed.duplicate().rewind())
            check("An hour of the air")
            Hour(t, h.sky?.let(::raw), h.sky?.way?.let { raw(it, true) })
        }
    }

    private fun rain(scene: PaintScene, camera: PaintCamera, density: Float, from: PaintScene?, over: Float) {
        val p = PaintPlan(camera)
        val old = net
        val n = net(p)
        if (old !== n || netPlan?.sameNet(p) != true) n.keys.fill(null)
        netPlan = p
        val now = scene.timeline.at(scene.time)
        val before = if (from != null && over < 1f) from.timeline.at(from.time) else null
        val other = from != null && over < 1f && from.time != scene.time
        val seen = if (from != null && other && over < .5f) from else scene
        val stands = if (other) abs(2 * over - 1) else 1f
        fun between(what: (PaintMoment) -> Float): Float {
            val b = now?.let(what) ?: 0f
            return if (before == null) b else what(before) * (1 - over) + b * over
        }
        needed = setOfNotNull(now?.a, now?.b, before?.a, before?.b)
        val made = scene.kinds?.let { k ->
            kinds?.takeIf { it.first === k }?.second ?: kinds(k)
        }
        val kindsAt = scene.kinds?.pixels?.bounds
        val both = listOf(n.rain, n.way)
        if (from != null && over < 1f) {
            field(p, before, both, made, kindsAt, 1f)
            field(p, now, both, made, kindsAt, over.coerceAtLeast(.004f))
        } else {
            field(p, now, both, made, kindsAt, 1f, scene.timeline.nobody)
        }
        val tides = PaintTides.at(seen.time, camera.zoom)
        val ages = FloatArray(3)
        tides.forEachIndexed { i, t ->
            if (t.strength <= .004f) return@forEachIndexed
            val m = seen.timeline.at(t.time) ?: return@forEachIndexed
            ages[i] = t.strength * stands
            // An earlier shore changes only when the net moves or the scans around it do.
            val key = listOf(t.time, m.a, m.b, scene.kinds)
            if (n.keys[t.slot] != key) {
                field(p, m, listOf(n.was[t.slot]), made, kindsAt, 1f)
                n.keys[t.slot] = key
            }
        }
        val least = LEAST_FAR + (LEAST_NEAR - LEAST_FAR) * p.near
        val minutes = seen.time / 60
        val ahead = between { it.ahead }
        val round = PaintPlan.round(p.whole)
        val finer = PaintPlan.round(p.whole + 1)
        use(lay).run {
            texture("u_rain", n.rain.id)
            texture("u_way", n.way.id)
            for (i in 0..2) texture("u_was$i", n.was[tides[i].slot].id)
            texture("u_broad", broad.id)
            put("u_net", p.paperX, p.paperY, PaintPlan.CELL.toFloat(), p.unit.toFloat())
            put("u_mix", p.between)
            put("u_near", p.near)
            put("u_reach", p.reach)
            put("u_least", least)
            put("u_drift", (minutes / round).mod(1.0).toFloat(), (minutes / finer).mod(1.0).toFloat(), round.toFloat(), finer.toFloat())
        }
        aim(n.lay)
        forget(4)
        sheet()
        val out = canvas(p, density)
        val gaps = scene.gaps.mapNotNull { it.on(camera) }.take(GAPS)
        val where = FloatArray(GAPS * 4)
        gaps.forEachIndexed { i, g -> g.copyInto(where, i * 4) }
        val netX = (1 / (PaintPlan.CELL * n.columns)).toFloat()
        val netY = (1 / (PaintPlan.CELL * n.rows)).toFloat()
        val pal = scene.palette
        use(paint).run {
            listOf("u_rain", "u_was", "u_wave", "u_wash").forEachIndexed { i, name -> texture(name, n.lay[i].id) }
            texture("u_fine", fine.id)
            texture("u_broad", broad.id)
            put("u_view", p.width / out.width, -p.width / 2, p.height / 2, p.unit.toFloat())
            put("u_turn", *p.turned)
            put("u_net", p.paperX, p.paperY, netX, netY)
            put("u_mix", p.between)
            put("u_near", p.near)
            put("u_law", p.calm, PaintPlan.gain(camera.zoom), PaintPlan.cool(camera.zoom))
            put("u_least", least)
            put("u_stray", .92f * p.stray, 1.3f * p.stray + 1, NO_NEWS, between { it.told })
            put("u_ages", ages[0], ages[1], ages[2], ahead)
            put("u_paper", *pal.paper)
            put("u_rainInk", *pal.rain)
            put("u_snowInk", *pal.snow)
            put("u_iceInk", *pal.ice)
            put("u_heavyInk", *pal.warm)
            put("u_worstInk", *pal.worst)
            put("u_noRadarInk", *pal.noRadar)
            put("u_coats", *pal.coats)
            put("u_calmCoats", *pal.calmCoats)
            put("u_warm", *pal.warmLevels)
            put("u_thick", *pal.thick)
            row("u_snowAt", PaintLevels.snowAt)
            row("u_iceAt", PaintLevels.iceAt)
            whole("u_gaps", gaps.size)
            fours("u_gap", where)
        }
        aim(listOf(out))
        forget(1)
        sheet()
        if (now != null || before != null) {
            val anyIce = scene.kinds != null
            val anySnow = anyIce ||
                (now?.a?.let { sheets[it]?.hasSnow } == true) ||
                (now?.b?.let { sheets[it]?.hasSnow } == true) ||
                (before?.a?.let { sheets[it]?.hasSnow } == true) ||
                (before?.b?.let { sheets[it]?.hasSnow } == true)
            marks(p, n, pal, gaps.size, where, netX, netY, minutes, ahead, stands, anySnow, anyIce)
        }
    }

    private fun kinds(k: PaintKinds): Texture {
        kinds?.let { free(listOf(it.second)) }
        val t = raw(k.pixels, true)
        kinds = k to t
        return t
    }

    private fun marks(p: PaintPlan, n: Net, pal: PaintPalette, gaps: Int, where: FloatArray, netX: Float, netY: Float, minutes: Double, ahead: Float, stands: Float, anySnow: Boolean, anyIce: Boolean) {
        GLES30.glEnable(GLES30.GL_BLEND)
        // The picture stays without a hole; the pen only touches its colours.
        GLES30.glColorMask(true, true, true, false)
        val small = PaintTimeline.smooth(.1f, .9f, p.between)
        val m = use(mark)
        m.texture("u_rain", n.lay[0].id)
        m.texture("u_way", n.way.id)
        m.put("u_turn", *p.turned)
        m.put("u_calm", p.calm)
        m.put("u_net", ahead, stands, netX, netY)
        m.put("u_view", p.width / 2, p.height / 2, 0f, 0f)
        m.whole("u_gaps", gaps)
        m.fours("u_gap", where)
        m.put("u_pen", *pal.pen)
        m.put("u_penWorst", *pal.penWorst)
        m.put("u_penIce", *pal.penIce)
        m.put("u_paper", *pal.paper)
        m.put("u_rimInk", *pal.rim)
        m.put("u_strength", .62f - .07f * p.near)
        val far = if (p.near > 0) p.near else -((8.5 - p.camera.zoom) / 4.5).coerceIn(0.0, 1.0).toFloat()
        for (kind in 0..2) {
            if (kind == 1 && !anySnow) continue
            if (kind == 2 && !anyIce) continue
            if (kind == 1) GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            else GLES30.glBlendFunc(GLES30.GL_DST_COLOR, GLES30.GL_ZERO)
            m.whole("u_kind", kind)
            m.row("u_at", if (kind == 2) PaintLevels.iceAt else PaintLevels.snowAt)
            for (half in 0..1) {
                val share = if (half == 1) small else 1 - small
                if (share <= .001f) continue
                val s = p.squares(SQUARES[kind] / (1 + half))
                val round = PaintPlan.round(p.whole + half)
                GLES30.glUniform4i(m.at("u_squares"), s.across, s.down, s.firstX, 0)
                m.whole("u_row", s.firstY)
                m.put("u_ground", s.x, s.y, s.size, p.unit.toFloat())
                m.put("u_share", share, (minutes / round).mod(1.0).toFloat(), round.toFloat(), far)
                GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, s.across * s.down)
            }
        }
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glColorMask(true, true, true, true)
    }

    /**
     * The picture into the window that is current. [land]: the map's own picture (an external texture) with its matrix, 0
     * for none. [camera]: the one that picture was drawn with. [scene]: what is painted there, [over] of the way from [from].
     */
    fun show(camera: PaintCamera, width: Int, height: Int, land: Int, matrix: FloatArray, scene: PaintScene, inking: PaintInking = PaintInking.None, from: PaintScene? = null, over: Float = 1f) {
        val out = picture ?: return
        val palette = scene.palette
        val bar = scene.bar
        val painted = PaintPlan(this.camera ?: camera, rim)
        val soft = if (palette.night) hushed(out, out.width / painted.width) else null
        val dot = height / camera.height
        val lines = PaintLines.of(camera, inking, dot)
        val hatched = hatches(lines)
        val f = PaintPlan.fit(camera, this.camera ?: camera, rim)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        boundFbo = 0
        GLES30.glViewport(0, 0, width, height)
        use(if (palette.night) printNight else print).run {
            texture("u_paint", out.id)
            if (soft != null) {
                texture("u_wet", soft[0].id)
                texture("u_mist", soft[1].id)
                texture("u_fine", fine.id)
                texture("u_broad", broad.id)
                put("u_sheet", *painted.sheet)
                put("u_sheetAt", (painted.paperX + painted.middleX).toFloat(), (painted.paperY + painted.middleY).toFloat())
                put("u_mix", painted.between)
                put("u_high", height.toFloat())
                put("u_layers", night(scene.air?.kind), night((from ?: scene).air?.kind), if (from == null) 1f else over)
            }
            texture("u_land", land, GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
            GLES30.glUniformMatrix4fv(at("u_ink"), 1, false, matrix, 0)
            put("u_fit", f[0], f[1], f[2], f[3])
            put("u_fitAt", f[4], f[5])
            put("u_paper", *palette.paper)
            put("u_hasLand", if (land == 0) 0f else 1f)
            put("u_glaze", 1f)
            put("u_bar", height - (bar + SOFT) * dot, height - (bar - SOFT) * dot, if (bar > 0) FAINT else 1f)
            put("u_hatched", lines?.strength ?: 0f, lines?.over ?: 1f)
            if (lines != null && hatched != null) {
                texture("u_hatch", hatched.second.id)
                texture("u_hatchOld", hatched.first.id)
                put("u_ground", *lines.spread)
                put("u_hatchAt", *lines.newAt)
                put("u_hatchOldAt", *lines.oldAt)
                put("u_hatchDp", *lines.dp)
                put("u_past", *lines.past)
                put("u_ruling", *lines.ruling)
                put("u_band", lines.band)
                put("u_yields", from?.let { it.yields + (scene.yields - it.yields) * over } ?: scene.yields)
                put("u_hatchInk", *palette.hatch)
            }
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, corners)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
    }

    /** What the night's print must know of the paint about every dot. It changes only with the paint, and is a few thousandths of its size. */
    private fun hushed(out: Texture, dot: Float): List<Texture> {
        if (isHushed && hushed.isNotEmpty()) return hushed
        val sizes = HUSHED.map { (cell, _) -> max(1, (out.width / dot / cell).roundToInt()) to max(1, (out.height / dot / cell).roundToInt()) }
        if (hushed.map { it.width to it.height } != sizes) {
            free(hushed)
            hushed = sizes.map { (w, h) -> texture(w, h, GLES30.GL_RGBA8, 4, true) }
        }
        var loud = out
        for ((to, tap) in hushed.zip(HUSHED.map { it.second })) {
            use(hush).run {
                texture("u_loud", loud.id)
                put("u_tap", 1f / to.width, 1f / to.height, tap * dot / out.width, tap * dot / out.height)
            }
            aim(listOf(to))
            forget(1)
            sheet()
            loud = to
        }
        isHushed = true
        return hushed
    }

    /** The two pictures of hatched ground on the chip. What is no longer shown is let go, so that without a warning nothing is held. */
    private fun hatches(lines: PaintLines?): Pair<Texture, Texture>? {
        val all = hatches.entries.iterator()
        while (all.hasNext()) {
            val (hatch, t) = all.next()
            if (lines != null && (hatch === lines.old || hatch === lines.new)) continue
            free(listOf(t))
            all.remove()
        }
        if (lines == null) return null
        return hatches.getOrPut(lines.old) { raw(lines.old) } to hatches.getOrPut(lines.new) { raw(lines.new) }
    }

    private fun raw(h: PaintHatch): Texture {
        val t = texture(h.ground.columns, h.ground.rows, GLES30.GL_RG16F, 4, true)
        val data = ByteBuffer.allocateDirect(h.far.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(h.far)
        data.position(0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE15)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, t.width, t.height, GLES30.GL_RG, GLES30.GL_FLOAT, data)
        return t
    }

    /** Keeps only what the picture on the screen needs. */
    fun spare() {
        halves.entries.removeAll { (s, h) -> (s !== making).also { if (it) free(h.all) } }
        way = null
        if (picturePool.isNotEmpty()) {
            free(picturePool)
            picturePool.clear()
        }
        if (airNetPool.isNotEmpty()) {
            for (l in airNetPool) free(l)
            airNetPool.clear()
        }
        val all = sheets.values.iterator()
        while (all.hasNext()) {
            val s = all.next()
            if (s.scan in needed) continue
            free(s.all)
            all.remove()
        }
    }

    companion object {
        private val DRAW_BUFFERS = Array(5) { n -> IntArray(n) { GLES30.GL_COLOR_ATTACHMENT0 + it } }
        private val ZERO4 = FloatArray(4)

        /** True if any pixel carries a non-zero snow channel (channel 1 of RGB scan crops). */
        private fun containsSnow(p: RadarPixels): Boolean {
            if (p.channels < 3) return false
            val step = p.channels
            val bytes = p.pixels
            var i = 1
            val end = bytes.size
            while (i < end) {
                if (bytes[i].toInt() != 0) return true
                i += step
            }
            return false
        }
        /** Dots for a dp in the picture of the hairs. */
        private const val HAIR = 1.5f
        private const val LEVELS = 6
        /** Degrees over which the near picture fades into the national one, as in [PaintReader]. */
        private const val RIM = .06
        const val GAPS = 12
        /** The two blurred sheets of the night: dp of one of their dots, and dp from one reading to the next. */
        private val HUSHED = listOf(3f to .93f, 6f to 5.2f)

        /** Under which number `printnight.frag` knows a layer. */
        fun night(kind: PaintAir.Kind?) = when (kind) {
            null -> 0f
            PaintAir.Kind.WIND -> 1f
            PaintAir.Kind.CLOUD -> 2f
            PaintAir.Kind.SNOW -> 3f
            PaintAir.Kind.WARMTH -> 4f
            PaintAir.Kind.SMOKE -> 5f
            PaintAir.Kind.STORM -> 6f
        }
        /** Cells of the clouds' net to one of the other. */
        private const val FINER = 3

        /** dp of half an old stroke of lightning: from afar they must not run together, and close by a finger looks for one. */
        fun dot(zoom: Double) = .62f + .23f * PaintTimeline.smooth(4.5f, 6f, zoom.toFloat()) + .4f * PaintTimeline.smooth(7f, 8.5f, zoom.toFloat())
        /** What is left of the land's ink under the system's clock, and dp over which it comes back. */
        const val FAINT = .3f
        private const val SOFT = 3f
        /** Where it is not said how far the server's picture reaches, it reaches everywhere. */
        private val NOWHERE = RadarBounds(-180.0, -85.0, 180.0, 85.0)
        /** Scans made ahead of the running weather. */
        private const val AHEAD = 2
        /** Bytes of scans that may lie ready. */
        const val SHEETS = 34 * 1024 * 1024
        /** A finer sheet than this shows nothing more. */
        private const val LARGEST = 1024 * 1360
        private const val LEAST_FAR = .012f
        private const val LEAST_NEAR = .0016f
        /** Half a dBZ and a bit: where the rain is so even, no edge is truer than another. */
        private const val NO_NEWS = .10f
        /** Units of the pen's squares: strokes, flecks, ticks. */
        private val SQUARES = doubleArrayOf(16.0, 8.0, 20.0)

        private val SHARED = Regex("(?m)^//\\+ (\\S+)$")

        /** A shader with what it shares with others: each line of it that says `//+ name` stands for that file. */
        fun whole(name: String, text: (String) -> String) = text(name).replace(SHARED) { text(it.groupValues[1]).trimEnd() }

        fun samplers(text: String) = Regex("""uniform (?:highp )?sampler(?:2D|ExternalOES) ([^;]+);""").findAll(text)
            .flatMap { it.groupValues[1].split(",") }.map { it.trim() }.toList()

        /** What this phone lacks, null if nothing. */
        fun lacking(extensions: String, size: Int): String? {
            val has = extensions.split(' ')
            return when {
                "GL_OES_EGL_image_external" !in has -> "Cannot take the map's picture"
                "GL_EXT_color_buffer_half_float" !in has && "GL_EXT_color_buffer_float" !in has -> "Cannot paint half floats"
                size < 4096 -> "Textures of only $size"
                else -> null
            }
        }

        /** How large the sheet of a scan is: as fine as its finest radar, within limits. */
        fun size(s: PaintScan): Pair<Int, Int> {
            var w = s.wide.width.toDouble()
            var h = s.wide.height.toDouble()
            val at = requireNotNull(s.wide.bounds)
            s.local?.bounds?.let {
                val finer = (at.east - at.west) / w / ((it.east - it.west) / requireNotNull(s.local).width)
                val k = max(1.0, min(finer, min(1024 / w, 1024 / h)))
                w *= k
                h *= k
            }
            val k = min(1.0, sqrt(LARGEST / (w * h)))
            return (w * k).roundToInt().coerceAtLeast(1) to (h * k).roundToInt().coerceAtLeast(1)
        }

        /** Place in [a] (0 to 1, from the north-west) -> place in [b]: xy + p * zw. */
        fun within(a: RadarBounds, b: RadarBounds) = floatArrayOf(
            ((a.west - b.west) / (b.east - b.west)).toFloat(), ((b.north - a.north) / (b.north - b.south)).toFloat(),
            ((a.east - a.west) / (b.east - b.west)).toFloat(), ((a.north - a.south) / (b.north - b.south)).toFloat(),
        )
    }
}
