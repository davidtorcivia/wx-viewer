package zone.disinfo.wx.map.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.Figure
import zone.disinfo.wx.map.words.Halo
import zone.disinfo.wx.map.words.JvmMeasure
import zone.disinfo.wx.map.words.LinesPlanner
import zone.disinfo.wx.map.words.RainWordsState
import zone.disinfo.wx.map.words.SpotWords
import zone.disinfo.wx.map.words.World

class MapFrameTest {
    private val phone = MapFrame(412f, 725f, top = 24f, bottom = 24f)
    private val glasses =
        listOf(phone, MapFrame(320f, 568f, 24f, 24f), MapFrame(320f, 480f, 24f, 48f), MapFrame(640f, 360f, 24f, 24f), MapFrame(360f, 780f, 40f, 16f), MapFrame(780f, 360f, 24f, 24f, 48f, 48f), MapFrame(1280f, 800f, 24f, 24f), MapFrame(412f, 340f))
    private val all = glasses.flatMap { f -> listOf(1f, 1.3f, 2f, 3f).flatMap { t -> listOf(1, 2).map { f.copy(largeType = t, noticeLines = it) } } }

    @Test
    fun `the foot is low and the signs of the pages stand clear of the scale`() {
        assertTrue("${phone.height - phone.bottom - phone.footTop}", phone.height - phone.bottom - phone.footTop <= 76)
        // The scale and the signs of the pages do not run into each other.
        assertTrue(phone.line + MapFrame.KNOB + 8 < phone.signMiddle - MapFrame.SIGN / 2)
    }

    @Test
    fun `every sign has room for a finger, on the glass, off the system's bars and off the others`() {
        for (f in all) {
            val rooms = listOf(f.search, f.settings, f.credit, f.here, f.home, f.play, f.scale)
            for (r in rooms) {
                assertTrue("$r", r.right - r.left >= 48 && r.bottom - r.top >= 48)
                assertTrue("$r in $f", r.inside(Box(f.left, f.top, f.width - f.right, f.height - f.bottom - MapFrame.TABS)) >= 0)
            }
            for ((i, a) in rooms.withIndex()) for (b in rooms.drop(i + 1)) assertTrue("$a and $b", a.gap(b) >= 0)
            assertTrue(f.lineFrom >= f.scale.left && f.lineTo <= f.scale.right)
            // The line that says what is wrong stands above the time and below the signs' ink.
            assertTrue(f.notice.bottom <= f.footTop)
            assertTrue(f.credit.bottom - 6 <= f.notice.top + .01f)
        }
    }

    @Test
    fun `whoever asks for large type gets it on every glass`() {
        for (f in all) {
            assertTrue("${f.type} of $f", f.type >= minOf(f.largeType, 1.3f) && f.type <= minOf(f.largeType, 1.6f))
            for ((now, usual) in listOf(f.timeSize to MapFrame.TIME, f.noticeSize to MapFrame.NOTICE, f.ownersSize to MapFrame.OWNERS))
                assertEquals(usual * f.type, now, .001f)
            assertEquals(f.type, MapFrame.grown(f.width, f.height, f.largeType), 0f)
        }
        // Turned sideways the same phone does not take it back.
        assertTrue(phone.copy(largeType = 2f).type >= 1.45f)
        assertTrue(MapFrame(725f, 412f, 24f, 24f, largeType = 2f).type >= 1.3f)
        assertTrue("${phone.height - phone.bottom - phone.copy(largeType = 2f).footTop}", phone.height - phone.bottom - phone.copy(largeType = 2f).footTop <= 82.5f)
    }

