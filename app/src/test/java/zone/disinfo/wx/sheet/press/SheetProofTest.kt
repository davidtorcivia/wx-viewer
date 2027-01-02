package zone.disinfo.wx.sheet.press

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executor
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import zone.disinfo.wx.sheet.MoonAt
import zone.disinfo.wx.sheet.SheetDress
import zone.disinfo.wx.sheet.SheetBox
import zone.disinfo.wx.sheet.SheetPlace

/**
 * The lands of the library from their packs to the last call of the chip, all of it the app's own but the chip: that is of paper. With SHEET_PROOF=<folder> only, for the packs are not in this repository;
 * scripts/sheets/proof.js makes the folder and holds what is written there against the web press.
 */
class SheetProofTest {
    private val proof = System.getenv("SHEET_PROOF")?.let(::File)

    /** What Chromium has unpacked. */
    private class Unpacked(private val folder: File, private val sizes: (Int) -> Pair<Int, Int>) : SheetPictures {
        override fun read(file: ByteArray, part: Int, shrink: Int): Dots {
            val (w, h) = sizes(part)
            val all = File(folder, "$part.rgba").readBytes()
            assertEquals(w * h * 4, all.size)
            val sw = w / shrink
            val sh = h / shrink
            val out = ByteBuffer.allocateDirect(sw * sh * 4).order(ByteOrder.nativeOrder())
            if (shrink == 1) out.put(all) else for (y in 0 until sh) for (x in 0 until sw) for (c in 0..3) {
                var sum = 0
                for (v in 0 until shrink) for (u in 0 until shrink) sum += all[((y * shrink + v) * w + x * shrink + u) * 4 + c].toInt() and 255
                out.put((sum / (shrink * shrink)).toByte())
            }
            out.flip()
            return Dots(sw, sh, out)
        }
    }

