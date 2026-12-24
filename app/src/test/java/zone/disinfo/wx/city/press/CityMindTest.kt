package zone.disinfo.wx.city.press

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.Golden.Companion.all
import zone.disinfo.wx.city.press.Golden.Companion.numbers

/** The mind against the web press: 122 moments of two cities, five windows, thirty steps. What the values are rounded to is .00001. */
class CityMindTest {
    private val first = 0

    private fun Golden.name() = numbers.city.id

    /** Light and weather by the numbers of the kit; colours and sky are judged by the inks. */
    @Test
    fun `the light of every hour and every weather is that of the kit`() {
        for (g in Golden.both) {
            val worst = Worst()
            val mind = g.mind()
            for (m in g.moments) {
                val at = "${g.name()} ${m.getString("m")}"
                val a = mind.light(g.ask(m.get("ask")))
                val l = m.getJSONObject("light")
                assertEquals(at, l.getString("name"), a.name.name.lowercase())
                assertEquals(at, m.getString("words"), mind.words(a).name.lowercase())
                assertEquals(at, m.getString("topInk"), mind.topWords(a).name.lowercase())
                assertEquals(at, l.getJSONObject("beacon").getString("c"), a.beacon.colour)
                assertEquals(at, l.getJSONObject("beacon").opt("flash").let { it != null && it != 0 && it != false }, a.beacon.flash)
                worst.see("clock", l.getDouble("c"), a.clock, at)
                worst.see("day", l.getDouble("d"), a.day, at)
                worst.see("lamp", l.getDouble("lamp"), a.lamp, at)
                worst.see("house", l.getDouble("house"), a.house, at)
                worst.see("moon", l.getDouble("moonUp"), a.moonUp, at)
                worst.see("moon way", l.getDouble("mt"), a.moonWay, at)
                val sun = l.optJSONObject("sun")
                assertEquals(at, sun == null, a.sun == null)
                if (sun != null) {
                    worst.see("sun place", sun.getDouble("x"), a.sun!!.x, at)
                    worst.see("sun place", sun.getDouble("y"), a.sun!!.y, at)
                    worst.see("sun low", sun.getDouble("low"), a.sun!!.low, at)
                    assertEquals(at, sun.getInt("side"), a.sun!!.side)
                }
                val w = l.getJSONObject("weather")
                assertEquals(at, w.getString("name"), a.air.weather.name.lowercase())
                for ((name, v) in listOf("few" to a.air.few, "lid" to a.air.lid, "fog" to a.air.fog, "rain" to a.air.rain, "driz" to a.air.drizzle, "bolt" to a.air.bolt, "fall" to a.air.fall, "lie" to a.air.lie, "ice" to a.air.ice, "smoke" to a.air.smoke, "heat" to a.air.heat, "wet" to a.air.wet)) worst.see("weather", w.getDouble(name), v, "$at $name")
                worst.see("wind", w.getDouble("wind"), a.air.wind, at)
                val tone = l.getJSONObject("L")
                for (name in tone.keys()) worst.see("tone", tone.getDouble(name), a.tone[Tone.Part.valueOf(name)], "$at $name")
            }
            println("${g.name()}, light:\n$worst")
            assertEquals(emptyList<String>(), worst.over { .00002 })
        }
    }

    @Test
    fun `every ink of every moment is that of the kit`() {
        for (g in Golden.both) {
            val worst = Worst()
            val mind = g.mind()
            val page = g.page(g.sizes[first]).page
            val n = g.numbers.inks.size
            val f = g.numbers.flats.size
            assertEquals(n * 8 + 256 * 3 + (f + 1) * 6, g.each)
            val mirrors = g.values.getJSONObject("mirror").getJSONArray("rows").let { r -> List(r.length()) { r.getJSONArray(it).numbers() } }.associateBy { it[0].toInt() }
            g.moments.forEachIndexed { m, moment ->
                val at = "${g.name()} ${moment.getString("m")}"
                val pal = mind.frame(g.ask(moment.get("ask")), page).palette
                var i = 0
                fun see(kind: String, x: Int, y: Int, many: Int) = repeat(many) { worst.see(kind, g.ink(m, i++), pal[(y * 256 + x) * 4 + it].toDouble(), "$at, dot $x of row $y, $it") }
                for (x in 1..n) see("ink", x, 0, 4)
                for (x in 1..n) see("manner", x, 1, 4)
                for (x in 0..255) see("sky", x, 3, 3)
                for (x in 0..f) see("line", 200 + x, 4, 3)
                for (x in 0..f) see("bare paper", 230 + x, 4, 3)
                for (x in 1..n) for (k in 0..3) worst.see("mirror", mirrors[x]?.get(k + 1) ?: 0.0, pal[(2 * 256 + x) * 4 + k].toDouble(), "$at ink $x")
            }
            println("${g.name()}, inks (rounded to 1/2048):\n$worst")
            // Half a step of what the values are kept in.
            assertEquals(emptyList<String>(), worst.over { if (it == "mirror") .00002 else .00026 })
        }
    }

