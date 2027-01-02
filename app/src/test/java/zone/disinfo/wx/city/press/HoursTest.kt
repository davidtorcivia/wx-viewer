package zone.disinfo.wx.city.press

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A forecast that is not the city's own example: whatever it says, there is a picture, and only of those who belong to its weather. */
class HoursTest {
    private val g = Golden.door
    private val day = DayLight(6.0, 19.0)
    private val page = g.page(g.sizes[0]).page

    private fun mind(hours: Hours, last: Double = 47.0) = CityMind(g.numbers, hours, Company.Weather, last = last)

    private fun sound(p: PressFrame) {
        for (v in listOf(p.palette, p.band, p.wx1, p.wx2, p.wx3, p.sunp, p.moonp, p.cw, p.ci, p.lp, p.lq, p.lc, p.bz, p.kBand, p.kFog, p.kCl, p.kCs, p.kSnow, p.kFlake)) assertTrue(v.all { it.isFinite() })
        assertTrue(p.figures.all { it.x.isFinite() && it.y.isFinite() && it.pose >= 0 })
    }

    @Test
    fun `a weather nobody knows is a grey sky`() {
        assertEquals(Weather.Overcast, Hours.weather("frogs"))
        assertEquals(Weather.Overcast, Hours.weather(null))
        assertEquals(Weather.Thunder, Hours.weather("thunder"))
        for (w in Weather.entries) assertEquals(w, Hours.weather(w.name.lowercase()))
    }

    @Test
    fun `strange amounts and winds are held in bounds`() {
        for (amount in listOf(-3.0, 0.0, 7.0, Double.NaN, Double.POSITIVE_INFINITY)) for (wind in listOf(null, -4.0, Double.NaN, Double.NEGATIVE_INFINITY, 0.0, 180.0)) for (w in Weather.entries) {
            val m = mind(Hours(8.0, listOf(Spell(0.0, w, amount, wind)), listOf(day)))
            for (hour in listOf(0.0, 9.5, 14.0)) sound(m.frame(PressMoment(hour, 3.5, true), page))
        }
    }

    @Test
    fun `every weather has a picture on days of every length`() {
        val days = listOf(DayLight.ALWAYS, DayLight.NEVER, DayLight(11.9, 12.1), DayLight(.1, 23.9), DayLight(3.0, 22.9), DayLight(2.95, 24.8), DayLight(-.3, 23.0), DayLight.always(14.5), DayLight.never(13.4), day)
        for (d in days) for (w in Weather.entries) {
            val m = mind(Hours(0.0, listOf(Spell(0.0, w)), listOf(d), listOf(MoonNight(.5, 18.0, 30.0))))
            var hour = 0.0
            while (hour < 24) {
                sound(m.frame(PressMoment(hour), page))
                hour += .75
            }
        }
    }

    @Test
    fun `the light goes on without a jump over midnight and from one day to the next`() {
        // By the rule alone. Two things do jump, here as on the web page: a city's own colours for a light, as the door has them, in the middle between
        // two lights; and the light of a moon that rises or sets in the dark. So this is a city without the one and a night without the other.
        val north = listOf(DayLight(2.95, 24.8), DayLight(-.3, 21.5), DayLight.always(14.5), DayLight.never(13.4)).map(::listOf)
        // Alaska: the days on which the sun first goes down after midnight, and the last one with a night in Utqiagvik and the first without.
        val turning = listOf(listOf(DayLight(3.67, 23.97), DayLight(3.61, 24.03)), listOf(DayLight(3.25, 25.82), DayLight.always(14.4)), listOf(DayLight.always(14.55), DayLight(3.1, 25.7)))
        for (d in listOf(listOf(day), listOf(DayLight(6.0, 19.0), DayLight(6.03, 18.97)), listOf(DayLight(3.0, 23.0)), listOf(DayLight.ALWAYS), listOf(DayLight.NEVER)) + north + turning) {
            val m = CityMind(Golden.sample.numbers, Hours(0.0, listOf(Spell(0.0, Weather.Clear)), d, listOf(MoonNight(.5, 12.1, 12.2))))
            var last: Light? = null
            for (i in 0..960) {
                val a = m.light(PressMoment(i / 20.0))
                last?.let { l -> for (k in a.tone.v.indices) assertEquals("${d[0].sunrise}..${d[0].sunset} at ${i / 20.0}, number $k", l.tone.v[k], a.tone.v[k], .09) }
                last = a
            }
        }
    }

