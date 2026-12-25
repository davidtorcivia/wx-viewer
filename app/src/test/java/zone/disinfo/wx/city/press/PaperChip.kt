package zone.disinfo.wx.city.press

import android.opengl.GLES30
import java.io.BufferedOutputStream
import java.io.File
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * A graphics chip of paper: it draws nothing, but knows what lies on it, refuses what a real one would print wrong, and, given a folder
 * [to], writes every call down, so that scripts/cities/proof.js can give the same calls to a real OpenGL ES 3. One at a time.
 */
internal class PaperChip(private val to: File? = null) : GLES30.Paper, AutoCloseable {
    private class Texture(var width: Int = 0, var height: Int = 0, var bytes: Int = 0, val look: MutableMap<Int, Int> = HashMap())
    private class Program(val shaders: MutableList<Int> = ArrayList(), val units: MutableMap<String, Int> = HashMap()) {
        /** Every uniform of its shaders, and those that have been told. */
        var names: Set<String> = emptySet()
        val told = HashSet<String>()
    }

    private val textures = HashMap<Int, Texture>()
    private val programs = HashMap<Int, Program>()
    private val texts = HashMap<Int, String>()
    private val places = ArrayList<Pair<Int, String>>()
    private val units = IntArray(16)
    private val held = IntArray(3)
    private var outputs = 1
    private var unit = 0
    private var program = 0
    private var glass = true
    private var blending = false
    private var alignment = 4
    private var packed = 0
    private val buffers = HashMap<Int, Int>()
    private val signs = HashSet<Int>()
    private var count = 0

    /** The next question for errors gets this answer, once. */
    var fault = 0
    /** Whether the chip has done what it was given when somebody asks. */
    var isDone = true
    /** Buffers and signs that nobody has given back. */
    val left: Int get() = buffers.size + signs.size
    /** Pictures that were asked back, and whether each was nothing but one picture. */
    var reads = 0
        private set
    val readWhole = ArrayList<Boolean>()
    private var isMixed = false
    /** Uniforms of the last picture on the glass. */
    val said = HashMap<String, Any?>()

    /** Bytes on the chip now, the most ever, and the most whenever something was drawn. */
    var bytes = 0L
        private set
    var most = 0L
        private set
    var mostDrawn = 0L
        private set
    var draws = 0
        private set
    /** Pictures that went to the glass. */
    var pictures = 0
        private set
    /** The text that printed the last of them. */
    var printed = ""
        private set
    /** Pictures that went over another on the glass, and how strong the last was. */
    var overs = 0
        private set
    var strength = 0f
        private set
    /** How often something was put in the place of what lay there. */
    var refills = 0
        private set
    /** Textures made so far. */
    var made = 0
        private set
    val alive: Int get() = textures.size
    /** The widest and highest texture there was. */
    var longest = 0
        private set

    private val lines = to?.let { it.mkdirs(); File(it, "calls.jsonl").bufferedWriter() }
    private val blobs = to?.let { BufferedOutputStream(File(it, "bytes.bin").outputStream(), 1 shl 20) }
    private var at = 0L

    init {
        check(GLES30.paper == null) { "One chip at a time" }
        GLES30.paper = this
    }

    override fun close() {
        GLES30.paper = null
        lines?.close()
        blobs?.close()
    }

    /** Every shader that the chip has been given. */
    fun texts(): Collection<String> = texts.values

    /** The picture that is on the glass now gets this name. */
    fun name(picture: String) {
        lines?.appendLine("""["picture","$picture"]""")
    }

