package zone.disinfo.wx.sheet

import zone.disinfo.wx.city.press.Cut
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.print.LiveMeter
import zone.disinfo.wx.print.Strokes

/** What the words on a picture must know of it. */
internal interface PageLook {
    /** The names of the places stand on a beam of the picture, so the words begin a little lower. */
    val beam: Boolean

    /** Where the number hangs over the picture; null: this picture has no place for one. It stands still while the hours turn. */
    val seat: NumberSeat?

    /** In which inks the letters stand at this moment. Quick: it is asked with every picture while the hours turn. */
    fun inks(hour: Float, wish: Wish?): SceneInks

    /**
     * The edge of a storm that stands over the page at this moment, null if none does. Then every line has the inks of the side on which its middle lies, and the number is printed twice, parted by
     * the edge; [inks] are those before the edge. As quick as [inks].
     */
    fun front(hour: Float, wish: Wish?): SceneFront? = null

    /** Whether the names at the top, and the signs of the system over them, are pale. */
    fun isTopPale(hour: Float, wish: Wish?): Boolean
}

/**
 * What the page asks of whatever is printed under its words: a city of the kit, or a sheet of a land. The picture itself comes through [zone.disinfo.wx.print.SceneSource], for both
 * alike; this is only what the words, the strip of hours and the wall of days must know of it. For the main thread, but for [strip]. It is made anew when the page
 * or the forecast is another one, and never changes.
 */
internal interface PageScene : PageLook {
    /** The strip of hours, for this forecast. For a worker. */
    val strip: StripPrint

    /** The hour of the axis at which the [day] (of the epoch) is printed on the wall of days; null if it has none. */
    fun hour(day: Long): Int?

    /** What falls at this hour, over a finished picture in which it does not. */
    fun strokes(hour: Float, wish: Wish? = null): Strokes?

    /** The piece of a page of [width] x [height] dp that the print [i] of the wall of ten shows of [day]. It is looked for once. */
    fun cut(i: Int, day: Long, aspect: Float, width: Float, height: Float): Cut?

    /** Counts the living pictures; null where nobody counts them. */
    val meter: LiveMeter? get() = null
}

/** In dp of the picture's window. The number ends at [right], or begins at [left] if that is null. */
internal class NumberSeat(val left: Double?, val right: Double?, val top: Double, val height: Double)

/** Inks as whole numbers, ARGB: of headline and date, of the large number, of the names at the top, and the colour of the highest sky. */
internal data class SceneInks(val words: Int, val number: Int, val top: Int, val sky: Int)

/** The edge of a storm: what lies behind it, to its left if [isLeft], has the inks [behind]. */
internal class SceneFront(val behind: SceneInks, val isLeft: Boolean, /** Where the edge crosses the height y; both in dp of the picture's window. It is torn, so each row has its own. */ val edge: (Float) -> Float)

/** Prints the strip of hours piece by piece; several workers may ask at once, and the pieces fit. */
internal interface StripPrint {
    /** All of it, in dp. */
    val wide: Int

    /** [width] dp of it from [left] dp on, with [dots] to a dp. */
    fun paint(left: Int, width: Int, dots: Float): Pixels

    /** The same land under other [hours], which begin [from] hours after those of this strip: one day by itself. */
    fun of(hours: Hours, from: Int): StripPrint
}
