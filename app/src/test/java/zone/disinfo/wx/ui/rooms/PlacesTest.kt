package zone.disinfo.wx.ui.rooms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.WxState
import zone.disinfo.wx.data.*

class PlacesTest {
    @Test
    fun everyPlaceHangsAndNonePartlyBehindAnother() {
        for (width in listOf(268f, 308f, 360f, 588f)) for (large in listOf(false, true)) for (type in listOf(1f, 1.3f, 2f)) for (count in 0..11) {
            if (type > 1.3f && !large) continue
            val words = 50 * type
            val wall = wall(count, width, large, words)
            assertEquals(count, wall.frames.size)
            wall.frames.forEachIndexed { i, a ->
                assertTrue(a.x >= 0 && a.x + a.width <= width + .1f && a.y + a.height + words <= wall.height && a.height > 60)
                for (b in wall.frames.drop(i + 1)) assertTrue(a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height + words <= b.y || b.y + b.height + words <= a.y)
                if (large) assertEquals(width, a.width)
            }
        }
    }

    @Test
    fun aPictureFillsItsFrame() {
        for (frame in listOf(212f to 304f, 132f to 92f, 360f to 184f)) crop(206 to 446, frame).let { (x, y, right, low) ->
            assertTrue(x >= 0 && y >= 0 && right <= 206.01f && low <= 446.01f)
            assertEquals(frame.first / frame.second, (right - x) / (low - y), .01f)
        }
    }

    @Test
    fun theSearchSaysWhatItFound() {
        val state = WxState(AppSettings(), "nyc")
        assertNull(searchSays("", state))
        assertNull(searchSays("B", state))
        assertEquals("Looking", searchSays("Bos", state.copy(searching = true)))
        assertEquals("No place is called \u201cBos\u201d. Try a city near it, or a ZIP.", searchSays("Bos ", state))
        assertNull(searchSays("Bos", state.copy(searchResults = listOf(Place("b", "Boston", 42.0, -71.0)))))
        assertEquals("No connection", searchSays("Bos", state.copy(searchError = "No connection")))
    }
}