    @Test
    fun `there is no sun on a day without one and always one on a day without night`() {
        fun suns(d: DayLight) = mind(Hours(0.0, listOf(Spell(0.0, Weather.Clear)), listOf(d))).let { m -> (0..23).count { m.light(PressMoment(it.toDouble())).sun != null } }
        assertEquals(0, suns(DayLight.NEVER))
        assertEquals(24, suns(DayLight.ALWAYS))
        assertEquals(0, suns(DayLight.never(13.4)))
        assertEquals(24, suns(DayLight.always(14.5)))
    }

    @Test
    fun `a sun that sets after midnight is there until it does`() {
        fun sun(d: DayLight, clock: Double) = mind(Hours(0.0, listOf(Spell(0.0, Weather.Clear)), listOf(d))).light(PressMoment(clock)).sun
        val late = DayLight(2.95, 24.8)
        assertNotNull(sun(late, .5))
        assertNotNull(sun(late, 23.9))
        assertNull(sun(late, 1.9))
        assertEquals("on the evening's side", -1, sun(late, .5)!!.side)
        // And one that rose before midnight, as a far clock has it.
        val early = DayLight(-.3, 23.0)
        assertNotNull(sun(early, 23.9))
        assertEquals(1, sun(early, 23.9)!!.side)
    }

    @Test
    fun `a clock is read near noon and an ordinary one stays as it is`() {
        val late = DayLight(2.95, 24.8)
        assertEquals(listOf(24.5, 25.8, 1.9, 23.9), listOf(.5, 1.8, 1.9, 23.9).map(late::near))
        assertEquals(listOf(-.25, 23.25), listOf(23.75, 23.25).map(DayLight(-.3, 23.0)::near))
        // To the last bit, or the golden numbers of the cities move.
        for (d in listOf(DayLight(7.1, 16.3), DayLight(5.1, 20.4))) for (i in 0..1000) (d.sunrise + (d.sunset - d.sunrise) * i / 1000).let { assertEquals(it, d.near(it), 0.0) }
        for (i in 0 until 2400) assertEquals(i / 100.0, DayLight.ALWAYS.near(i / 100.0), 0.0)
    }

    @Test
    fun `each night has its own moon`() {
        val h = Hours(14.0, listOf(Spell(0.0, Weather.Clear)), listOf(day), listOf(MoonNight(.1, 19.0, 22.0), MoonNight(.5, 18.0, 30.0)))
        val m = mind(h)
        assertTrue(m.light(PressMoment(7.0)).let { it.moonUp > .9 && it.moonAge == .1 })
        // Two in the morning belongs to the evening before: that moon has set.
        assertEquals(0.0, m.light(PressMoment(12.0)).moonUp, 0.0)
        assertTrue(m.light(PressMoment(36.0)).let { it.moonUp > .9 && it.moonAge == .5 })
    }

    @Test
    fun `hours of one weather become one spell`() {
        val rain = HourSky(Weather.Rain, .5, 9.0)
        val h = Hours.of(7.0, listOf(rain, rain, HourSky(Weather.Rain, .8, 9.0), HourSky(Weather.Clear), HourSky(Weather.Clear)), listOf(day))
        assertEquals(listOf(0.0, 2.0, 3.0), h.spells.map { it.from })
        assertEquals(9.0, h.air(0.0).wind, 0.0)
        assertNull(h.temperature(1.0))
        val warm = Hours.of(7.0, listOf(HourSky(Weather.Clear, temperature = 50.0), HourSky(Weather.Clear), HourSky(Weather.Clear, temperature = 54.0)), listOf(day))
        assertEquals(listOf(50.0, 50.0, 50.625, 52.0, 54.0, 54.0), listOf(-1.0, 0.0, .5, 1.0, 2.0, 9.0).map { warm.temperature(it) })
        assertEquals(1, warm.spells.size)
    }