    @Test
    fun `whatever stands there, four fifths of the map are seen`() {
        val long = SpotWords("Very heavy rain", "Flash Flood Warning until 10:15 AM", 4, PrecipKind.RAIN)
        var most = 0f to phone
        for (f in all) {
            // While all is well there is room for the time of an arrival on every glass.
            val quiet = f.left(noticed = false)
            assertTrue("$quiet of $f", quiet > .02f && f.covered(noticed = false) + quiet <= .2001f)
            val figure = long.figure(f.type, f.width, f.height, JvmMeasure)
            assertTrue(2 * figure.halfWidth <= f.width - 32)
            // The reading grows too, wherever the glass is wide enough for its words.
            assertTrue("${figure.timeSize} ${figure.halfWidth * 2} of $f", figure.timeSize >= minOf(f.type, 1.3f) * SpotWords.SIZE * Figure.TIME - .1f || 2 * figure.halfWidth > f.width - 48)
            val reading = figure.box(0f, 0f).area / (f.width * f.height)
            val times = RainWordsState.share(f.left(noticed = true), figure, f.width * f.height)
            val sum = f.covered(noticed = true) + reading + times
            // The arrival times give way before anything the person asked for grows small.
            assertTrue("$sum of $f", sum <= .2001f || times == 0f)
            // A phone held upright keeps the fifth with everything on it at once.
            if (f.height >= 700) assertTrue("$sum of $f", sum <= .2001f)
            // The longest line there is; it is broken only where it is wider than its room.
            val line = JvmMeasure.page("Some of this may be sleet or freezing rain", f.noticeSize)
            if (f.noticeLines == if (line > f.notice.right - f.notice.left) 2 else 1) most = maxOf(most, sum to f, compareBy { it.first })
        }
        // The worst there is: half a split phone, large type, a line at the foot, a reading with its warning.
        assertTrue("$most", most.first <= .36f)
        // As it is on the client's phone.
        assertTrue("${phone.covered(noticed = true)}", phone.covered(noticed = true) < .09f)
        assertEquals(LinesPlanner.SHARE, RainWordsState.share(phone.left(noticed = true), null, 412f * 725), 0f)
    }

    @Test
    fun `the makers of the land are named in full on every glass, and nothing lies on them`() {
        // The letters in the file are the lightest; those on the map are a little heavier and wider.
        val whole = JvmMeasure.page("OpenFreeMap \u00a9 OpenMapTiles  Data from OpenStreetMap", 1f)
        val half = maxOf(JvmMeasure.page("OpenFreeMap \u00a9 OpenMapTiles", 1f), JvmMeasure.page("Data from OpenStreetMap", 1f))
        assertTrue("$whole", MapFrame.OWNERS_WIDE / whole in 1.01f..1.06f)
        assertTrue("$half", MapFrame.OWNERS_HALF / half in 1.01f..1.06f)
        for (f in all) {
            assertTrue("${f.owners} of $f", f.owners.left >= f.home.right && f.owners.right <= f.width - f.right)
            assertTrue(f.owners.gap(f.home) >= 0 && f.owners.bottom <= f.notice.top + 4 && f.owners.top > f.settings.bottom)
            assertTrue(f.taken(noticed = true, strayed = true, naming = true).any { f.owners.inside(it) >= 3 })
            assertTrue(f.taken(noticed = true, strayed = true).none { f.owners.inside(it) >= 0 })
        }
        assertEquals(1, phone.ownersLines)
        assertEquals(2, MapFrame(320f, 568f).ownersLines)
    }

    @Test
    fun `the room kept free of names is where the sign is drawn`() {
        for (f in all) for ((room, middle) in listOf(f.credit to MapFrame.LOW, f.here to MapFrame.LOW, f.home to MapFrame.LOW, f.search to 24f, f.settings to 24f)) {
            // The sight is the largest: a ring in a cross 9.4 to each side, a pen of 1.8 and the rim.
            val half = 9.4f + .9f + Halo.reach
            val x = (room.left + room.right) / 2
            val y = room.top + middle
            val sign = Box(x - half, y - half, x + half, y + half)
            val kept = f.taken(noticed = false, strayed = true).filter { it.right - it.left < 40 }
            assertTrue("$sign in $kept", kept.any { sign.inside(it) >= 0 && it.right - it.left <= 28.01f && it.bottom - it.top <= 28.01f })
        }
    }

