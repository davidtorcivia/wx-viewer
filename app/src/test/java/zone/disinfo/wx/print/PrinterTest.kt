package zone.disinfo.wx.print

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PrinterTest {
    private val plates = Plates(smallSheet())
    private val tiles = Tiles.make(BoxCutter())
    private val processor = Printer.bytes(PressCpu(tiles, { BoxCutter() }).print(plates, 1f, 0, 0, 60, 70))
    private var opened = 0

    private inner class FakeChip(val prints: Int) : Chip {
        val picture: ByteBuffer = ByteBuffer.allocate(60 * 70 * 4)
        var printed = 0
        var closed = 0
        override val renderer = "fake"
        override val times = emptyMap<String, Double>()
        override var measure = false
        override fun load(t: Tiles) = assertSame(tiles, t)
        override fun print(plates: Plates, scale: Float, left: Int, top: Int, width: Int, height: Int, area: Int): ByteBuffer {
            if (printed++ == prints) throw ChipRefused("lost")
            return picture
        }

        override fun close() {
            closed++
        }
    }

    private fun printer(open: () -> Chip) = Printer(tiles, { BoxCutter() }) { opened++; open() }
    private fun Printer.page() = print(plates, 1f, 0, 0, 60, 70)

    @Test
    fun theChipPrintsAndIsOpenedOnce() {
        val chip = FakeChip(9)
        val printer = printer { chip }
        repeat(3) { assertSame(chip.picture, printer.page()) }
        assertNull(printer.refusal)
        printer.close()
        assertEquals(1 to 1, opened to chip.closed)
    }

    @Test
    fun withoutAChipTheProcessorPrintsAndSaysWhy() {
        val printer = printer { throw ChipRefused("No OpenGL ES 3") }
        repeat(2) { assertEquals(processor, printer.page()) }
        assertEquals("No OpenGL ES 3", printer.refusal)
        assertEquals("a refusal is final", 1, opened)
    }

    @Test
    fun aChipThatFailsLaterIsClosedAndReplaced() {
        val chip = FakeChip(1)
        val printer = printer { chip }
        assertSame(chip.picture, printer.page())
        repeat(2) { assertEquals(processor, printer.page()) }
        assertEquals("lost", printer.refusal)
        printer.close()
        assertEquals(1 to 1, opened to chip.closed)
    }

    @Test
    fun bytesAreRedGreenBlueOpaque() {
        val b = Printer.bytes(intArrayOf(0xff102030.toInt(), 0xfff0e0d0.toInt()))
        assertEquals(listOf(0x10, 0x20, 0x30, 0xff, 0xf0, 0xe0, 0xd0, 0xff), List(8) { b.get(it).toInt() and 255 })
    }
}