    private fun sizes(file: ByteArray): (Int) -> Pair<Int, Int> {
        val parts = JSONObject(String(file, 16, ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).getInt(12))).getJSONArray("parts")
        return { i -> parts.getJSONObject(i).let { it.getInt("w") to it.getInt("h") } }
    }

    /** With the [dress] of a day laid by, if there is one: its parts are numbered on behind those of the land. */
    private fun open(folder: File, land: String, dress: String = ""): SheetFile {
        val file = File(folder, "$land.sheets").readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }
        val own = Unpacked(File(folder, land), sizes(file))
        if (dress.isEmpty()) return SheetReader.open(file, sha, own)
        val day = File(folder, "$land-$dress.dress").readBytes()
        val first = JSONObject(String(file, 16, ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).getInt(12))).getJSONArray("parts").length()
        val its = Unpacked(File(folder, "$land-$dress")) { sizes(day)(it - first) }
        val both = object : SheetPictures {
            override fun read(file: ByteArray, part: Int, shrink: Int): Dots = (if (part < first) own else its).read(file, part, shrink)
        }
        return SheetReader.open(file, sha, both).also { it.wear(SheetDress("") { day }) }
    }

    private fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }

    private fun place(o: JSONObject): SheetPlace {
        val v = o.getJSONArray("view")
        val b = o.getJSONArray("boxes").floats()
        return SheetPlace(v.getDouble(0).toFloat(), v.getDouble(1).toFloat(), (1 / v.getDouble(2)).toFloat(), (1 / v.getDouble(3)).toFloat(), List(4) { SheetBox(b[it * 4], b[it * 4 + 1], b[it * 4 + 2], b[it * 4 + 3]) }, o.getDouble("foot").toFloat())
    }

    private fun hour(s: JSONObject): SheetHour {
        fun number(name: String) = s.optDouble(name, Double.NaN).takeIf { !it.isNaN() }
        fun amount(name: String) = number(name) ?: 0.0
        val out = s.getJSONObject("out")
        val moon = s.optJSONObject("moon")?.let { m -> m.optDouble("t", Double.NaN).takeIf { !it.isNaN() }?.let { MoonAt(it.toFloat(), m.getDouble("lit").toFloat()) } }
        return SheetHour(
            amount("sun"), s.getString("half") == "am", number("day"), moon, amount("cloud"), amount("storm"), amount("rain"), amount("snow"), amount("hail"), amount("white"), amount("fog"), amount("wind"), s.getInt("month"), amount("hour"),
            amount("deg"), out.getBoolean("storm"), out.getBoolean("white"), amount("wet"), number("since"), number("tide"), number("noon"), amount("dust"), out.getBoolean("dust"), number("after"), dress = amount("dress") > 0,
        )
    }

    /** Lights and their shares, who is there, where the edge stands and which ink the letters have, for every quarter of an hour of every land. */
    @Test
    fun everyHourIsReckonedAsTheWebPressDoes() {
        val folder = proof ?: return assumeTrue(false)
        val all = JSONArray(File(folder, "hours.json").readText())
        var edges = 0
        var inks = 0
        var otherInks = 0
        for (n in 0 until all.length()) {
            val day = all.getJSONObject(n)
            // A browser makes its small copies of the plates in a way of its own. With those of the web press every ink must be the same; with the app's own a few on a restless ground are not.
            val pack = open(folder, day.getString("land"), day.optString("dress"))
            val own = open(folder, day.getString("land"), day.optString("dress"))
            assertEquals(day.has("dress"), pack.dressed())
            for (f in checkNotNull(File(folder, day.getString("land")).listFiles { f -> f.name.endsWith(".small") })) {
                val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
                val (w, h) = b.getInt() to b.getInt()
                pack.smalls[f.name.substringBefore('.').toInt()] = SheetFile.Small(w, h, FloatArray(w * h * 3) { (b.get(8 + it / 3 * 4 + it % 3).toInt() and 255) / 255f })
            }
            val seat = place(day)
            val hours = day.getJSONArray("hours")
            for (q in 0 until hours.length()) {
                val want = hours.getJSONObject(q)
                val at = hour(want.getJSONObject("state"))
                val m = SheetMix(pack.table, at, seat, given = pack.robe)
                val where = "${day.getString("day")} ${day.optString("dress")} ${seat.height.toInt()} ${at.clock}"
                fun near(what: String, a: Double, b: Double, by: Double = 1e-6) = assertTrue("$where $what: $b, not $a", abs(a - b) <= by * maxOf(1.0, abs(a)))
                // A share that nobody can see is not printed here.
                val lights = want.getJSONArray("lights")
                val shares = (0 until lights.length()).associate { i -> lights.getJSONArray(i).let { it.getString(0) to (it.getDouble(1) to it.getDouble(2)) } }
                for ((id, share) in shares) near(id, share.first, m.weights.find { it.light.id == id }?.share ?: 0.0, .004)
                for (w in m.weights) near("night of ${w.light.id}", shares.getValue(w.light.id).second, w.night)
                assertEquals(where, want.optJSONArray("front")?.getString(0), m.front?.light?.id)
                want.optJSONArray("front")?.let { near("front", it.getDouble(1), checkNotNull(m.front).way); near("its night", it.getDouble(2), m.front.night); assertEquals(it.getInt(3) == 1, m.front.goes) }
                want.getJSONArray("fr").floats().forEachIndexed { i, v -> near("fr $i", v.toDouble(), m.fr[i].toDouble(), 1e-4) }
                assertEquals("$where stage", want.getInt("stage"), m.stage)
                assertEquals("$where main", want.getString("main"), m.main.word)
                near("og", want.getDouble("og"), m.og)
                assertEquals("$where pair", want.optJSONArray("pair")?.let { it.getInt(0) to it.getInt(1) }, m.pair)
                assertEquals("$where open", want.getInt("open"), m.open.takeIf { m.pair == null } ?: -1)
                near("night", want.getDouble("night"), m.under.night, .004)
                want.getJSONArray("nk").floats().forEachIndexed { i, v -> near("nk $i", v.toDouble(), m.under.nk[i].toDouble(), .004) }
                want.getJSONArray("tint").floats().forEachIndexed { i, v -> near("tint $i", v.toDouble(), m.under.tint[i].toDouble(), .004) }
                val lit = want.getJSONObject("lit")
                for (c in m.land.company + m.robe?.company.orEmpty()) lit.optJSONArray(c.id)?.floats()?.let { a -> m.lit(c).run { tint + nk + night.toFloat() }.forEachIndexed { i, v -> near("light $i of ${c.id}", a[i].toDouble(), v.toDouble(), .006) } }
                assertEquals("$where company", want.getJSONArray("who").let { a -> List(a.length()) { a.getString(it) } }, m.wants().values.map { it.id }.sorted())
                fun ink(what: String, a: String, b: Int) {
                    inks++
                    assertEquals("$where $what", a, "#" + SheetKit.colour(b))
                }
                val mine = pack.inks(at, seat, null)
                own.inks(at, seat, null).let { if (it.small != mine.small) otherInks++; if (it.number != mine.number) otherInks++ }
                want.getJSONArray("inks").let { ink("small", it.getString(0), mine.small); ink("number", it.getString(1), mine.number) }
                val edge = want.optJSONArray("edge") ?: continue
                val front = checkNotNull(pack.front(at, seat, null))
                want.getJSONArray("behind").let { ink("small behind", it.getString(0), front.behind.small); ink("number behind", it.getString(1), front.behind.number) }
                val b = seat.words[1]
                for (k in 0..4) {
                    val e = edge.getJSONArray(k)
                    assertEquals(where, e.getInt(1) == 1, front.isLeft)
                    near("edge $k", e.getDouble(0), front.edge(b.top + (b.bottom - b.top) * k / 4).toDouble(), .01)
                    edges++
                }
            }
        }
        println("$inks inks and $edges rows of an edge as in the web press; $otherInks inks are others when the app makes its own small copies of the plates")
        assertTrue("$otherInks of $inks", otherInks <= inks / 20)
    }

    @Test
    fun everyShotIsPrinted() {
        val folder = proof ?: return assumeTrue(false)
        val shots = JSONArray(File(folder, "shots.json").readText())
        SheetPaper(folder).use { paper ->
            for (i in 0 until shots.length()) {
                val shot = shots.getJSONObject(i)
                val name = shot.getString("name")
                val pack = open(folder, shot.getString("land"), shot.optString("dress"))
                val seat = place(shot)
                val at = hour(shot.getJSONObject("state"))
                val (w, h) = shot.getInt("W") to shot.getInt("H")
                val jobs = ArrayDeque<Runnable>()
                val press = SheetPress(pack, { at }, { _, _ -> seat }, Executor { jobs.addLast(it) }, {})
                press.open()
                val times = shot.getJSONArray("times").floats()
                val start = System.nanoTime()
                while (!press.printAt(12f, times[0].toDouble(), w, h)) {
                    jobs.removeFirstOrNull()?.run()
                    press.work()
                }
                // A dress comes after the first picture. Here the one with all of it counts.
                if (pack.hasDress && at.dress) {
                    repeat(4) { press.printAt(12f, times[0].toDouble(), w, h); repeat(60) { jobs.removeFirstOrNull()?.run(); press.work() } }
                    checkNotNull(pack.robe)
                    press.printAt(12f, times[0].toDouble(), w, h)
                }
                paper.name("$name+10")
                for (t in times.drop(1)) {
                    assertTrue(press.printAt(12f, "$t".toDouble(), w, h))
                    paper.name("$name+$t")
                }
                val lived = System.nanoTime()
                val still = pack.still(at, seat, w, h)
                val out = ByteArray(still.dots.size * 4)
                still.dots.forEachIndexed { k, dot -> for (c in 0..3) out[k * 4 + c] = (dot shr (if (c == 3) 24 else 16 - 8 * c)).toByte() }
                File(folder, "$name.still").writeBytes(out)
                println("$name: ${press.bytes / 1_000_000} MB with the canvas; living ${(lived - start) / 1_000_000} ms, still ${(System.nanoTime() - lived) / 1_000_000} ms")
                assertTrue("${press.bytes}", press.bytes < 120_000_000)
                paper.lose()
            }
        }
    }
}