    override fun call(name: String, vararg with: Any?): Int {
        fun n(i: Int) = with[i] as Int
        var out = 0
        when (name) {
            "getParameter" -> return if (n(0) == GLES30.GL_MAX_TEXTURE_IMAGE_UNITS) 16 else 4096
            "getError" -> return fault.also { fault = 0 }
            "checkFramebufferStatus" -> {
                val sizes = held.take(outputs).map { textures.getValue(it).let { t -> t.width to t.height } }
                check(!glass && sizes.distinct().size == 1) { "targets of several sizes" }
                return GLES30.GL_FRAMEBUFFER_COMPLETE
            }
            "clientWaitSync" -> { check(n(0) in signs); return if (isDone) GLES30.GL_CONDITION_SATISFIED else GLES30.GL_TIMEOUT_EXPIRED }
            "fenceSync" -> { out = ++count; signs += out; return out }
            "deleteSync" -> { check(signs.remove(n(0))); return 0 }
            "createBuffer" -> { out = ++count; buffers[out] = 0; return out }
            "deleteBuffer" -> { check(buffers.remove(n(0)) != null); return 0 }
            "bindBuffer" -> { check(n(1) == 0 || n(1) in buffers); packed = n(1); return 0 }
            "bufferData" -> { buffers[packed] = n(1); return 0 }
            "readPixels" -> { check(packed != 0 && buffers[packed] == n(2) * n(3) * 4) { "read into nothing" }; reads++; readWhole += !isMixed; return 0 }
            "mapBufferRange" -> { check(isDone && buffers[packed] == n(2)); return 1 }
            "unmapBuffer" -> return 1
            "pixelStorei" -> if (n(0) == GLES30.GL_UNPACK_ALIGNMENT) alignment = n(1)
            "getProgramParameter" -> return 1
            "getUniformLocation" -> {
                val p = programs.getValue(n(0))
                val what = with[1] as String
                val told = p.shaders.any { s -> Regex("""uniform [^;]*\b$what\b""").containsMatchIn(texts.getValue(s)) }
                check(told) { "no uniform $what" }
                places += n(0) to what
                out = places.size
            }
            "createProgram" -> { out = ++count; programs[out] = Program() }
            "createShader", "createFramebuffer", "createVertexArray" -> out = ++count
            "createTexture" -> { out = ++count; textures[out] = Texture(); made++ }
            "shaderSource" -> texts[n(0)] = with[1] as String
            "attachShader" -> programs.getValue(n(0)).let { p ->
                p.shaders += n(1)
                p.names += Regex("""uniform (?:highp )?\w+ ([^;]+);""").findAll(texts.getValue(n(1))).flatMap { it.groupValues[1].split(',') }.map { it.trim().substringBefore('[') }
            }
            "useProgram" -> program = n(0)
            "activeTexture" -> unit = n(0) - GLES30.GL_TEXTURE0
            "bindTexture" -> { check(n(1) == 0 || n(1) in textures) { "a texture that is gone" }; units[unit] = n(1) }
            "texParameteri" -> textures.getValue(units[unit]).look[n(1)] = n(2)
            "texImage2D" -> {
                val t = textures.getValue(units[unit])
                check(t.bytes == 0) { "a texture is made twice" }
                t.width = n(3); t.height = n(4)
                t.bytes = t.width * t.height * when (n(2)) { GLES30.GL_R8 -> 1; GLES30.GL_RGBA8 -> 4; GLES30.GL_RGBA32F -> 16; else -> error("another kind of texture") }
                (with[8] as Buffer?)?.let {
                    check(size(it) == t.bytes) { "${size(it)} bytes for ${t.width} x ${t.height}" }
                    check(t.width * (t.bytes / t.width / t.height) % alignment == 0) { "a row of ${t.width} is read as if it ended at a multiple of $alignment" }
                    inOrder(it)
                }
                bytes += t.bytes
                most = maxOf(most, bytes)
                longest = maxOf(longest, t.width, t.height)
            }
            "texSubImage2D" -> {
                val t = textures.getValue(units[unit])
                check(t.width == n(4) && t.height == n(5) && size(with[8] as Buffer) == t.bytes) { "not the same size" }
                inOrder(with[8] as Buffer)
                refills++
            }
            "deleteTexture" -> { bytes -= textures.remove(n(0))!!.bytes; for (i in units.indices) if (units[i] == n(0)) units[i] = 0 }
            "bindFramebuffer" -> glass = n(1) == 0
            "framebufferTexture2D" -> held[n(1) - GLES30.GL_COLOR_ATTACHMENT0] = n(3)
            "drawBuffers" -> outputs = (with[0] as IntArray).size
            "enable" -> if (n(0) == GLES30.GL_BLEND) blending = true
            "disable" -> if (n(0) == GLES30.GL_BLEND) blending = false
            "uniform1i" -> places[n(0) - 1].let { (p, what) ->
                check(p == program) { "$what belongs to another program" }
                programs.getValue(p).units[what] = n(1)
            }
            "drawArrays" -> draws(n(2))
        }
        if (name.startsWith("uniform")) places[n(0) - 1].let { (p, what) ->
            check(p == program) { "$what belongs to another program" }
            programs.getValue(p).told += what
            if (what !in PressPrograms.samplers(texts.getValue(programs.getValue(p).shaders.last()))) told[what] = if (with.size == 2) with[1] else with.drop(1)
        }
        write(name, with, out)
        return out
    }

