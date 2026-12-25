package zone.disinfo.wx.sheet

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.sheet.press.SheetKit

/** How a land of 420 x 756, framed at 1, 0, 752 on a tall glass and at .8, -20, 740 on a short one, lies in every window the page has. */
class SheetCameraTest {
    private val pack = SheetKit.open(SheetKit.sample())
    private fun window(width: Double, height: Double, foot: Double = height - 140, words: Double = 172.0, names: Double = 46.0, high: Double = 85.9) = PressWindow(width, height, 2.0, words, names, foot, 1.612, high)

    @Test
    fun aTallGlassHasTheTallFramingAndAShortOneTheShort() {
        val tall = SheetCamera.place(window(412.0, 892.0), pack)
        assertEquals(listOf(0f, 0f, 412f, 892f, 752f), tall.place.run { listOf(left, top, width, height, foot) })
        val short = SheetCamera.place(window(412.0, 725.0), pack)
        assertEquals(.8, short.scale, 1e-6)
        assertEquals(-20f, short.place.left, 1e-4f)
        assertEquals(740f, short.place.foot, 1e-4f)
        assertEquals(740 - 585 / .8, short.place.top.toDouble(), 1e-3)
        val between = SheetCamera.place(window(412.0, 725 + 167 / 2.0), pack)
        assertEquals(.9, between.scale, 1e-6)
        assertEquals(746f, between.place.foot, 1e-3f)
    }

    /** Whatever the glass, the drawing stands on the strip, goes on under it, and what is said in dp comes back. */
    @Test
    fun everyGlassStandsOnTheStrip() {
        for ((w, h) in listOf(320.0 to 568.0, 360.0 to 640.0, 360.0 to 800.0, 393.0 to 851.0, 411.0 to 731.0, 412.0 to 915.0, 600.0 to 960.0, 673.0 to 841.0)) {
            val glass = window(w, h)
            val s = SheetCamera.place(glass, pack)
            assertEquals("foot on $w x $h", glass.foot, s.y(s.place.foot.toDouble()), .01)
            assertEquals(0.0, s.x(s.place.left.toDouble()), .01)
            assertEquals(w, s.x((s.place.left + s.place.width).toDouble()), .01)
            assertEquals(h, s.y((s.place.top + s.place.height).toDouble()), .01)
            val number = checkNotNull(s.number)
            assertEquals(w - 26, checkNotNull(number.right), 0.0)
            assertTrue("the number stands under the words on $w x $h", number.top >= glass.words)
            assertTrue("and over the strip", number.top + number.height < glass.foot)
            assertEquals(4, s.place.words.size)
            for (b in s.place.words.take(2)) assertTrue("words on the glass", s.x(b.left.toDouble()) >= -.01 && s.x(b.right.toDouble()) <= w + .01 && b.top < b.bottom)
            assertTrue("names over words", s.place.words[3].bottom < s.place.words[0].top)
            // The edge of a storm is asked for the whole width.
            assertEquals(w, s.x(s.wide.words[1].right.toDouble()), .01)
        }
    }

    @Test
    fun besideThePageThereIsTheLandAlone() {
        val s = SheetCamera.place(PressWindow(503.0, 412.0, 2.0, 0.0, 0.0, 412.0, 1.612, 0.0), pack)
        assertNull(s.number)
        assertTrue(s.place.words.all { it.right < s.place.left })
        assertEquals(412.0, s.y(s.place.foot.toDouble()), .01)
        assertTrue(abs(s.top.words[0].top - s.place.top) < .01)
    }

    @Test
    fun aLittleRoomHasASmallNumber() {
        val s = SheetCamera.place(window(360.0, 480.0, foot = 330.0, words = 200.0), pack)
        assertEquals(130 * .42, checkNotNull(s.number).height, .01)
    }
}
