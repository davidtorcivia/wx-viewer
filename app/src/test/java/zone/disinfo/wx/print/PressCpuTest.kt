package zone.disinfo.wx.print

import java.util.concurrent.Executors
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PressCpuTest {
    private val plates = Plates(smallSheet())
    private val press = PressCpu(tiles, { BoxCutter() })
    private val w = 180
    private val h = 210
    private val page by lazy { press.print(plates, 3f, 0, 0, w, h) }

    @Test
    fun threadsDoNotChangeThePicture() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            assertArrayEquals(page, PressCpu(tiles, { BoxCutter() }, pool).print(plates, 3f, 0, 0, w, h))
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun littleMemoryMeansFewerBandsAtOnceAndTheSamePicture() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            for ((memory, hands) in listOf(0L to 1, Long.MAX_VALUE to BANDS)) {
                val cutters = CountedCutters()
                assertArrayEquals(tall, PressCpu(tiles, cutters, pool) { memory }.print(plates, 9f, 0, 0, 540, 630))
                assertEquals("bands at once with $memory bytes", hands, cutters.made.get())
                assertEquals("every one is closed", hands, cutters.closed.get())
            }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun noMaskIsAsLargeAsThePage() {
        val cutters = CountedCutters()
        PressCpu(tiles, cutters).print(plates, 9f, 0, 0, 540, 630)
        assertTrue("${cutters.rows.get()} of 630 rows were cut at once", cutters.rows.get() in 1..320)
    }

    @Test
    fun aFailureOnAThreadIsThrownAsItWasAndLeavesNothingOpen() {
        val pool = Executors.newFixedThreadPool(2)
        val cutters = CountedCutters { throw OutOfMemoryError("cutter") }
        try {
            val e = assertThrows(OutOfMemoryError::class.java) { PressCpu(tiles, cutters, pool).print(plates, 9f, 0, 0, 540, 630) }
            assertEquals("cutter", e.message)
            assertEquals(cutters.made.get(), cutters.closed.get())
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun aWindowIsExactlyThatPartOfThePage() {
        val part = press.print(plates, 3f, 50, 90, 70, 61)
        for (y in 0 until 61) for (x in 0 until 70) {
            assertTrue("pixel $x, $y", part[y * 70 + x] == page[(y + 90) * w + x + 50])
        }
    }

    @Test
    fun aKnifeThatShakesFarLeavesNoSeams() {
        val small = smallSheet()
        val rough = Plates(Sheet(60, 70, 7, .5f, small.blocks, listOf(Step.Print(0, listOf(box(5f, 10f, 55f, 60f), box(20f, 25f, 40f, 45f).let { Cut(it.shape, erase = true) }), 7f, 1f))))
        val whole = press.print(rough, 3f, 0, 0, w, h)
        for (top in 20 until 190 step 10) {
            assertArrayEquals("from row $top", whole.copyOfRange(top * w, (top + 10) * w), press.print(rough, 3f, 0, top, w, 10))
        }
    }

    @Test
    fun overlappingInksMultiplyAndAReserveIsPaperAgain() {
        val bare = smallSheet().let { Sheet(it.width, it.height, it.seed, it.thirst, it.blocks, emptyList()) }
        val sheet = press.print(Plates(bare), 3f, 0, 0, w, h)
        val paper = sheet.mean(w, 90..102, 132..144)
        val one = page.mean(w, 24..66, 114..170)
        val other = page.mean(w, 126..156, 114..170)
        val both = page.mean(w, 84..112, 156..172)
        val hole = page.mean(w, 90..102, 132..144)
        assertTrue("$one and $other are printed on $paper", one < paper - 30 && other < paper - 30)
        assertTrue("$both is darker than $one and $other", both < minOf(one, other) - 15)
        assertTrue("$hole is as bare as $paper", abs(hole - paper) < 1)
    }

    @Test
    fun aWashFadesDownThePageAndALineIsDark() {
        val top = page.mean(w, 20..160, 4..14)
        val low = page.mean(w, 20..160, 74..84)
        assertTrue("$top is darker than $low", top < low - 20)
        val line = page.mean(w, 30..150, 194..195)
        assertTrue("$line", line < 110)
    }

    private val tall by lazy { press.print(plates, 9f, 0, 0, 540, 630) }

    private companion object {
        /** 630 rows in bands of 128. */
        const val BANDS = 5
        val tiles = Tiles.make(BoxCutter())
    }
}