    private fun numbersOf(p: PressFrame): Map<String, FloatArray> = mapOf(
        "sky_" to p.sky, "band" to p.band, "wx1" to p.wx1, "wx2" to p.wx2, "wx3" to p.wx3, "sunp" to p.sunp, "moonp" to p.moonp, "moonk" to floatArrayOf(p.moonk), "qb1" to p.qb1, "qb2" to p.qb2, "qb3" to p.qb3, "foot" to p.foot,
        "cw" to p.cw, "ci" to p.ci, "fd" to p.fd, "lp" to p.lp, "lq" to p.lq, "lc" to p.lc, "bz" to p.bz, "paper" to p.paper, "Kband" to p.kBand, "Kcl" to p.kCl, "Kcs" to p.kCs, "Ksun" to p.kSun, "Kmoon" to p.kMoon,
        "Kfog" to p.kFog, "Kline" to p.kLine, "Ksnow" to p.kSnow, "Kwarm" to p.kWarm, "Kflake" to p.kFlake, "nc" to floatArrayOf(p.nc.toFloat()), "nl" to floatArrayOf(p.nl.toFloat()), "nz" to floatArrayOf(p.nz.toFloat()),
    )

    private fun Worst.uniforms(want: JSONObject, p: PressFrame, at: String, without: Set<String> = emptySet()) {
        val here = numbersOf(p)
        for (name in want.keys()) if (name !in without) see(if (name.startsWith("K")) "colours" else name, want.getJSONArray(name).numbers(), checkNotNull(here[name]) { name }, "$at $name")
    }

    private fun Worst.cast(g: Golden, want: List<JSONObject>, p: PressFrame, at: String) {
        val names = p.figures.map { g.numbers.figures[it.figure].name }
        assertEquals(at, want.map { it.getString("who") }, names)
        want.zip(p.figures).forEach { (w, f) ->
            val who = "$at ${w.getString("who")}"
            assertEquals(who, w.getInt("pose"), f.pose)
            assertEquals(who, w.getInt("flat"), f.flat)
            assertEquals(who, w.getInt("flip") != 0, f.flip)
            see("place", w.getDouble("x"), f.x.toDouble(), who)
            see("place", w.getDouble("y"), f.y.toDouble(), who)
            see("bend", w.getDouble("bend"), f.bend.toDouble(), who)
        }
    }

    private fun JSONObject.isHidden() = optInt("hidden") != 0

    @Test
    fun `every number of the last pass and everybody in the picture are those of the kit`() {
        for (g in Golden.both) {
            val worst = Worst()
            val mind = g.mind()
            val page = g.page(g.sizes[first]).page
            val still = g.values.getJSONObject("still")
            for (m in g.moments) {
                val at = "${g.name()} ${m.getString("m")}"
                val p = mind.frame(g.ask(m.get("ask")), page)
                worst.uniforms(m.getJSONObject("frame"), p, at)
                worst.uniforms(still, p, at, setOf("is", "cam"))
                worst.cast(g, m.getJSONArray("cast").all().filterNot { it.isHidden() }, p, at)
            }
            println("${g.name()}, one picture:\n$worst")
            assertEquals(emptyList<String>(), worst.over { .0001 })
        }
    }

    @Test
    fun `whatever moves is where it is on the web page after so many steps`() {
        for (g in Golden.both) {
            val worst = Worst()
            val mind = g.mind()
            val page = g.page(g.sizes[first]).page
            for (m in g.values.getJSONArray("moving").all()) {
                val at = "${g.name()} ${m.getString("m")} step ${m.getInt("step")}"
                val p = mind.frame(g.ask(m.get("ask"), m.getDouble("step"), true), page)
                worst.uniforms(m.getJSONObject("frame"), p, at, setOf("cam"))
                worst.cast(g, m.getJSONArray("cast").all().filterNot { it.isHidden() }, p, at)
            }
            println("${g.name()}, moving:\n$worst")
            assertEquals(emptyList<String>(), worst.over { .0001 })
        }
    }

