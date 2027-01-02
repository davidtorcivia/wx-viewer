package zone.disinfo.wx.sheet

import java.util.concurrent.Executor
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.print.ScenePress

/** [z] page units (412 to a glass) for one unit of the land, [x] of the land at the left edge of the glass, and its height [foot] that touches the strip of hours. */
internal class SheetFraming(val z: Float, val x: Float, val foot: Float)

/** Inks for the words, ARGB: small lines, number, foot. */
internal data class SheetInks(val small: Int, val number: Int, val foot: Int)

/** The edge of a storm in units of the land: behind it, to its left if [isLeft], letters have the inks [behind]. [edge] gives its x for a y. */
internal class SheetFront(val behind: SheetInks, val isLeft: Boolean, val edge: (Float) -> Float)

/** Colours for the strip of hours, ARGB: near ground, far ground, and the sky from its top down. */
internal class SheetStrip(val ground: Int, val far: Int, val sky: IntArray)

/** What a day lays over a land, `<land>-<day>.dress`. [read] gives its bytes: asked once, by a worker, when an hour that is kept stands on the page and a picture of it is there already. */
internal class SheetDress(
    val sha256: String,
    /** Hears that it was no good, and why: then the land goes on without it. */
    val refused: (PackRefused) -> Unit = {},
    val read: () -> ByteArray,
)

/**
 * A setting, `<land>.sheets`, opened: one place through the whole day, lands/gallery/sheet/FORMAT.md. All it says has been checked. What lies in it, lights, company, shadows, cuts, and how they are
 * mixed for an hour, only its own press knows; so there is no way to ask for a part or for a light.
 *
 * It may be asked from several threads; whatever cannot be read is a [zone.disinfo.wx.city.PackRefused], also after [close]. But [inks], [front] and [strip] are asked while the page is drawn: they read nothing and always answer.
 */
internal interface SheetPack : AutoCloseable {
    val land: String
    val sha256: String

    /** The one size of the land in its own units, and its two framings: a glass with 752 page units over the strip has the [tall] one, one with 585 the [short] one. */
    val width: Float
    val height: Float
    val tall: SheetFraming
    val short: SheetFraming

    /** Units that rain falls to the left for each unit down in a whole wind, as in [zone.disinfo.wx.print.Strokes]; below 0 to the right. */
    val slant: Float

    /**
     * Gives the land the dress of a day, once, before anything is printed. Nothing is read yet. It is worn in the hours whose state says [SheetState.dress], and in no other; one that was made for another file, or is broken, is not worn
     * at all. Another day's dress waits for the next opening.
     */
    fun wear(dress: SheetDress) {}

    /** Reads the dress, if there is one, so that [still] wears it too; the press does it by itself. True if it can be worn. For a worker, and only when a picture stands already. A [zone.disinfo.wx.city.PackRefused] comes once. */
    fun dressed(): Boolean = false

    /** Takes the dress off for good, for a picture that could not be made with it can be made without. [why] goes to whoever gave it. */
    fun undress(why: zone.disinfo.wx.city.PackRefused) {}

    /** Reads what [inks] and [front] ask for at this hour, a few hundredths of a second for each light. For a worker. */
    fun ready(state: SheetState, place: SheetPlace)

    /** Reads it for every hour, and says [each] time that there is more. For a worker. */
    fun warm(each: () -> Unit = {})

    /**
     * The inks of the letters, before the edge if there is a [front]. Quick, for the main thread, and never mixed. What is neither [ready] nor [warm] is guessed from the colours of the strip. [before]: those that stand there now; they stay until others are clearly better, so
     * nothing flickers.
     */
    fun inks(state: SheetState, place: SheetPlace, before: SheetInks? = null): SheetInks

    /** The edge of the storm as the press prints it at this moment; null if none is on the way. Quick, for the main thread. */
    fun front(state: SheetState, place: SheetPlace, before: SheetInks? = null): SheetFront?

    /** For the strip of hours, mixed as the lights are; null where the land has none. Quick. */
    fun strip(state: SheetState): SheetStrip?

    /**
     * One finished picture without the chip, [width] x [height] dots, by the same reckoning as the press: lights, night, shadows, company, heaven. Without words, and nothing falls in it.
     * For a worker; it may read.
     */
    fun still(state: SheetState, place: SheetPlace, width: Int, height: Int): Pixels

    /** The living press, for the thread of the glass, with its context current. Slow reading goes to [worker]; [wake] says from any thread that something is ready. */
    fun press(mind: SheetMind, worker: Executor, wake: () -> Unit): ScenePress

    fun press(mind: SheetMind, worker: Executor, programs: ProgramShelf?, wake: () -> Unit): ScenePress = press(mind, worker, wake)
}
