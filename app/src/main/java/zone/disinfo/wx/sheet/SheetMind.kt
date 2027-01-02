package zone.disinfo.wx.sheet

/**
 * What the press must know and cannot find in a pack: what an hour is like, and where the land lies on the glass. The side of the page answers, the press asks, on the thread of the
 * glass and with every picture; so both answers are quick and read nothing.
 */
internal interface SheetMind {
    /**
     * Of any hour, not only a whole one: all in it goes evenly from one whole hour to the next, so the finger moves light, sky and weather without a step, and what stands still under the
     * finger stands still in the picture. The press may ask for hours near by, to have their lights ready.
     */
    fun state(hour: Float): SheetState

    /** Where the land lies in a window of so many dots; null as long as the page has no size. It is the same at every hour. */
    fun place(width: Int, height: Int): SheetPlace?
}

/**
 * The hour as the press is told it, "The hour" in FORMAT.md; all that has no other measure goes from 0 to 1. Two that say the same are one.
 *
 * [sun]: its height in degrees; [isMorning]: it rises. [day]: how far it is on its way from rise to set, null by night. [cloud]: how closed the sky is; [storm]: thunder or heavy rain, 0 with light
 * rain; [rain], [snow], [hail]: how much falls; [white]: snow that lies; [wind]: how strong the gusts are. [month] 1 to 12, [clock] 0 to 24, [degrees] Fahrenheit.
 * [wet]: how wet the ground still is; [since]: hours since a storm has turned the page, null without one; [tide]: 0 to 100, null where nobody knows of one.
 * [noon]: hours from the middle between sunrise and sunset, -12 to 12; null: morning turns to evening at once. [dust]: a wall of it. [after]: hours since a storm has left the page, [NEVER] if there was
 * none in the last twelve, null while it stands.
 * [dress]: a day is kept in this hour, so the dress of the land is worn, if it has one.
 * [stormGoes], [whiteGoes], [dustGoes]: it is less in the next whole hour than in the last, so a front moves out and not in.
 */
internal data class SheetState(
    val sun: Float, val isMorning: Boolean, val day: Float?, val moon: MoonAt?, val cloud: Float, val storm: Float, val rain: Float, val snow: Float, val hail: Float, val white: Float, val fog: Float,
    val wind: Float, val month: Int, val clock: Float, val degrees: Float, val stormGoes: Boolean, val whiteGoes: Boolean, val wet: Float, val since: Float?, val tide: Float? = null,
    val noon: Float? = null, val dust: Float = 0f, val dustGoes: Boolean = false, val after: Float? = null, val smoke: Float = 0f, val dress: Boolean = false,
) {
    companion object {
        const val NEVER = 999f
    }
}

/** The moon while it is up: how far on its [way] from rise to set, how much of it is [lit], and its synodic [age] (0 = new, 0.5 = full, 0.5..1 = waning). */
internal data class MoonAt(val way: Float, val lit: Float, val age: Float = 0.5f)

/** A box in units of the land. */
internal class SheetBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * The window shows of the land what begins at [left], [top] and is [width] x [height] units. It may reach over the upper edge; there the land goes on, turned over.
 * [words]: three boxes, words, number and small lines, round which what falls grows thin; an empty one lies outside. [foot]: the height of the land that touches the strip of hours.
 */
internal class SheetPlace(val left: Float, val top: Float, val width: Float, val height: Float, val words: List<SheetBox>, val foot: Float)
