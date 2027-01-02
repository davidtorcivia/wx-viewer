package zone.disinfo.wx.wallpaper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a wallpaper opens its scene again because a pack of a city has come. */
class OutdoneTest {
    @Test
    fun aNewerPackOfTheSameCityIsTaken() {
        assertTrue("or it would never wear what is cut for the new one", isOutdone("city", "a1", "west" to "a2"))
        assertFalse("another city has come, which is not shown here", isOutdone("city", "a1", "west" to "a1"))
        assertFalse("there is nothing better", isOutdone("city", "a1", null))
        for (less in listOf("sky", "sheet", null)) assertTrue("$less", isOutdone(less, null, "west" to "a1"))
    }
}
