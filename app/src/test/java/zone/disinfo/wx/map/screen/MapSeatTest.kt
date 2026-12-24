package zone.disinfo.wx.map.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.map.paint.PaintScan
import zone.disinfo.wx.map.paint.PaintTimeline
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

class MapSeatTest {
    @Test
    fun `the own position has one seat wherever it is`() {
        val a = Place("here", "Here", 33.7, -84.3, true, 5)
        assertEquals(MapSeats.name("https://x", a), MapSeats.name("https://x", a.copy(lat = 40.0, lon = -74.0, updatedAt = 9)))
        val b = Place("city", "City", 33.7, -84.3)
        assertTrue(MapSeats.name("https://x", b) != MapSeats.name("https://y", b))
    }

    @Test
    fun `the oldest seats go`() {
        var order = emptyList<String>()
        val gone = ArrayList<String>()
        for (i in 0 until 20) MapSeats.take(order, "p$i").let { (stay, go) -> order = stay; gone += go }
        assertEquals((8..19).map { "p$it" }, order)
        assertEquals((0..7).map { "p$it" }, gone)
        assertEquals("p8", MapSeats.take(order, "p8").first.last())
        assertEquals(12, MapSeats.take(order, "p8").first.size)
    }

    private val at = RadarBounds(-85.0, 33.0, -84.0, 34.0)

    private fun line(snow: Boolean) = PaintTimeline(
        listOf(PaintScan("a", 0, RadarPixels(100, 100, 3, ByteArray(30_000) { if (it % 3 == 0) 110 else if (it % 3 == 1 && snow) -1 else 0 }, at)))
    )

    @Test
    fun `where it may be sleet the page can say so`() {
        assertTrue(MapFrost.snow(line(true)))
        assertFalse(MapFrost.snow(line(false)))
        assertFalse(MapFrost.snow(PaintTimeline(emptyList())))
        assertTrue(MapFrost.doubtful(line(true), at, 0.0) { _, _ -> 31.0 })
        assertFalse(MapFrost.doubtful(line(true), at, 0.0) { _, _ -> 15.0 })
        assertFalse(MapFrost.doubtful(line(true), at, 0.0) { _, _ -> null })
        assertNull(MapFrost.known(null, -84.4, 33.7))
    }
}
