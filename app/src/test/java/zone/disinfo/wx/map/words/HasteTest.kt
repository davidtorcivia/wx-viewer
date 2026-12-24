package zone.disinfo.wx.map.words

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HasteTest {
    private fun at(dp: Double, zoom: Double = 9.4) = Camera(.25 + dp / World.dp(zoom), .4, zoom, 412f, 892f)

    @Test
    fun timesStandInASlowDragAndGoInAFastOne() {
        val slow = Haste()
        for (i in 0..60) assertEquals(1f, slow.of(at(i * 2.0), 1 / 60.0), 0f)
        val fast = Haste()
        var calm = 1f
        for (i in 0..10) calm = fast.of(at(i * 25.0), 1 / 60.0)
        assertEquals(0f, calm, 0f)
        var pictures = 0
        while (fast.of(at(250.0), 1 / 60.0) < 1f && pictures < 100) pictures++
        assertTrue("$pictures", pictures in 10..20)
    }

    @Test
    fun aZoomThrowsThemToo() {
        val h = Haste()
        var calm = 1f
        for (i in 0..10) calm = h.of(at(0.0, 9.4 + i * .08), 1 / 60.0)
        assertEquals(0f, calm, 0f)
    }
}