    @Test
    fun `rain and snow fall and nothing else does`() {
        for (w in Weather.entries) {
            val p = mind(Hours(12.0, listOf(Spell(0.0, w, .7)), listOf(day))).frame(PressMoment(0.0, 1.0, true), page)
            assertEquals("$w", w in setOf(Weather.Rain, Weather.Drizzle, Weather.Thunder, Weather.Snow, Weather.Ice), p.falls)
            if (p.falls) assertTrue(p.moves)
            assertFalse(mind(Hours(12.0, listOf(Spell(0.0, w, .7)), listOf(day))).frame(PressMoment(0.0), page).moves)
        }
        // A part of a step moves the rain by a part of its way, so it can be printed oftener than the rest.
        val m = mind(Hours(12.0, listOf(Spell(0.0, Weather.Rain)), listOf(day)))
        assertEquals(10.25f, m.frame(PressMoment(0.0, 10.25, true), page).wx3[0], 0f)
    }

    private fun names(m: CityMind, list: List<Int>) = list.map { g.numbers.figures[it].name }.toSet()

    @Test
    fun `whoever is in a picture is among those it needs`() {
        for (g in Golden.both) for (company in Company.entries) {
            val m = g.mind(company)
            for (i in 0..470) {
                val moment = PressMoment(i / 10.0, i.toDouble(), true)
                val now = m.needs(moment).now
                assertTrue("${g.numbers.city.id} $company at ${i / 10.0}", m.frame(moment, g.page(g.sizes[0]).page).figures.all { it.figure in now })
            }
            for (w in Weather.entries) for (c in 0..47) {
                val moment = PressMoment(0.0, wish = Wish(w, c / 2.0))
                val now = m.needs(moment).now
                assertTrue("${g.numbers.city.id} $w at ${c / 2.0}", m.frame(moment, g.page(g.sizes[0]).page).figures.all { it.figure in now })
            }
        }
    }

    @Test
    fun `sheets for a weather are wanted before it comes and leave after it`() {
        val m = mind(Hours(8.0, listOf(Spell(0.0, Weather.Clear), Spell(10.0, Weather.Snow), Spell(20.0, Weather.Clear)), listOf(day)))
        val snow = g.numbers.story.people.filter { it.weathers == listOf(Weather.Snow) || it.weathers?.contains(Weather.Snow) == true && Weather.Clear !in it.weathers }.map { it.who }.toSet()
        assertTrue(snow.isNotEmpty())
        val moments = (0..230).map { it / 10.0 }
        val now = moments.filter { t -> m.needs(PressMoment(t)).now.any { g.numbers.figures[it].name in snow } }
        val soon = moments.filter { t -> m.needs(PressMoment(t)).next.any { g.numbers.figures[it].name in snow } }
        assertTrue("$now", now.isNotEmpty() && now.all { it in 9.0..20.0 })
        assertTrue("$soon", soon.isNotEmpty() && soon.min() < now.min() && soon.max() > now.max() && soon.min() >= 5.9)
        assertTrue(names(m, m.needs(PressMoment(1.0)).let { it.now + it.next }).none { it in snow })
        // Nobody of the sample's own hours comes in a forecast.
        val own = g.numbers.story.people.filter { it.weathers == null }.map { it.who }.toSet() - g.numbers.story.people.filter { it.weathers != null }.map { it.who }.toSet()
        assertTrue(moments.none { t -> m.frame(PressMoment(t), page).figures.any { g.numbers.figures[it.figure].name in own } })
    }

    @Test
    fun `needs are the same object while nothing has changed and never more than the room for them`() {
        val weights = IntArray(g.numbers.figures.size) { 3_000_000 }
        val m = CityMind(g.numbers, g.hours, Company.Story, weights)
        assertSame(m.needs(PressMoment(9.0)), m.needs(PressMoment(9.0, 5.0, true)))
        for (h in 0..47) m.needs(PressMoment(h.toDouble())).let { n ->
            assertTrue(n.next.size <= 2)
            assertTrue(n.now.intersect(n.next.toSet()).isEmpty())
            assertEquals(n.now.size + n.next.size, n.now.plus(n.next).distinct().size)
        }
    }

