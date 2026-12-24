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
internal class PressChip {
    class Texture(val id: Int, val width: Int, val height: Int, val bytes: Int) {
        var isGone = false
    }

    class Program(val id: Int, val name: String, val units: List<String>, val shaders: List<Int>) {
        private val places = HashMap<String, Int>()
        fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
        fun one(name: String, v: Int) = GLES30.glUniform1i(at(name), v)
        fun one(name: String, v: Float) = GLES30.glUniform1f(at(name), v)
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
    fun program(name: String, vertex: String, fragment: String): Program {
        val id = GLES30.glCreateProgram()
        val shaders = listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment).map { (kind, text) ->
            GLES30.glCreateShader(kind).also {
                GLES30.glShaderSource(it, text)
                GLES30.glCompileShader(it)
                GLES30.glAttachShader(id, it)
            }
        }
        GLES30.glLinkProgram(id)
        return Program(id, name, PressPrograms.samplers(fragment), shaders)
    }

    fun finish(p: Program) {
        GLES30.glGetProgramiv(p.id, GLES30.GL_LINK_STATUS, one, 0)
        if (one[0] == 0) throw ChipRefused("${p.name}: ${p.shaders.joinToString(" ") { GLES30.glGetShaderInfoLog(it).orEmpty() }} ${GLES30.glGetProgramInfoLog(p.id)}")
        p.shaders.forEach(GLES30::glDeleteShader)
        GLES30.glUseProgram(p.id)
        p.units.forEachIndexed { i, sampler -> p.one(sampler, i) }
    }

    fun use(p: Program) = GLES30.glUseProgram(p.id)

    fun bind(p: Program, sampler: String, t: Texture) {
        val unit = p.units.indexOf(sampler)
        check(unit >= 0) { "${p.name} reads no $sampler" }
        check(!t.isGone) { "${p.name} reads $sampler, which is gone" }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
    }

    /* ---------------------------------------------------------------- printing */

    /** What is printed from now on goes into [sheets], up to three at once. */
    fun aim(vararg sheets: Texture) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        // One that is still held here from before could be the one that is read now.
        for (i in 0 until TARGETS) GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0 + i, GLES30.GL_TEXTURE_2D, sheets.getOrNull(i)?.id ?: 0, 0)
        GLES30.glDrawBuffers(sheets.size, OUTPUTS, 0)
        GLES30.glViewport(0, 0, sheets[0].width, sheets[0].height)
    }

    /** What is printed from now on goes to the frame buffer [target], 0 for the glass. */
    fun aim(target: Int, w: Int, h: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target)
        GLES30.glViewport(0, 0, w, h)
    }

    /** Empties the sheets that [aim] named last. */
    fun empty(count: Int = 1) = repeat(count) { GLES30.glClearBufferfv(GLES30.GL_COLOR, it, NOUGHT, 0) }

    fun blend(on: Boolean) = if (on) GLES30.glEnable(GLES30.GL_BLEND) else GLES30.glDisable(GLES30.GL_BLEND)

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

    /** What lies in the frame buffer that [aim] named last, 4 bytes a dot, from the lowest row up. It waits for the chip. */
    fun read(w: Int, h: Int): ByteBuffer = direct(w * h * 4).also { GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, it) }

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
