package zone.disinfo.wx.city.press

import android.opengl.GLES30
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import zone.disinfo.wx.print.ChipRefused

/**
 * The few things the press asks of OpenGL ES 3, and a count of what lies on the chip. It belongs to one thread and to the context that is
 * current there. Nothing here ever copies one texture into another, and there are no layers: pictures broke over both on real phones.
 */
internal class PressChip(/** Where programs lie that were compiled before. */ private val shelf: ProgramShelf? = null) {
    class Texture(val id: Int, val width: Int, val height: Int, val bytes: Int) {
        var isGone = false
    }

    class Program(val id: Int, val name: String, val units: List<String>, val shaders: List<Int>, /** Under which it is to be kept; null if it is, or if nothing is. */ var key: String? = null) {
        private val places = HashMap<String, Int>(32)
        private val unitBySampler = HashMap<String, Int>(units.size * 2).apply {
            units.forEachIndexed { i, sampler -> put(sampler, i) }
        }
        fun unitOf(sampler: String): Int = unitBySampler[sampler] ?: -1
        fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
        fun one(name: String, v: Int) = GLES30.glUniform1i(at(name), v)
        fun one(name: String, v: Float) = GLES30.glUniform1f(at(name), v)
        fun two(name: String, a: Int, b: Int) = GLES30.glUniform2i(at(name), a, b)
        fun two(name: String, a: Float, b: Float) = GLES30.glUniform2f(at(name), a, b)
        fun three(name: String, v: FloatArray, count: Int = 1) = GLES30.glUniform3fv(at(name), count, v, 0)
        fun four(name: String, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(at(name), a, b, c, d)
        fun four(name: String, v: FloatArray, count: Int = 1) = GLES30.glUniform4fv(at(name), count, v, 0)
        fun numbers(name: String, v: IntArray) = GLES30.glUniform1iv(at(name), v.size, v, 0)
    }

    /** Bytes of all textures that lie on the chip, and the most there ever were. */
    var bytes = 0L
        private set
    var most = 0L
        private set

    private var frame = 0
    /** What is held in [frame] now. */
    private val held = IntArray(TARGETS)
    /** Kinds of targets that this chip has said it can print into, packed as a bitmask (zero allocation). */
    private val checked = HashSet<Int>()
    private var currentProgram = 0
    private val one = IntArray(1)
    private var transfer: ByteBuffer = direct(0)

    fun open() {
        fun limit(what: Int) = one.also { GLES30.glGetIntegerv(what, it, 0) }[0]
        if (limit(GLES30.GL_MAX_TEXTURE_IMAGE_UNITS) < 16) throw ChipRefused("No 16 texture units")
        if (limit(GLES30.GL_MAX_TEXTURE_SIZE) < 4096) throw ChipRefused("No textures of 4096")
        GLES30.glGenFramebuffers(1, one, 0)
        frame = one[0]
        // No corner is ever loaded, but some chips want an array that is not nought.
        GLES30.glGenVertexArrays(1, one, 0)
        GLES30.glBindVertexArray(one[0])
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        // Dithering puts specks into masks.
        GLES30.glDisable(GLES30.GL_DITHER)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    /* ---------------------------------------------------------------- textures */

    private fun texture(w: Int, h: Int, inside: Int, data: Buffer?, smooth: Boolean, wrap: Int): Texture {
        GLES30.glGenTextures(1, one, 0)
        val id = one[0]
        val format = if (inside == GLES30.GL_R8) GLES30.GL_RED else GLES30.GL_RGBA
        val type = if (inside == GLES30.GL_RGBA32F) GLES30.GL_FLOAT else GLES30.GL_UNSIGNED_BYTE
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, inside, w, h, 0, format, type, data)
        val filter = if (smooth) GLES30.GL_LINEAR else GLES30.GL_NEAREST
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
        val size = w * h * when (inside) { GLES30.GL_R8 -> 1; GLES30.GL_RGBA32F -> 16; else -> 4 }
        bytes += size
        most = maxOf(most, bytes)
        return Texture(id, w, h, size)
    }

    /** One byte a dot. */
    fun grey(w: Int, h: Int, data: ByteArray, smooth: Boolean, wrap: Int = GLES30.GL_CLAMP_TO_EDGE): Texture {
        if (transfer.capacity() < data.size) transfer = direct(data.size)
        transfer.clear()
        transfer.put(data).flip()
        return texture(w, h, GLES30.GL_R8, transfer, smooth, wrap)
    }

    /** Four bytes a dot, read softly. */
    fun colours(w: Int, h: Int, data: ByteBuffer): Texture = texture(w, h, GLES30.GL_RGBA8, data, true, GLES30.GL_CLAMP_TO_EDGE)

    fun numbers(w: Int, h: Int, data: FloatArray): Texture = texture(w, h, GLES30.GL_RGBA32F, floats(data), false, GLES30.GL_CLAMP_TO_EDGE)