    @Test
    fun `times and names keep off what stands there and only that`() {
        val quiet = phone.taken(noticed = false, strayed = false)
        val loud = phone.taken(noticed = true, strayed = true)
        assertEquals(quiet.size + 1, loud.size)
        assertTrue(loud.first().top < quiet.first().top)
        // The way to the person's own position is always there, that back to a chosen place only when it is needed.
        for (all in listOf(quiet, loud)) assertTrue(all.any { it.gap(phone.here) < 0 && it.right - it.left < 40 })
        assertTrue(loud.any { it.gap(phone.home) < 0 } && quiet.none { it.gap(phone.home) < 0 })
        // Nothing is written under the system's clock.
        assertTrue(quiet.any { Box(0f, 0f, 412f, 24f).inside(it) >= 0 })
        // The middle of the map is free.
        for (b in loud) assertTrue(b.gap(Box(60f, 90f, 350f, 560f)) >= 0)
    }

    @Test
    fun `the way back shows only when the place is out of sight`() {
        val x = World.x(-84.37)
        val y = World.y(33.8)
        val camera = Camera(x, y, 9.4, 412f, 725f)
        fun moved(right: Float, down: Float) = phone.lost(camera.copy(x = x + right / camera.scale, y = y + down / camera.scale), x, y)
        assertFalse(moved(0f, 0f))
        assertFalse(moved(150f, 200f))
        assertTrue(moved(210f, 0f))
        assertTrue(moved(0f, 345f))
        // Behind the scale it cannot be seen either.
        assertTrue(moved(0f, -300f))
    }

    @Test
    fun `a layer of the air leaves four fifths of the map too`() {
        val long = SpotWords("54 mph", "Flash Flood Warning until 10:15 AM", 0, PrecipKind.RAIN)
        for (glass in all) for (layer in MapLayer.entries.drop(1)) {
            val f = glass.copy(letters = layer.word.length)
            assertTrue("${f.type} of $f", f.type >= minOf(f.largeType, 1.3f))
            assertTrue("$layer at ${f.layerSize}", 12 + JvmMeasure.page(layer.word, f.layerSize) + MapFrame.NOTCH_AWAY + MapFrame.NOTCH / 2 <= f.layer.right - f.layer.left)
            val figure = long.figure(f.type, f.width, f.height, JvmMeasure)
            assertTrue("${figure.halfWidth} on $f", 2 * figure.halfWidth <= f.width - 32)
            if (f.height < 700) continue
            val sum = f.covered(noticed = true) + figure.box(0f, 0f).area / (f.width * f.height)
            assertTrue("$sum of $f", sum <= .2001f)
        }
    }

    @Test
    fun `the choice of layers has rooms for the finger and lies on nothing`() {
        for ((w, h, type) in listOf(Triple(360f, 640f, 1f), Triple(360f, 640f, 2f), Triple(412f, 892f, 1f), Triple(412f, 892f, 2f), Triple(892f, 412f, 1f), Triple(892f, 412f, 2f), Triple(800f, 360f, 2f))) {
            val f = MapFrame(w, h, 24f, 24f, largeType = type)
            val rooms = f.choices(MapLayer.entries.size)
            assertEquals(f.layer, rooms.first())
            for ((i, r) in rooms.withIndex()) {
                assertTrue("$w x $h: $r", r.bottom - r.top >= 48 && r.right - r.left >= 48)
                for (o in listOf(f.search, f.settings, f.play, f.scale, f.here, f.home)) assertTrue("$w x $h at $type: $r on $o", r.gap(o) >= 0)
                for (j in 0 until i) assertTrue(r.gap(rooms[j]) >= 0)
            }
            assertTrue("room for the ear", f.spoken.right - f.spoken.left > 20 && f.spoken.gap(f.layer) >= 0)
            // No name of the land under the word, and none under the open choice.
            val word = f.layer.let { Box(it.left + 12, (it.top + it.bottom) / 2 - 5, it.right - 4, (it.top + it.bottom) / 2 + 5) }
            assertTrue(f.taken(false, false).any { word.inside(it) >= 0 })
            for (r in rooms) assertTrue(f.taken(false, false, open = rooms.size).any { it.gap(Box(r.left + 14, r.top + 20, r.left + 40, r.top + 28)) < 0 })
        }
    }
}
