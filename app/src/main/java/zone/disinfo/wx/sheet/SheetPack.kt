package zone.disinfo.wx.sheet

import java.util.concurrent.Executor
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.print.ScenePress

/** The lights of a land, `id` in lands/gallery/sheet/FORMAT.md. The names in packs are the same in small letters. */
internal enum class SheetName { Storm, Snow, Fog, Clear, Low, Night, Grey, Bare }

/** [z] page units (412 to a glass) for one unit of the sheet, [x] of the sheet at the left edge, and its height [foot] that touches the strip of hours. */
internal class SheetFraming(val z: Float, val x: Float, val foot: Float)

/** Inks for the words, ARGB: small lines, number, foot. */
internal class SheetInks(val small: Int, val number: Int, val foot: Int)

/** Colours for the strip of hours, ARGB: near ground, far ground, and the sky from its top down. */
internal class SheetStrip(val ground: Int, val far: Int, val sky: IntArray)

/** What a light is true for: names of weathers, hours of the clock (may run over midnight), months 1 to 12, degrees Fahrenheit, height of the sun in degrees. Null: all. */
internal class SheetFacts(val weather: List<String>, val hours: ClosedFloatingPointRange<Float>, val months: Set<Int>, val degrees: ClosedFloatingPointRange<Float>?, val sun: ClosedFloatingPointRange<Float>?)

/**
 * One light, as far as the page's side must know it: the land, [width] x [height] units, in the inks of an hour or a weather. [wide]: another drawing that takes its place on low glasses;
 * hardly any land has one. [slant]: units aside for each unit down that its rain or snow falls, below 0 to the left.
 */
internal class Sheet(
    val name: SheetName, val width: Float, val height: Float, val tall: SheetFraming, val short: SheetFraming, val inks: SheetInks, val strip: SheetStrip?, val facts: SheetFacts, val slant: Float,
    val wide: Sheet? = null,
)

/**
 * A setting, `<land>.sheets`, opened: one place through the whole day. All it says has been checked. What it holds in bytes, only its own press knows; so there is no way to ask for a part.
 * It may be asked from several threads; whatever cannot be read is a [zone.disinfo.wx.city.PackRefused], also after [close].
 */
internal interface SheetPack : AutoCloseable {
    val land: String
    val sha256: String

    /** Never empty; a light that is missing is not in it. */
    val lights: Map<SheetName, Sheet>

    /**
     * One finished picture without the chip, [width] x [height] dots, by the same reckoning as the press: the lights of [look] mixed, and its night. Without words, and nothing falls in it.
     * For a worker; it may read.
     */
    fun still(look: SheetLook, place: SheetPlace, width: Int, height: Int): Pixels

    /** The living press, for the thread of the glass, with its context current. Slow reading goes to [worker]; [wake] says from any thread that something is ready. */
    fun press(mind: SheetMind, worker: Executor, wake: () -> Unit): ScenePress
}