    fun refill(t: Texture, data: FloatBuffer) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, t.width, t.height, GLES30.GL_RGBA, GLES30.GL_FLOAT, data)
    }

    /** Something to print into; [single]: one byte a dot instead of four. It is read dot by dot, never softly. */
    fun sheet(w: Int, h: Int, single: Boolean = false): Texture = texture(w, h, if (single) GLES30.GL_R8 else GLES30.GL_RGBA8, null, false, GLES30.GL_CLAMP_TO_EDGE)

    fun free(t: Texture) {
        if (t.isGone) return
        t.isGone = true
        bytes -= t.bytes
        // What a frame that is not bound still holds would go on taking memory.
        if (t.id in held) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
            for (i in held.indices) if (held[i] == t.id) hold(i, 0)
        }
        one[0] = t.id
        GLES30.glDeleteTextures(1, one, 0)
    }

    /** Lets go of the memory through which pictures went to the chip: it is as large as the largest of them. */
    fun rest() {
        transfer = direct(0)
    }

    /* ---------------------------------------------------------------- programs */

    /**
     * Gives the text to the chip without waiting: many chips make several programs at once. [finish] asks what became of it.
     */
    fun program(name: String, vertex: String, fragment: String, asks: List<String> = emptyList()): Program {
        val key = shelf?.takeIf { keeps }?.key(chip, vertex, fragment)
        if (key != null) kept(name, key, fragment, asks)?.let { return it }
        val id = GLES30.glCreateProgram()
        if (key != null) GLES30.glProgramParameteri(id, GLES30.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GLES30.GL_TRUE)
        val shaders = listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment).map { (kind, text) ->
            GLES30.glCreateShader(kind).also {
                GLES30.glShaderSource(it, text)
                GLES30.glCompileShader(it)
                GLES30.glAttachShader(id, it)
            }
        }
        GLES30.glLinkProgram(id)
        val units = if (asks.isEmpty()) PressPrograms.samplers(fragment) else PressPrograms.samplers(fragment) + asks
        return Program(id, name, units, shaders, key).also { if (key != null) unkept += it }
    }

    private val chip by lazy { listOf(GLES30.GL_VENDOR, GLES30.GL_RENDERER, GLES30.GL_VERSION).joinToString(" ") { GLES30.glGetString(it).orEmpty() } }
    /** Some chips give nothing back. */
    private val keeps by lazy { one[0] = 0; GLES30.glGetIntegerv(GLES30.GL_NUM_PROGRAM_BINARY_FORMATS, one, 0); one[0] > 0 }
    private val unkept = ArrayDeque<Program>()

    /** The program as it was compiled another time, or null. The chip may refuse it at any time, after an update of the system for one. */
    private fun kept(name: String, key: String, fragment: String, asks: List<String>): Program? {
        val it = shelf?.take(key) ?: return null
        val id = GLES30.glCreateProgram()
        GLES30.glProgramBinary(id, it.format, direct(it.bytes.size).put(it.bytes).flip(), it.bytes.size)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, one, 0)
        if (one[0] != 0) {
            val units = if (asks.isEmpty()) PressPrograms.samplers(fragment) else PressPrograms.samplers(fragment) + asks
            return Program(id, name, units, emptyList())
        }
        GLES30.glDeleteProgram(id)
        // A refusal is no fault of the press.
        while (GLES30.glGetError() != GLES30.GL_NO_ERROR) Unit
        shelf.drop(key)
        return null
    }

    /**
     * For a quiet moment after the first picture: takes the next compiled program back from the chip and gives what is to be written to [aside]. False if there is none left.
     */
    fun keepNext(aside: (() -> Unit) -> Unit): Boolean {
        val shelf = shelf ?: return false
        val p = unkept.removeFirstOrNull() ?: return false
        val key = p.key ?: return true
        p.key = null
        GLES30.glGetProgramiv(p.id, GLES30.GL_PROGRAM_BINARY_LENGTH, one, 0)
        val size = one[0]
        if (size <= 0) return true
        val bytes = direct(size)
        val format = IntArray(1)
        GLES30.glGetProgramBinary(p.id, size, one, 0, format, 0, bytes)
        if (GLES30.glGetError() != GLES30.GL_NO_ERROR || one[0] !in 1..size) return true
        val all = ByteArray(one[0]).also { bytes.position(0); bytes.get(it) }
        aside { shelf.keep(key, ProgramShelf.Kept(format[0], all)) }
        return true
    }

    fun finish(p: Program) {
        GLES30.glGetProgramiv(p.id, GLES30.GL_LINK_STATUS, one, 0)
        if (one[0] == 0) throw ChipRefused("${p.name}: ${p.shaders.joinToString(" ") { GLES30.glGetShaderInfoLog(it).orEmpty() }} ${GLES30.glGetProgramInfoLog(p.id)}")
        p.shaders.forEach(GLES30::glDeleteShader)
        use(p)
        p.units.forEachIndexed { i, sampler -> p.one(sampler, i) }
    }

    fun use(p: Program) {
        if (currentProgram == p.id) return
        currentProgram = p.id
        GLES30.glUseProgram(p.id)
    }

    fun bind(p: Program, sampler: String, t: Texture) {
        val unit = p.unitOf(sampler)
        check(unit >= 0) { "${p.name} reads no $sampler" }
        check(!t.isGone) { "${p.name} reads $sampler, which is gone" }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
    }

    /* ---------------------------------------------------------------- printing */

    /** Zero-allocation single-target aim. */
    fun aim(sheet: Texture) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        hold(0, sheet.id)
        hold(1, 0)
        hold(2, 0)
        GLES30.glDrawBuffers(1, OUTPUTS, 0)
        val mask = 1 or (if (sheet.bytes == sheet.width * sheet.height) 8 else 0)
        if (checked.add(mask)) {
            val e = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (e != GLES30.GL_FRAMEBUFFER_COMPLETE) throw ChipRefused("Cannot print into 1 sheets: 0x${Integer.toHexString(e)}")
        }
        GLES30.glViewport(0, 0, sheet.width, sheet.height)
    }

    /** What is printed from now on goes into [sheets], up to three at once. */
    fun aim(vararg sheets: Texture) {
        if (sheets.size == 1) return aim(sheets[0])
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        // One that is still held here from before could be the one that is read now.
        for (i in 0 until TARGETS) hold(i, sheets.getOrNull(i)?.id ?: 0)
        GLES30.glDrawBuffers(sheets.size, OUTPUTS, 0)
        var mask = sheets.size
        for (i in sheets.indices) if (sheets[i].bytes == sheets[i].width * sheets[i].height) mask = mask or (8 shl i)
        // Asked once for each kind: it makes some chips wait.
        if (checked.add(mask)) {
            val e = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (e != GLES30.GL_FRAMEBUFFER_COMPLETE) throw ChipRefused("Cannot print into ${sheets.size} sheets: 0x${Integer.toHexString(e)}")
        }
        GLES30.glViewport(0, 0, sheets[0].width, sheets[0].height)
    }

    private fun hold(i: Int, id: Int) {
        if (held[i] == id) return
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0 + i, GLES30.GL_TEXTURE_2D, id, 0)
        held[i] = id
    }

    /** What is printed from now on goes to the frame buffer [target], 0 for the glass. */
    fun aim(target: Int, w: Int, h: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target)
        GLES30.glViewport(0, 0, w, h)
    }

    /** Empties the sheets that [aim] named last. */
    fun empty(count: Int = 1) = repeat(count) { GLES30.glClearBufferfv(GLES30.GL_COLOR, it, NOUGHT, 0) }

    fun blend(on: Boolean) = if (on) GLES30.glEnable(GLES30.GL_BLEND) else GLES30.glDisable(GLES30.GL_BLEND)

    /** What of a sheet is written: its three colours, and its fourth number. */
    fun mask(colour: Boolean, alpha: Boolean) = GLES30.glColorMask(colour, colour, colour, alpha)

    fun draw(corners: Int = 4) = GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, corners)

    /** Draws in [bands] pieces, one under the other, and hands each to the chip by itself, so that other apps' pictures come in between. */
    fun drawInBands(w: Int, h: Int, bands: Int) {
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        for (i in 0 until bands) {
            val from = h * i / bands
            GLES30.glScissor(0, from, w, h * (i + 1) / bands - from)
            draw()
            GLES30.glFlush()
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    fun flush() = GLES30.glFlush()

    /** A picture on its way back from the chip. */
    class Reading(val width: Int, val height: Int, val buffer: Int, val sign: Long)

    /** Asks for what lies in the frame buffer that [aim] named last. Nobody waits for it: [taken] has it a picture or two later. */
    fun read(w: Int, h: Int): Reading {
        GLES30.glGenBuffers(1, one, 0)
        val buffer = one[0]
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, w * h * 4, null, GLES30.GL_STREAM_READ)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        return Reading(w, h, buffer, GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0))
    }

    /** False as long as the chip is still at it. */
    fun isThere(r: Reading): Boolean = GLES30.glClientWaitSync(r.sign, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, 0) != GLES30.GL_TIMEOUT_EXPIRED

    /** 4 bytes a dot, from the lowest row up; null if the chip would not. Once. */
    fun taken(r: Reading): ByteBuffer? {
        val size = r.width * r.height * 4
        GLES30.glDeleteSync(r.sign)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, r.buffer)
        val mine = (GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, size, GLES30.GL_MAP_READ_BIT) as? ByteBuffer)?.let { direct(size).put(it).flip() as ByteBuffer }
        if (mine != null) GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        one[0] = r.buffer
        GLES30.glDeleteBuffers(1, one, 0)
        return mine
    }

    fun check(what: String) {
        val e = GLES30.glGetError()
        if (e != GLES30.GL_NO_ERROR) throw ChipRefused("$what: GL error 0x${Integer.toHexString(e)}")
    }

    companion object {
        private const val TARGETS = 3
        private val OUTPUTS = IntArray(TARGETS) { GLES30.GL_COLOR_ATTACHMENT0 + it }
        private val NOUGHT = FloatArray(4)

        fun direct(size: Int): ByteBuffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())

        fun floats(a: FloatArray): FloatBuffer = direct(a.size * 4).asFloatBuffer().apply { put(a).flip() }
    }
}
