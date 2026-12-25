package zone.disinfo.wx.city.press

import kotlin.math.floor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chance of the press, reckoned as [PressPrograms.CHANCE] says it: with the numbers that stand in that text, on 32 bits and on floats of 32 bits.
 * What must come out is what the web press says. That a chip reckons the same is for CityPressDeviceTest.
 */
class ChanceTest {
    private val numbers = Regex("0x([0-9A-F]{8})u").findAll(PressPrograms.CHANCE).map { it.groupValues[1].toLong(16).toInt() }.toList()

    private fun mz(v: Int): Int {
        var x = v
        x = x xor (x ushr 15)
        x *= numbers[0]
        x = x xor (x ushr 12)
        x *= numbers[1]
        return x xor (x ushr 15)
    }

    private fun bits(x: Int, y: Int, own: Int) = mz(x * numbers[4] + y * numbers[5] + own * numbers[6]) ushr 8

    private fun hc(x: Int, y: Int, own: Int) = bits(x, y, own).toFloat() * 5.9604644775390625e-8f

    private fun mix(a: Float, b: Float, t: Float) = a * (1 - t) + b * t

    private fun soft(f: Float) = f * f * (3 - 2 * f)

    private fun n2(x: Float, y: Float): Float {
        val i = floor(x)
        val j = floor(y)
        val q = i.toInt() * numbers[7] + j.toInt() * numbers[8]
        val h = numbers.subList(9, 12).let { listOf(0) + it }.map { (mz(q + it) ushr 8).toFloat() * 5.9604644775390625e-8f }
        val u = soft(x - i)
        return mix(mix(h[0], h[1], u), mix(h[2], h[3], u), soft(y - j))
    }

    private fun vn(x: Float): Float {
        val i = floor(x)
        return mix(hc(i.toInt(), 0, 91), hc(i.toInt() + 1, 0, 91), soft(x - i))
    }

    @Test
    fun `chance is that of the web press to the last bit`() {
        assertEquals("both forms of mz have the same numbers", numbers.subList(0, 2), numbers.subList(2, 4))
        val told = listOf(
            intArrayOf(0, 0, 0, 0), intArrayOf(1, 0, 0, 2121476), intArrayOf(0, 1, 0, 4608125), intArrayOf(-1, -1, 1, 8053950), intArrayOf(17, -43, 4, 6180258),
            intArrayOf(1000, 2000, 32, 16083257), intArrayOf(-70000, 3, 91, 8373569),
        )
        for ((x, y, own, value) in told) {
            assertEquals("$x $y $own", value, bits(x, y, own))
            // Nothing is lost on the way to a number below 1 and back.
            assertEquals("$x $y $own", value, (hc(x, y, own) * 16777216f).toInt())
        }
    }

    @Test
    fun `what is soft between the places is that of the web press`() {
        assertEquals(0f, n2(0f, 0f), 0f)
        assertEquals(.30957884f, n2(.5f, .5f), 1e-6f)
        assertEquals(.55050157f, n2(3.25f, -7.75f), 1e-6f)
        assertEquals(.74151463f, n2(-12.3f, 40.9f), 1e-6f)
        assertEquals(.69724667f, vn(0f), 1e-6f)
        assertEquals(.48018977f, vn(.5f), 1e-6f)
        assertEquals(.66119165f, vn(-3.3f), 1e-6f)
        assertEquals(.52003893f, vn(145.2f), 1e-6f)
    }

    @Test
    fun `the four corners of n2 are places of hc`() {
        // Three of them are found by adding to the first.
        assertEquals(listOf(numbers[4], numbers[5], numbers[4], numbers[5], numbers[4] + numbers[5]), numbers.subList(7, 12))
        for ((x, y) in listOf(0 to 0, 5 to -9, -300 to 41)) assertEquals(hc(x, y, 0), n2(x.toFloat(), y.toFloat()), 0f)
    }

    @Test
    fun `no program of the press asks a sine for chance`() {
        for ((name, text) in listOf("GRAIN" to PressPrograms.GRAIN, "PAPER" to PressPrograms.PAPER, "FRAME" to PressPrograms.FRAME)) {
            assertTrue(name, PressPrograms.CHANCE in text)
            assertTrue(name, "precision highp int;" in text)
            assertFalse(name, Regex("""fract\(\s*sin""").containsMatchIn(text))
            assertFalse(name, "43758" in text)
        }
    }
}
