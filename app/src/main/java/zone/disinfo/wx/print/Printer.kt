package zone.disinfo.wx.print

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService

/** The graphics chip cannot print; [message] says why. */
internal class ChipRefused(message: String) : RuntimeException(message)

/** What [Printer] needs of the graphics chip. Every call may throw [ChipRefused]; after that, only [close] it. */
internal interface Chip : AutoCloseable {
    val renderer: String
    /** Milliseconds by stage of the last print. Only true to life when [measure] made the chip finish each stage. */
    val times: Map<String, Double>
    var measure: Boolean

    fun load(t: Tiles)

    /** Blocking. Red, green, blue, opaque bytes, from the top row down. */
    fun print(plates: Plates, scale: Float, left: Int, top: Int, width: Int, height: Int, area: Int = 700_000): ByteBuffer
}

/**
 * Prints on the graphics chip, and on the processor from the first time the chip refuses. The look is the same.
 * One object belongs to one thread, because the chip does: print and close it there.
 */
internal class Printer(
    private val tiles: Tiles,
    private val cutters: () -> Cutter = { CanvasCutter() },
    private val pool: ExecutorService? = null,
    private val open: () -> Chip = { PressGl.open(cutters, pool) },
) : AutoCloseable {
    /** Why the processor prints; null while the chip does. */
    var refusal: String? = null
        private set
    private var chip: Chip? = null

    /** Blocking. Red, green, blue, opaque bytes of the part of the page that begins at pixel ([left], [top]). */
    fun print(plates: Plates, scale: Float, left: Int, top: Int, width: Int, height: Int): ByteBuffer {
        if (refusal == null) try {
            val c = chip ?: open().also { chip = it }
            c.load(tiles)
            return c.print(plates, scale, left, top, width, height)
        } catch (e: ChipRefused) {
            refusal = e.message
            close()
        }
        return bytes(PressCpu(tiles, cutters, pool).print(plates, scale, left, top, width, height))
    }

    override fun close() {
        chip?.close()
        chip = null
    }

    companion object {
        /** Opaque ARGB numbers as the bytes a bitmap keeps. */
        fun bytes(argb: IntArray): ByteBuffer {
            val out = ByteBuffer.allocateDirect(argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            val ints = out.asIntBuffer()
            for (p in argb) ints.put((p and 0xff00ff00.toInt()) or (p shr 16 and 255) or (p and 255 shl 16))
            return out
        }
    }
}
