package zone.disinfo.wx.print

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * The numbers of the living river: named rows, written by scripts/river/bake.js from the colour script and the list of
 * the wood blocks. The lights of the hours are read by [LightScript], the wood by [LiveWood].
 */
internal class RiverFile private constructor(private val rows: Map<String, FloatArray>, private val texts: Map<String, List<String>>) {
    fun row(name: String): FloatArray = requireNotNull(rows[name]) { "No row $name" }
    fun words(name: String): List<String> = requireNotNull(texts[name]) { "No words $name" }
    fun number(name: String): Float = row(name).single()

    /** Finished pictures lie next to the file; these are their hours. */
    val stills: FloatArray get() = row("stills")

    companion object {
        /** Closes [stream]. */
        fun read(stream: InputStream): RiverFile = DataInputStream(BufferedInputStream(stream, 1 shl 16)).use { d ->
            val magic = ByteArray(7).also(d::readFully)
            require(String(magic) == "RIVER1\n") { "Not a river file" }
            val rows = HashMap<String, FloatArray>()
            val texts = HashMap<String, List<String>>()
            repeat(d.readInt()) {
                val name = d.readUTF()
                val words = d.readByte().toInt() == 1
                val n = d.readInt()
                if (words) texts[name] = List(n) { d.readUTF() }
                else {
                    val bytes = ByteArray(n * 4).also(d::readFully)
                    rows[name] = FloatArray(n).also { ByteBuffer.wrap(bytes).asFloatBuffer().get(it) }
                }
            }
            RiverFile(rows, texts)
        }
    }
}
