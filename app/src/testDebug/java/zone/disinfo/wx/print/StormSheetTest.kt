package zone.disinfo.wx.print

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The recorded storm that the benchmark prints. */
class StormSheetTest {
    private val file = File("src/debug/assets/press/storm.press")
    private val sheet = SheetFile.read(file.inputStream())

    @Test
    fun itIsAFairLoadThatTheChipCanTake() {
        assertEquals(412 to 892, sheet.width to sheet.height)
        val plates = Plates(sheet)
        assertTrue("${plates.colours.size} colour blocks", plates.colours.size in 20..PressGl.MAX_GROUPS * 4)
        assertTrue("${plates.keys.size} key blocks", plates.keys.size in 1..PressGl.MAX_KEYS)
        assertTrue("some are wiped", plates.washes.size >= 8)
        assertTrue("some are cut back", sheet.steps.any { it is Step.Reserve })
    }

    @Test
    fun everyStepBelongsToABlockAndPrintsOnThePage() {
        for (step in sheet.steps) {
            if (step !is Step.Print) continue
            assertTrue(step.block in sheet.blocks.indices)
            assertTrue(step.load in 0f..2f && step.rough in 0f..3f)
            assertTrue(sheet.blocks[step.block].name, boxOf(step.cuts, 3f, 0, 0, 1236, 2676) != null)
        }
        assertEquals("every block prints", sheet.blocks.indices.toSet(), sheet.steps.filterIsInstance<Step.Print>().map { it.block }.toSet())
    }

    @Test
    fun aFullPageOnAWeakPhoneNeedsLittleMemory() {
        val pool = Executors.newFixedThreadPool(8)
        val made = AtomicInteger()
        try {
            // Nothing is cut: only the number of bands at once matters here.
            val cutters = { made.incrementAndGet(); Cutter { _, _, _, _, _, _, _ -> } }
            PressCpu(Tiles.make(BoxCutter()), cutters, pool) { 60L shl 20 }.print(Plates(sheet), 3f, 0, 0, 1236, 2676)
        } finally {
            pool.shutdown()
        }
        assertTrue("60 MB hold ${made.get()} bands, so each takes ${60 / made.get()} MB", made.get() >= 3)
    }

    @Test
    fun aDamagedFileIsRefused() {
        val raw = GZIPInputStream(file.inputStream()).readBytes()
        fun read(bytes: ByteArray) = SheetFile.read(ByteArrayInputStream(ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(bytes) } }.toByteArray()))
        assertThrows(Exception::class.java) { read(raw.copyOf(raw.size - 100)) }
        assertThrows(Exception::class.java) { read(raw + 0) }
        assertThrows(Exception::class.java) { read(raw.copyOf().also { it[0] = 0 }) }
    }
}
