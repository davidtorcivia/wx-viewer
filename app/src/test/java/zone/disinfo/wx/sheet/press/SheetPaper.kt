package zone.disinfo.wx.sheet.press

import android.opengl.GLES30
import java.io.BufferedOutputStream
import java.io.File
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * A graphics chip of paper for the press for sheets, as PaperChip is for cities: it draws nothing, but knows what lies on it, refuses what a real one would print wrong, and, given a folder [to], writes every call down,
 * so that scripts/sheets/proof.js can give the same calls to a real OpenGL ES 3. One at a time.
 */
internal class SheetPaper(to: File? = null) : GLES30.Paper, AutoCloseable {
    private class Texture(var width: Int = 0, var height: Int = 0, var bytes: Int = 0)
    private class Program(val shaders: ArrayList<Int> = ArrayList(), val units: HashMap<String, Int> = HashMap()) {
        var names: Set<String> = emptySet()
        val told = HashSet<String>()
    }

    private val textures = HashMap<Int, Texture>()
    private val programs = HashMap<Int, Program>()
    private val texts = HashMap<Int, String>()
    private val places = ArrayList<Pair<Int, String>>()
    private val buffers = HashMap<Int, Int>()
    private val arrays = HashMap<Int, Int>().also { it[0] = 0 }
    private val units = IntArray(16)
    private var unit = 0
    private var held = 0
    private var program = 0
    private var array = 0
    private var target = 0
    private var glass = true
    private var count = 0

    /** Bytes of textures and corners now, and the most there ever were. */
    val bytes: Long get() = textures.values.sumOf { it.bytes.toLong() } + buffers.values.sumOf { it.toLong() }
    var most = 0L
        private set
    val alive: Int get() = textures.size
    val corners: Int get() = buffers.size + arrays.size - 1
    /** Every draw since [forget]: the first words of its text say little, so the uniforms that tell it apart are kept with it. */
    val draws = ArrayList<Draw>()

    class Draw(val vertex: String, val fragment: String, val isOnGlass: Boolean, val said: Map<String, Any?>, val count: Int)

    fun forget() = draws.clear()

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

    /** The picture that is on the glass now gets this name. */
    fun name(picture: String) {
        lines?.appendLine("""["picture","$picture"]""")
    }

    /** All that a press has made is gone, as if its context were lost. */
    fun lose() {
        textures.clear()
        buffers.clear()
        arrays.keys.removeAll { it != 0 }
        programs.clear()
        units.fill(0)
        held = 0
        lines?.appendLine("""["lose"]""")
    }

    private fun named(text: String) = Regex("""uniform (?:highp )?\w+ ([^;]+);""").findAll(text).flatMap { it.groupValues[1].split(',') }.map { it.trim().substringBefore('[') }

    private fun samplers(text: String) = Regex("""uniform (?:highp )?sampler2D ([^;]+);""").findAll(text).flatMap { it.groupValues[1].split(',') }.map { it.trim() }