    @Test
    fun `five windows look at the drawing as the web page does`() {
        for (g in Golden.both) {
            val worst = Worst()
            val scene = g.values.getJSONObject("scene")
            for ((want, got) in scene.getJSONArray("boxes").all().zip(g.scene.boxes)) {
                assertEquals(want.getString("n") + want.getString("kind") + want.optString("flat"), got.name + got.kind + got.flat)
                worst.see("life", want.getJSONArray("box").numbers(), FloatArray(4) { got.box[it].toFloat() }, "${g.name()} ${got.name}")
            }
            assertEquals(scene.getJSONArray("boxes").length(), g.scene.boxes.size)
            val mind = g.mind()
            for ((nr, z) in g.sizes.withIndex()) {
                val at = "${g.name()} ${z.getJSONArray("size")}"
                val placed = g.page(z)
                val out = z.getJSONObject("camera").getJSONObject("out")
                val look = placed.look
                worst.see("scale", out.getDouble("s"), look.scale, at)
                worst.see("corner", out.getDouble("x0"), look.x0, at)
                worst.see("corner", out.getDouble("y0"), look.y0, at)
                worst.see("slide", out.getDouble("slide"), look.slide, at)
                worst.see("cost", out.getDouble("cost"), look.cost, at)
                assertEquals(at, out.getJSONArray("lost").length(), look.lost.size)
                val num = out.optJSONObject("num")
                assertEquals(at, num == null, look.number == null)
                if (num != null) {
                    worst.see("number", num.getDouble("x"), look.number!!.left, at)
                    worst.see("number", num.getDouble("y"), look.number.top, at)
                    worst.see("number", num.getDouble("k"), look.number.size, at)
                    val box = z.getJSONObject("number")
                    worst.see("number", box.getDouble("height"), placed.numberHeight!!, at)
                    worst.see("number", box.getDouble("bottom"), placed.numberTop!! + placed.numberHeight, at)
                    assertEquals(at, box.isNull("right"), placed.numberRight == null)
                    if (!box.isNull("right")) worst.see("number", box.getDouble("right"), placed.numberRight!!, at)
                }
                assertEquals(at, z.getInt("panel").toDouble(), z.getJSONArray("size").numbers().let { (w, h) -> PageLayout.panel(w, h) }, 0.0)
                assertEquals(at, z.getJSONArray("dots").numbers().toList(), listOf(placed.page.lay.width.toDouble(), placed.page.lay.height.toDouble()))
                if (look.lost.none { it.under == "words" }) assertTrue(at, placed.wordsRoom >= z.getJSONObject("camera").getJSONObject("in").getJSONObject("head").getDouble("words"))
                worst.see("band", z.getJSONObject("cam").getJSONArray("band").numbers(), placed.page.band!!, at)
                if (nr == first) continue
                val beside = z.getInt("panel") > 0
                val always = z.getJSONObject("always")
                val differs = z.getJSONArray("differs").all().associateBy { it.getString("m") }
                for (m in g.moments) {
                    val name = "$at ${m.getString("m")}"
                    val p = mind.frame(g.ask(m.get("ask")), placed.page)
                    val d = differs[m.getString("m")]
                    val want = JSONObject(m.getJSONObject("frame").toString())
                    for (k in always.keys()) want.put(k, always.get(k))
                    d?.keys()?.forEach { if (it != "m" && it != "hidden") want.put(it, d.get(it)) }
                    // Beside the picture the web page leaves the boxes of the size before; qb3 says that nobody asks for them.
                    worst.uniforms(want, p, name, if (beside) setOf("cam", "qb1", "qb2") else setOf("cam"))
                    val hidden = d?.optJSONArray("hidden")?.let { h -> List(h.length()) { h.get(it).toString() } }
                    val cast = m.getJSONArray("cast").all().filterIndexed { i, it -> if (hidden == null) !it.isHidden() else it.getString("who") !in hidden && "$i" !in hidden }
                    worst.cast(g, cast, p, name)
                }
            }
            println("${g.name()}, windows:\n$worst")
            assertEquals(emptyList<String>(), worst.over { .0001 })
        }
    }

    @Test
    fun `wood and paper are those of the kit`() {
        for (g in Golden.both) {
            val worst = Worst()
            val engine = g.values.getJSONObject("engine")
            val city = g.mind().city
            worst.see("tint", engine.getJSONArray("tint").numbers(), city.tint, "tint")
            val rows = engine.getJSONObject("tab").getJSONArray("rows")
            assertEquals(g.numbers.inks.size + 1, rows.length())
            for (r in 0 until rows.length()) worst.see("grain", rows.getJSONArray(r).numbers(), city.grain.copyOfRange(r * 16, r * 16 + 16), "row $r")
            println("${g.name()}, wood:\n$worst")
            assertEquals(emptyList<String>(), worst.over { .00002 })
        }
    }

    @Test
    fun `the palette is only written anew for another light`() {
        val mind = Golden.door.mind()
        val page = Golden.door.page(Golden.door.sizes[first]).page
        val turn = mind.frame(PressMoment(13.0), page).paletteTurn
        assertEquals(turn, mind.frame(PressMoment(13.0, 7.0, true), page).paletteTurn)
        assertEquals(turn, mind.frame(PressMoment(13.0, 7.25, true), page).paletteTurn)
        assertTrue(turn != mind.frame(PressMoment(13.5), page).paletteTurn)
    }
}
