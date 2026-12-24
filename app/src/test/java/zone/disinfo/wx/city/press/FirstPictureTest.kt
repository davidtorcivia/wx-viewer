package zone.disinfo.wx.city.press

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstPictureTest {
    /** Red grows to the right, green downwards. */
    private val picture = Pixels(200, 400, IntArray(80_000) { 255 shl 24 or (it % 200 shl 16) or (it / 200 / 2 shl 8) })

    private fun Pixels.red(x: Int, y: Int) = dots[y * width + x] shr 16 and 255
    private fun Pixels.green(x: Int, y: Int) = dots[y * width + x] shr 8 and 255

    @Test
    fun whatFitsIsNotTouched() = assertArrayEquals(picture.dots, FirstPicture.fill(picture, 400.0, 800.0, floatArrayOf(0f, 0f, 400f, 800f)).dots)

    @Test
    fun aWideWindowShowsItWhereItLiesAndSoftColourBeside() {
        val p = FirstPicture.fill(picture, 1000.0, 700.0, floatArrayOf(300f, -50f, 700f, 750f))
        assertEquals(500 to 350, p.width to p.height)
        assertEquals("its middle", 100.0, p.red(250, 100).toDouble(), 1.0)
        assertEquals((100 + 25) / 2.0, p.green(250, 100).toDouble(), 1.0)
        assertTrue("left of it the colour of its left edge, ${p.red(10, 100)}", p.red(10, 100) in 5..12)
        assertTrue("no hard edge", (1 until 500).all { kotlin.math.abs(p.red(it, 100) - p.red(it - 1, 100)) <= 3 })
        assertTrue(p.dots.all { it ushr 24 == 255 })
    }

    @Test
    fun aGiantWindowMakesNoGiantPicture() = FirstPicture.fill(picture, 4000.0, 3000.0, floatArrayOf(0f, 0f, 400f, 800f)).let { assertEquals(1600 to 1200, it.width to it.height) }

    @Test
    fun theChipBeginsAtTheBottom() {
        val bytes = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 0, 4, 5, 6, 0, -1, 8, 9, 0, 10, 11, 12, 0))
        assertArrayEquals(intArrayOf(0xffff0809.toInt(), 0xff0a0b0c.toInt(), 0xff010203.toInt(), 0xff040506.toInt()), FirstPicture.upright(bytes, 2, 2).dots)
    }
}