    override fun call(name: String, vararg with: Any?): Int {
        fun n(i: Int) = with[i] as Int
        var out = 0
        when (name) {
            "getParameter" -> return if (n(0) == GLES30.GL_MAX_TEXTURE_IMAGE_UNITS) 16 else 4096
            "getError" -> return 0
            "checkFramebufferStatus" -> return if (held in textures) GLES30.GL_FRAMEBUFFER_COMPLETE else 0
            "getProgramParameter" -> return 1.also { write(name, with, 1) }
            "createProgram" -> { out = ++count; programs[out] = Program() }
            "createShader", "createFramebuffer" -> out = ++count
            "createVertexArray" -> { out = ++count; arrays[out] = 0 }
            "deleteVertexArray" -> { check(arrays.remove(n(0)) != null) { "an array that is gone" }; if (array == n(0)) array = 0 }
            "bindVertexArray" -> { check(n(0) in arrays) { "an array that is gone" }; array = n(0) }
            "createBuffer" -> { out = ++count; buffers[out] = 0 }
            "deleteBuffer" -> check(buffers.remove(n(0)) != null) { "a buffer that is gone" }
            "bindBuffer" -> {
                check(n(1) in buffers)
                target = n(1)
                if (n(0) == GLES30.GL_ELEMENT_ARRAY_BUFFER) arrays[array] = n(1)
            }
            "bufferData" -> { check(size(with[3] as Buffer) == n(1)) { "${size(with[3] as Buffer)} bytes, not ${n(1)}" }; inOrder(with[3] as Buffer); buffers[target] = n(1) }
            "vertexAttribPointer" -> check(array != 0) { "corners without an array" }
            "createTexture" -> { out = ++count; textures[out] = Texture() }
            "shaderSource" -> texts[n(0)] = with[1] as String
            "attachShader" -> programs.getValue(n(0)).let { it.shaders += n(1); it.names += named(texts.getValue(n(1))) }
            "useProgram" -> program = n(0)
            "activeTexture" -> unit = n(0) - GLES30.GL_TEXTURE0
            "bindTexture" -> { check(n(1) == 0 || n(1) in textures) { "a texture that is gone" }; units[unit] = n(1) }
            "texParameteri" -> check(units[unit] in textures)
            "texImage2D" -> {
                val t = textures.getValue(units[unit])
                check(t.bytes == 0) { "a texture is made twice" }
                t.width = n(3)
                t.height = n(4)
                t.bytes = t.width * t.height * when (n(2)) { GLES30.GL_R8 -> 1; GLES30.GL_RGBA8 -> 4; GLES30.GL_RGBA32F -> 16; else -> error("another kind of texture") }
                (with[8] as Buffer?)?.let {
                    check(size(it) == t.bytes) { "${size(it)} bytes for ${t.width} x ${t.height}" }
                    inOrder(it)
                }
            }
            "deleteTexture" -> { checkNotNull(textures.remove(n(0))); for (i in units.indices) if (units[i] == n(0)) units[i] = 0 }
            "bindFramebuffer" -> glass = n(1) == 0
            "framebufferTexture2D" -> if (n(1) == GLES30.GL_COLOR_ATTACHMENT0) held = n(3)
            "getUniformLocation" -> {
                val what = with[1] as String
                check(what in programs.getValue(n(0)).names) { "no uniform $what" }
                places += n(0) to what
                out = places.size
            }
            "drawArrays" -> draws(n(2))
            "drawArraysInstanced" -> draws(n(3))
            "drawElements" -> {
                check(array != 0 && arrays.getValue(array) in buffers && n(3) + n(1) * 4 <= buffers.getValue(arrays.getValue(array))) { "corners past the end" }
                draws(n(1))
            }
        }
        if (name.startsWith("uniform")) places[n(0) - 1].let { (p, what) ->
            check(p == program) { "$what belongs to another program" }
            val of = programs.getValue(p)
            of.told += what
            if (what in of.shaders.flatMap { samplers(texts.getValue(it)) }) of.units[what] = n(1) else said[p to what] = if (with.size == 2) with[1] else with.drop(1)
        }
        most = maxOf(most, bytes)
        write(name, with, out)
        return out
    }

    private val said = HashMap<Pair<Int, String>, Any?>()

    private fun inOrder(b: Buffer) = check(b.isDirect && (b !is FloatBuffer || b.order() == ByteOrder.nativeOrder())) { "numbers the wrong way round" }

    private fun draws(count: Int) {
        val p = programs.getValue(program)
        val untold = p.names - p.told
        check(untold.isEmpty()) { "nobody has said $untold" }
        val reads = p.shaders.flatMap { samplers(texts.getValue(it)) }
        for (s in reads) {
            val id = units[checkNotNull(p.units[s]) { "$s has no unit" }]
            checkNotNull(textures[id]) { "$s reads nothing" }
            check(glass || id != held) { "$s is read and printed into at once" }
        }
        check(reads.map(p.units::getValue).distinct().size == reads.size) { "two of $reads read one unit" }
        check(glass || held in textures) { "printed into nothing" }
        draws += Draw(texts.getValue(p.shaders[0]), texts.getValue(p.shaders[1]), glass, said.filterKeys { it.first == program }.mapKeys { it.key.second }, count)
    }

    private fun size(b: Buffer) = if (b is FloatBuffer) b.remaining() * 4 else b.remaining()

    private fun write(name: String, with: Array<out Any?>, out: Int) {
        val lines = lines ?: return
        lines.append("[\"$name\",$out")
        for (w in with) {
            lines.append(',')
            when (w) {
                is Int, is Float -> lines.append(w.toString())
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
}