    private val told = HashMap<String, Any?>()

    /** A chip reads numbers as they lie in its own memory. */
    private fun inOrder(b: Buffer) = check(b.isDirect && (b !is FloatBuffer || b.order() == ByteOrder.nativeOrder())) { "numbers the wrong way round" }

    private fun draws(corners: Int) {
        val p = programs.getValue(program)
        val text = p.shaders.map(texts::getValue).last()
        val untold = p.names - p.told
        // What a count of nought says is not read may stay untold.
        check(untold.all { it in COUNTED }) { "nobody has said $untold" }
        val samplers = PressPrograms.samplers(text)
        check(samplers.size <= 16)
        val into = if (glass) emptyList() else held.take(outputs)
        for (s in samplers) {
            val id = units[checkNotNull(p.units[s]) { "$s has no unit" }]
            val t = checkNotNull(textures[id]) { "$s reads nothing" }
            check(id !in into) { "$s is read and printed into at once" }
            if (t.look[GLES30.GL_TEXTURE_MIN_FILTER] == GLES30.GL_LINEAR) check(s !in listOf("i0", "i1", "j0", "j1", "j2", "I2", "J2", "FB", "i", "j", "k", "f")) { "numbers of $s are read softly" }
        }
        for (id in into) checkNotNull(textures[id]) { "printed into nothing" }
        val over = text == PressPrograms.OVER
        check(!glass || blending == over) { "blending on the glass" }
        // Numbers of inks cannot be mixed: what adds up is only loads, soft rims, and a picture over another.
        val mixes = over || text == PressPrograms.LOADS || (text == PressPrograms.FIGURE || text == PressPrograms.FIGURE_CASTS) && told["mode"] == 0
        check(blending == mixes) { if (blending) "numbers are mixed" else "nothing is mixed" }
        check(corners == 4 || corners == 34)
        draws++
        if (glass && over) {
            overs++
            isMixed = true
            strength = told["part"] as Float
        }
        if (glass && !over) {
            pictures++
            printed = text
            isMixed = false
            said.clear()
            said += told
        }
        mostDrawn = maxOf(mostDrawn, bytes)
    }

    private fun size(b: Buffer) = if (b is FloatBuffer) b.remaining() * 4 else b.remaining()

    private fun write(name: String, with: Array<out Any?>, out: Int) {
        val lines = lines ?: return
        lines.append("[\"$name\",$out")
        for (w in with) {
            lines.append(',')
            when (w) {
                is Int -> lines.append(w.toString())
                is Float -> lines.append(w.toString())
                is String -> lines.append(org.json.JSONObject.quote(w))
                is IntArray -> lines.append(w.joinToString(",", "[", "]"))
                is FloatArray -> lines.append(w.joinToString(",", "[", "]"))
                is Buffer -> {
                    // Every piece begins at a multiple of 4: else nobody can read the floats in place.
                    repeat((-at and 3).toInt()) { blobs!!.write(0); at++ }
                    val bytes = ByteArray(size(w))
                    if (w is FloatBuffer) ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(w.duplicate()) else (w as ByteBuffer).duplicate().get(bytes)
                    blobs!!.write(bytes)
                    lines.append("""{"at":$at,"n":${bytes.size},"float":${w is FloatBuffer}}""")
                    at += bytes.size
                }
                else -> lines.append("null")
            }
        }
        lines.appendLine("]")
    }

    private companion object {
        val COUNTED = setOf("cw", "ci", "lp", "lq", "lc", "bz")
    }
}
