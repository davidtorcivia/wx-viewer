package zone.disinfo.wx.map.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.LinesPlanner
import zone.disinfo.wx.map.words.SpotWords
import zone.disinfo.wx.map.words.World

class MapFrameTest {
    private val phone = MapFrame(412f, 725f, top = 24f, bottom = 24f)
    private val glasses =
        listOf(phone, MapFrame(320f, 480f, 24f, 48f), MapFrame(360f, 780f, 40f, 16f), MapFrame(780f, 360f, 24f, 24f, 48f, 48f), MapFrame(1280f, 800f, 24f, 24f), MapFrame(412f, 340f))
    private val all = glasses.flatMap { f -> listOf(1f, 1.3f, 2f, 3f).map { f.copy(largeType = it) } }

    @Test
    fun `the foot is low and the page words stand where the other pages have them`() {
        assertTrue("${phone.height - phone.bottom - phone.footTop}", phone.height - phone.bottom - phone.footTop <= 76)
        // Material: 80 high, an icon of 32, 4 of air and the word, all of it in the middle.
        for (word in listOf(16.2f, 26f)) assertEquals(80 - (80 - 36 - word) / 2 - word / 2, 80 - MapFrame.TAB_MIDDLE, .01f)
        // The scale and the words of the other pages do not run into each other.
        assertTrue(phone.line + MapFrame.KNOB + 8 < phone.tabMiddle - MapFrame.TAB * .6f)
    }

    @Test
    fun `every sign has room for a finger, on the glass, off the system's bars and off the others`() {
        for (f in all) {
            val rooms = listOf(f.search, f.settings, f.credit, f.home, f.play, f.scale)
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
    fun `however large the type, words cover no more than a fifth`() {
        for (f in all) {
            assertTrue("${f.covered()} of $f", f.covered() + LinesPlanner.SHARE + SpotWords.SHARE <= .2001f || f.type == 1f)
            assertTrue(f.type in 1f..1.6f)
        }
        assertTrue(phone.copy(largeType = 2f).type in 1.3f..1.6f)
        // As it is on the client's phone.
        assertTrue("${phone.covered()}", phone.covered() < .08f)
    }

    @Test
    fun `times and names keep off what stands there and only that`() {
        val quiet = phone.taken(noticed = false, strayed = false)
        val loud = phone.taken(noticed = true, strayed = true)
        assertEquals(quiet.size + 1, loud.size)
        assertTrue(loud.first().top < quiet.first().top)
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
}
