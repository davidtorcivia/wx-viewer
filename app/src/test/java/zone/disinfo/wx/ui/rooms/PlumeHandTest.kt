package zone.disinfo.wx.ui.rooms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlumeHandTest {
    @Test
    fun aQuickStrokeTurnsThePageAndASlowerOneTakesTheLine() {
        // As it sets off, after the first 8 to 12 dp: a thumb that swipes, and one that looks for an hour.
        assertTrue(PlumeHand.turns(-12f, 16))
        assertTrue(PlumeHand.turns(9f, 8))
        assertFalse(PlumeHand.turns(9f, 40))
        assertFalse(PlumeHand.turns(-9f, 90))
        assertTrue(PlumeHand.turns(9f, 0))
    }

    @Test
    fun aStrokeThatSetsOffSlowlyIsKnownByItsEnd() {
        assertEquals(1, PlumeHand.flung(-90f, 180))
        assertEquals(-1, PlumeHand.flung(90f, 180))
        assertEquals("a long slide, however fast it ends", 0, PlumeHand.flung(250f, 700))
        assertEquals("a small step to the next hour", 0, PlumeHand.flung(20f, 200))
    }

    @Test
    fun theLineAndTheHoursAreAlwaysTheLines() {
        assertTrue(PlumeHand.holds(200f, 100f, 210f, 400f))
        assertFalse(PlumeHand.holds(200f, 100f, 260f, 400f))
        assertFalse(PlumeHand.holds(200f, 100f, null, 400f))
        assertTrue(PlumeHand.holds(200f, 420f, null, 400f))
    }
}
