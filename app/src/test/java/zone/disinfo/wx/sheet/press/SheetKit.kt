package zone.disinfo.wx.sheet.press

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.sheet.MoonAt
import zone.disinfo.wx.sheet.SheetBox
import zone.disinfo.wx.sheet.SheetPlace
import zone.disinfo.wx.sheet.SheetState

/** Packs of sheets made by hand, as FORMAT.md 2 of the library writes them. Their pictures are of one colour, and only [pictures] can read them. */
internal class SheetKit {
    private val parts = ArrayList<Pair<JSONObject, ByteArray>>()
    private var length = 0

    private fun part(about: JSONObject, bytes: ByteArray): Int {
        parts += about.put("at", length).put("len", bytes.size) to bytes
        length = (length + bytes.size + 7) / 8 * 8
        return parts.size - 1
    }

    /** [says]: the size that the table tells, if it is another. */
    fun picture(width: Int, height: Int, colour: Int, says: Pair<Int, Int> = width to height): Int {
        val b = ByteBuffer.allocate(40).put(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10)).putInt(13).put("IHDR".toByteArray()).putInt(width).putInt(height).putLong(0)
        b.putInt(33, colour)
        return part(JSONObject().put("as", "png").put("w", says.first).put("h", says.second), b.array())
    }

    fun flat(bytes: ByteArray, says: Int = bytes.size): Int {
        val d = Deflater(9, true)
        d.setInput(bytes)
        d.finish()
        val out = ByteArrayOutputStream()
        val room = ByteArray(1 shl 16)
        while (!d.finished()) out.write(room, 0, d.deflate(room))
        d.end()
        return part(JSONObject().put("as", "deflate").put("raw", says), out.toByteArray())
    }

    fun file(table: JSONObject, version: Int = 2, change: JSONObject.() -> Unit = {}): ByteArray {
        val said = JSONObject(table.toString()).put("parts", JSONArray(parts.map { JSONObject(it.first.toString()) })).apply(change).toString().toByteArray()
        val store = (16 + said.size + 7) / 8 * 8
        val b = ByteBuffer.allocate(store + length).order(ByteOrder.LITTLE_ENDIAN)
        b.put("WXSHEETS".toByteArray()).putInt(version).putInt(said.size).put(said)
        for ((about, bytes) in parts) {
            b.position(store + about.getInt("at"))
            b.put(bytes)
        }
        return b.array()
    }

    companion object {
        fun json(text: String) = JSONObject(text)

        /** Reads what [picture] makes; dots of one colour, red green blue alpha from the highest byte down. */
        val pictures = object : SheetPictures {
            override fun read(file: ByteArray, part: Int, shrink: Int): Dots? {
                if (file.size != 40) return null
                val b = ByteBuffer.wrap(file)
                val w = b.getInt(16) / shrink
                val h = b.getInt(20) / shrink
                val one = ByteArray(4) { file[33 + it] }
                val out = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                repeat(w * h) { out.put(one) }
                out.flip()
                return Dots(w, h, out)
            }
        }

        private fun wide(v: List<Int>): ByteArray {
            val d = v.mapIndexed { i, x -> x - if (i == 0) 0 else v[i - 1] }
            return ByteArray(v.size * 2) { i -> (d[i % v.size] shr if (i < v.size) 0 else 8).toByte() }
        }

        private fun narrow(v: List<Int>) = ByteArray(v.size) { i -> (v[i] - if (i == 0) 0 else v[i - 1]).toByte() }

        /** Corners of x, y, hanger, how far out and ink; leaves of x, y, angle, size, hanger, how far out and pale. */
        fun bin(corners: List<IntArray>, triangles: List<Int>, leaves: List<IntArray> = emptyList()): ByteArray =
            (0..2).map { k -> wide(corners.map { it[k] }) }.reduce(ByteArray::plus) + narrow(corners.map { it[3] }) + narrow(corners.map { it[4] }) + wide(triangles) +
                wide(leaves.map { it[0] }) + wide(leaves.map { it[1] }) + narrow(leaves.map { it[2] }) + narrow(leaves.map { it[3] }) + wide(leaves.map { it[4] }) + narrow(leaves.map { it[5] }) + narrow(leaves.map { it[6] })

        /** A board 40 units square that swings from its upper edge, wet ground under it, and two leaves. */
        val CORNERS = listOf(intArrayOf(100, 300), intArrayOf(140, 300), intArrayOf(100, 340), intArrayOf(140, 340)).let { box ->
            box.mapIndexed { i, (x, y) -> intArrayOf(x * 32, y * 32, 1, if (i < 2) 0 else 255, 0) } + box.map { (x, y) -> intArrayOf(x * 32, y * 32 + 6400, SheetCuts.STILL, 255, 1) }
        }
        val TRIANGLES = listOf(0, 1, 2, 1, 3, 2, 4, 5, 6, 5, 7, 6)
        val LEAVES = listOf(intArrayOf(200 * 32, 300 * 32, 0, 192, 0, 255, 0), intArrayOf(230 * 32, 300 * 32, 64, 192, 0, 255, 1))

        fun head(change: JSONObject.() -> Unit = {}): JSONObject = json(
            """{"nV":8,"nI":12,"nL":2,"nF":[0,0,0,0,0],"paper":[227,216,188],"inks":[{"K":[1,1,1],"l":1,"g":[0.1,0.1,0.1,0]},{"K":[0.2,0.2,0.2],"l":1,"g":[0,0,0,0]}],"low":0.2,"leaf":[0,1],
            "Ks":[0.1,0.1,0.1],"Kf":[0.1,0.1,0.1],"Kp":[0.1,0.1,0.1],"slope":[${List(40) { 600 }.joinToString()}],"hang":[[0,0,0,0,0,-1,0,0,0,0],[1,120,300,40,0.4,-1,0,0,0,0]],
            "draw":[{"m":"wet","from":6,"n":6},{"m":"solid","from":0,"n":6},{"m":"leaf","a":0,"b":2}],"pose":{"x":292,"at":[0.86,0.63,0.4]},"gap":27}""",
        ).apply(change)

        /** A small land with one of everything: seven lights, one of them a storm with cuts, two of the company, a shadow, a sky, rain. */
        fun sample(version: Int = 2, bin: ByteArray = bin(CORNERS, TRIANGLES, LEAVES), head: JSONObject = head(), pictures: SheetKit.() -> Unit = {}, change: JSONObject.() -> Unit = {}): ByteArray {
            val k = SheetKit()
            // 0 to 6: the land in light day, low, night, grey, storm, snow; then open.
            for (c in longArrayOf(0xe0d8bcff, 0xc09060ff, 0x707070ff, 0xa0a0a0ff, 0x505860ff, 0xf0f0f0ff, 0x909090ff)) k.picture(140, 252, c.toInt())
            k.picture(420, 756, 0) // 7: steps
            k.picture(20, 30, 0x406080ff) // 8: somebody
            k.picture(40, 20, 0xffffffff.toInt()) // 9: a mask
            k.picture(140, 252, 0x808080ff.toInt()) // 10: tone
            k.flat(bin) // 11
            k.flat(head.toString().toByteArray()) // 12
            k.pictures()
            val t = json(
                """{"land":"sample","need":["cuts","company"],"size":[420,756],"frame":{"tall":[1,0,752],"short":[0.8,-20,740]},"steps":7,"open":6,"tone":10,
                "lights":[{"id":"noon","kind":"clear","sun":38,"plate":0,"strip":{"sky":["#101010","#303030"],"ground":"#ff0000","far":"#00ff00"}},{"id":"low","kind":"clear","sun":5,"plate":1,"tint":[1,0.8,0.6]},
                {"id":"night","kind":"clear","sun":-11,"plate":2,"night":{"ink":[0.3,0.4,0.6],"k":1.2}},{"id":"grey","kind":"grey","sun":35,"plate":3,"strip":{"sky":["#505050"],"ground":"#0000ff","far":"#00ff00"}},
                {"id":"storm","kind":"storm","sun":30,"plate":4,"comes":"front","cuts":{"bin":11,"head":12},"takes":{"part":9,"at":[80,480,80,80]}},{"id":"snow","kind":"snow","sun":10,"plate":5,"comes":"front"}],
                "company":[{"id":"woman","part":8,"at":[200,500,40,60],"step":2,"when":[{"hours":[9,17],"storm":0.1,"rain":0.3}]},{"id":"dog","who":"woman","part":8,"at":[200,500,40,60],"step":3,"tint":0,"when":[{"stage":1}]},
                {"id":"snowbank","part":8,"at":[0,700,420,50],"step":2,"grows":"white","when":[{"white":[0.01,1]}]}],
                "shadows":[{"id":"shade","part":9,"at":[100,600,80,40],"ink":[0.8,0.8,0.9],"sun":[10,90],"of":"woman"}],
                "heaven":{"sun":{"way":[[20,300],[210,40],[400,300]],"r":9,"ink":[1,0.9,0.7]},"moon":{"way":[[20,300],[210,200],[400,300]],"r":7,"ink":[0.9,0.9,0.9]},"stars":{"n":60,"y":[0,300],"ink":[0.9,0.9,0.8]},
                "path":{"part":9,"at":[180,500,40,100],"x":200,"ink":[0.8,0.8,0.8]}},
                "fall":{"rain":{"pace":0.5,"slant":0.47,"veil":{"y":[200,500],"land":560,"ink":[0.5,0.5,0.5],"a":0.3},"ticks":[[1,560,700,420,8,1,0,0]]},"snow":{}},"gust":{"dir":1,"first":[[6.3,0.73,4,320]]}}""",
            )
            return k.file(t, version, change)
        }

        /** The same land with another tree for July: three plates without one, and a map of steps that says who stands there. */
        fun twoTrees(change: JSONObject.() -> Unit = {}): ByteArray = sample(pictures = {
            picture(140, 252, 0x204020ff) // 13: behind the old tree
            picture(140, 252, 0xc0c0f0ff.toInt()) // 14: behind the new one
            picture(420, 756, (255 - 3 * 2 shl 24) or 0xff) // 15: only the new one stands here, and the yard lies behind it
        }) {
            put("seasons", JSONArray(listOf(JSONObject().put("months", JSONArray(listOf(7))).put("steps", 15))))
            getJSONArray("lights").run { getJSONObject(0).put("open", 13); getJSONObject(5).put("open", 14) }
            change()
        }

        fun open(file: ByteArray): SheetFile = SheetReader.open(file, "sha", pictures)

        /** A clear noon of July in which nothing falls. */
        val NOON = SheetState(60f, true, .5f, null, 0f, 0f, 0f, 0f, 0f, 0f, 0f, .3f, 7, 12f, 80f, false, false, 0f, null)

        val MOON = MoonAt(.5f, 1f)

        /** The whole tall window; [width] dots are asked of it elsewhere. */
        val PLACE = SheetPlace(0f, 0f, 412f, 752f, listOf(SheetBox(20f, 40f, 390f, 120f), SheetBox(20f, 130f, 300f, 290f), SheetBox(20f, 700f, 390f, 730f)), 752f)

        fun colour(dot: Int) = "%06x".format(dot and 0xffffff)

        fun near(want: Int, dot: Int, by: Int = 2) = (0..2).all { kotlin.math.abs((want shr it * 8 and 255) - (dot shr it * 8 and 255)) <= by }

        fun share(a: Int, b: Int, k: Double) = (a + (b - a) * k).roundToInt()
    }
}

/** An hour of a clear July noon, but for what is said. */
internal fun hour(
    sun: Double = 60.0, clock: Double = 12.0, cloud: Double = 0.0, storm: Double = 0.0, rain: Double = 0.0, snow: Double = 0.0, white: Double = 0.0, wet: Double = 0.0, stormGoes: Boolean = false, noon: Double? = null, moon: MoonAt? = null,
) = SheetHour(sun, true, .5.takeIf { sun > 0 }, moon, cloud, storm, rain, snow, 0.0, white, 0.0, .3, 7, clock, 80.0, stormGoes, false, wet, null, null, noon)
