package zone.disinfo.wx.print

import java.nio.ByteBuffer
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PressBenchTest {
    @Test
    fun withoutAChipItSaysSoAndStillTimesTheProcessor() {
        val pool = Executors.newFixedThreadPool(2)
        val lines = ArrayList<String>()
        try {
            val p = PressBench({ smallSheet() }, 1f, 3, pool, { BoxCutter() }, { throw ChipRefused("No half-float targets") }) { lines += it }.run()
            assertNull(p.chip)
            assertEquals(60 * 70 * 4, p.processor.capacity())
        } finally {
            pool.shutdown()
        }
        assertTrue("$lines", "CHIP REFUSED: No half-float targets" in lines)
        assertTrue("$lines", lines.any { Regex("""PROCESSOR, all threads: middle \d+ ms of \[\d+, \d+, \d+]""").matches(it) })
        assertTrue("$lines", lines.none { it.startsWith("difference") })
    }

    @Test
    fun aDifferenceCountsColoursAndNotOpacity() {
        fun bytes(vararg v: Int) = ByteBuffer.wrap(ByteArray(v.size) { v[it].toByte() })
        val d = Difference.of(bytes(10, 200, 30, 255, 0, 0, 0, 255), bytes(13, 180, 30, 0, 0, 0, 1, 255))
        assertEquals(24 / 6.0, d.mean, 1e-9)
        assertEquals(20, d.largest)
        assertEquals(1 / 6.0, d.far, 1e-9)
        assertThrows(IllegalArgumentException::class.java) { Difference.of(bytes(0, 0, 0, 0), bytes()) }
    }
}
