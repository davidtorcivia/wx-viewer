package zone.disinfo.wx.city.press

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import kotlin.concurrent.thread
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import zone.disinfo.wx.print.CanvasCutter
import zone.disinfo.wx.print.Cut
import zone.disinfo.wx.print.Cutter
import zone.disinfo.wx.print.PrintRandom
import zone.disinfo.wx.print.Shape
import zone.disinfo.wx.print.Tiles

/** A picture of one byte a dot. */
internal class Grey(val width: Int, val height: Int, val bytes: ByteArray) {
    init {
        require(bytes.size == width * height) { "$width x $height is not ${bytes.size}" }
    }
}

/** What every city is printed with: grain, clouds and the hairs in the paper. Called on workers, several at once. */
internal interface PressStock {
    /** The tiles of the grain by the names they have in [PressPrograms]. */
    fun grain(): Map<String, Grey>

    /** `cu`, the clouds: body, shade, line, bank of fog, one under the other. `dk`, the closed cover, in the same way. */
    fun clouds(): Map<String, Grey>

    /** Programs that the chip has compiled before; null where none are kept. */
    val programs: ProgramShelf? get() = null

    /** The hairs of the paper, 2 dots a unit. */
    fun hairs(seed: Int): Grey

    companion object {
        /** Tiles that are reckoned, the same dots everywhere; skips unused stroke tiles that come from WebP assets. */
        fun reckoned(): Map<String, Grey> {
            val t = Tiles.makeGrainOnly()
            fun noise(a: FloatArray) = Grey(512, a.size / 512, ByteArray(a.size) { floor(a[it] * 31.875 + 128.5).toInt().coerceIn(0, 255).toByte() })
            return mapOf("tS" to noise(t.streak), "tK" to noise(t.fleck), "tF" to noise(t.teeth), "tQ" to noise(t.felt))
        }

        /** Thirty hairs, seven of them long, each in eight short pieces. */
        fun hairs(seed: Int, cutter: Cutter): Grey {
            val r = PrintRandom(seed * 61 + 3)
            val cuts = List(30) { i ->
                var x = r.next() * 412
                var y = r.next() * 892
                var way = r.next() * 7
                val long = i < 7
                val length = if (long) 12 + r.next() * 22 else 2 + r.next() * r.next() * 11
                val alpha = if (long) .35 + .3 * r.next() else .2 + .45 * r.next()
                val width = if (long) .18 + .12 * r.next() else .14 + .16 * r.next()
                val bend = (r.next() - .5) * 1.4
                val points = FloatArray(18)
                points[0] = x.toFloat()
                points[1] = y.toFloat()
                for (k in 1..8) {
                    x += cos(way) * length / 8
                    y += sin(way) * length / 8
                    way += bend / 3 + (r.next() - .5) * .3
                    points[k * 2] = x.toFloat()
                    points[k * 2 + 1] = y.toFloat()
                }
                Cut(Shape(listOf(Shape.Line(points, false))), width.toFloat(), false, alpha.toFloat())
            }
            val w = 412 * HAIR_SCALE
            val h = 892 * HAIR_SCALE
            return Grey(w, h, ByteArray(w * h).also { cutter.cut(cuts, HAIR_SCALE.toFloat(), 0, 0, w, h, it) })
        }

        private const val HAIR_SCALE = 2
    }
}

/**
 * The stock from the app's own files, `assets/press`. To reckon the tiles takes the better part of a second, so they are kept in the
 * cache folder; a broken file there is made anew, and may be thrown away at any time.
 */
internal class AssetStock(context: Context) : PressStock {
    private val assets = context.applicationContext.assets
    private val kept = File(context.applicationContext.cacheDir, "press-grain.$TURN")
    override val programs: ProgramShelf by lazy { shelf(context.applicationContext) }

    override fun grain(): Map<String, Grey> = cachedGrain ?: synchronized(ONCE) {
        cachedGrain ?: (tiles() + listOf("tB" to "arcs", "tD" to "breaks", "tG" to "pricks").associate { (tile, file) -> tile to picture(file) }).also { cachedGrain = it }
    }

    /** Read, or reckoned once: whoever comes meanwhile waits for it. */
    private fun tiles(): Map<String, Grey> = synchronized(ONCE) { read() ?: PressStock.reckoned().also(::keep) }

    /** Reckons the grain now if it has never been, so that the first picture of a city does not wait for it. Takes a while, on a thread of its own. */
    fun prepare() {
        if (cachedGrain != null && kept.isFile) return
        thread(name = "press grain", isDaemon = true) {
            try {
                grain()
            } catch (e: OutOfMemoryError) {
                Log.i("CityPress", "The grain has to wait: $e")
            }
        }
    }

    override fun clouds() = cachedClouds ?: synchronized(ONCE) {
        cachedClouds ?: mapOf("cu" to picture("clouds"), "dk" to picture("cover")).also { cachedClouds = it }
    }

    override fun hairs(seed: Int): Grey = CanvasCutter().use { PressStock.hairs(seed, it) }

    private fun picture(name: String): Grey {
        // These are numbers, not colours: nothing may be scaled, multiplied or rounded.
        val exactly = BitmapFactory.Options().apply {
            inScaled = false
            inPremultiplied = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val b = assets.open("press/$name.webp").use { BitmapFactory.decodeStream(it, null, exactly) } ?: throw IOException("$name cannot be read")
        val row = IntArray(b.width)
        val out = ByteArray(b.width * b.height)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for (x in row.indices) out[y * row.size + x] = (row[x] shr 16).toByte()
        }
        return Grey(b.width, b.height, out).also { b.recycle() }
    }

    private fun read(): Map<String, Grey>? = try {
        val all = kept.readBytes()
        if (all.size != SIZE + 8 || crc(all) != java.nio.ByteBuffer.wrap(all, SIZE, 8).long) null
        else {
            var at = 0
            TILES.associate { (name, rows) -> name to Grey(512, rows, all.copyOfRange(at, at + 512 * rows)).also { at += 512 * rows } }
        }
    } catch (e: IOException) {
        null
    }

    private fun keep(tiles: Map<String, Grey>) {
        val all = java.nio.ByteBuffer.allocate(SIZE + 8)
        for ((name, _) in TILES) all.put(tiles.getValue(name).bytes)
        all.putLong(crc(all.array()))
        // Half a file never has the name of a whole one.
        val part = File(kept.path + ".part")
        try {
            part.writeBytes(all.array())
            if (!part.renameTo(kept)) part.delete()
        } catch (e: IOException) {
            part.delete()
            Log.i("CityPress", "The grain is not kept: $e")
        }
    }

    private fun crc(all: ByteArray) = CRC32().apply { update(all, 0, SIZE) }.value

    private companion object {
        /** One for the app: it counts its starts. */
        private var shelf: ProgramShelf? = null
        @Volatile private var cachedGrain: Map<String, Grey>? = null
        @Volatile private var cachedClouds: Map<String, Grey>? = null

        private fun shelf(app: Context) = synchronized(this) {
            shelf ?: ProgramShelf(File(app.cacheDir, "press-programs"), Build.FINGERPRINT).also { shelf = it }
        }

        val ONCE = Any()
        /** Goes up when the tiles are reckoned in another way. */
        const val TURN = 1
        val TILES = listOf("tS" to 4096, "tK" to 512, "tF" to 512, "tQ" to 512)
        val SIZE = TILES.sumOf { 512 * it.second }
    }
}