    @Test
    fun `words are pale by night and dark by day and never told by the example in a forecast`() {
        val m = mind(Hours(0.0, listOf(Spell(0.0, Weather.Clear)), listOf(day)))
        assertEquals(WordInk.Pale, m.frame(PressMoment(1.0), page).words)
        assertEquals(WordInk.Dark, m.frame(PressMoment(12.0), page).words)
    }

    @Test
    fun `windows of every size have a picture inside the sheet`() {
        for (g in Golden.both) for (w in listOf(1.0, 200.0, 320.0, 412.0, 600.0, 1280.0, 2000.0)) for (h in listOf(1.0, 300.0, 640.0, 915.0, 1400.0)) for (over in listOf(true, false)) {
            val p = PageLayout.place(PressWindow(w, h, 2.0, if (over) h * .25 else 0.0, if (over) 40.0 else 0.0, h - if (over) 120.0 else 0.0, 1.73, if (over) 116.0 else 0.0), g.scene)
            val lay = p.page.lay
            assertTrue("$w x $h", lay.dots > 0 && lay.dots.isFinite() && lay.width >= 1 && lay.height >= 1)
            // To the sides the sheet always reaches; up and down the camera may see bare paper rather than hide somebody.
            assertTrue("$w x $h", lay.x0 >= g.numbers.city.master[0] - .01 && lay.x0 + lay.width / lay.dots <= g.numbers.city.master[2] + .01)
            sound(g.mind().frame(PressMoment(20.0, 9.0, true), p.page))
        }
    }

    /** Under a doorway the names of places stand on the beam, however far down the bar of the phone pushes them; with nothing above it the number keeps clear of the edge. */
    @Test
    fun `the names of places stay on the beam and the number off the upper edge`() {
        val scene = Golden.door.scene
        val beam = checkNotNull(scene.lintel)
        for ((w, h) in listOf(320.0 to 568.0, 360.0 to 640.0, 412.0 to 725.0, 412.0 to 915.0)) for (names in listOf(43.4, 56.0, 64.0)) {
            val foot = h - 120
            val look = PageLayout.place(PressWindow(w, h, 2.0, names + 92, names, foot, 1.73, 116.0), scene).look
            val low = scene.boxes.filter { it.kind == "life" }.maxOf { (it.box[3] - look.y0) * look.scale }
            // One thing is dearer than the names: that nobody stands behind what covers the lower edge. Then the sheet hangs as low as they allow.
            val asLowAsItMay = low >= foot - 8.01
            val edge = (beam - look.y0) * look.scale
            assertTrue("$w x $h, names to $names, beam to $edge, people to $low of $foot", edge >= names - if (asLowAsItMay) 1.0 else .01)
        }
        for ((w, h) in listOf(490.0 to 412.0, 470.0 to 360.0, 700.0 to 800.0)) {
            val at = checkNotNull(PageLayout.place(PressWindow(w, h, 2.0, 0.0, 0.0, h, 1.73, 116.0), scene).numberTop)
            assertTrue("$w x $h: $at", at >= 26)
        }
    }

    @Test
    fun `nobody stands behind what covers the lower edge`() {
        // The strip of hours grows, as with details open: the picture lifts everybody over it or the camera says who is lost.
        for (foot in listOf(605.0, 560.0, 500.0, 440.0)) {
            val p = PageLayout.place(PressWindow(412.0, 725.0, 2.0, 172.0, 46.0, foot, 1.73, 116.0), g.scene)
            val hidden = g.scene.boxes.filter { it.kind == "life" && (it.box[3] - p.look.y0) * p.look.scale > foot + .5 }.map { it.name }
            assertEquals("$foot", hidden.toSet(), p.look.lost.filter { it.under == "foot" && it.what in hidden }.map { it.what }.toSet())
            assertNotNull(p.page.foot)
        }
        assertNull(PageLayout.place(PressWindow(767.0, 800.0, 2.0, 0.0, 0.0, 800.0, 1.73, 0.0), g.scene).page.foot)
    }
}
