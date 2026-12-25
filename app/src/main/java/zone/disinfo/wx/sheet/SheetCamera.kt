package zone.disinfo.wx.sheet

import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.clamp
import zone.disinfo.wx.city.press.mix

/** How a land lies in one window, at every hour the same. */
internal class SheetSeat(
    val place: SheetPlace,
    /** The same, but its first box is the row of names at the top, for their ink; and one whose number is as wide as the glass, for the edge of a storm wherever a line stands. */
    val top: SheetPlace, val wide: SheetPlace,
    val number: NumberSeat?,
    /** Dp of the window for one unit of the land. */
    val scale: Double,
    /** Of the window, in dp; [foot] is the upper edge of the strip of hours. */
    val width: Double, val height: Double, val foot: Double,
) {
    fun x(units: Double) = (units - place.left) * scale
    fun y(units: Double) = (units - place.top) * scale
}

/**
 * From a measured window to the place of the land in it, chapter 3 of FORMAT.md: the glass is 412 page units wide, and what of it lies over the strip of hours chooses between the two framings. So the drawing
 * stands on the strip, and what is under that covers the rest of it.
 */
internal object SheetCamera {
    /** What a sheet asks for its number, as a city does; the page has its own measure of it. */
    const val NUMBER = 113.0
    private const val PAGE = 412.0
    private const val SHORT = 585.0
    private const val TALL = 752.0
    private const val SIDE = 26.0
    /** The number takes no more than this of what is free under the words: under it stands the land. */
    private const val SHARE = .42

    fun place(w: PressWindow, pack: SheetPack): SheetSeat {
        require(w.width > 0 && w.height > 0) { "no window" }
        val unit = w.width / PAGE
        val foot = w.foot.coerceIn(1.0, w.height)
        val k = clamp((foot / unit - SHORT) / (TALL - SHORT))
        fun between(of: (SheetFraming) -> Float) = mix(of(pack.short).toDouble(), of(pack.tall).toDouble(), k)
        val s = between { it.z } * unit
        val left = between { it.x }
        val ground = between { it.foot }
        val top = ground - foot / s
        fun box(l: Double, t: Double, r: Double, b: Double) = SheetBox((left + l / s).toFloat(), (top + t / s).toFloat(), (left + r / s).toFloat(), (top + b / s).toFloat())
        val isOver = w.words > 0
        val high = minOf(w.numberHeight, if (isOver) maxOf(LEAST, (foot - w.words) * SHARE) else w.numberHeight)
        val at = if (isOver) w.words + 4 + minOf(24.0, (foot - w.words) * .06) else SIDE
        val number = if (high > 0) NumberSeat(null, w.width - SIDE, at, high) else null
        val names = if (isOver) box(SIDE, maxOf(0.0, w.names - 22), w.width - SIDE, w.names) else box(0.0, 0.0, w.width, NAMES)
        val words = if (isOver) box(SIDE, w.names + 10, w.width - SIDE, w.words - 10) else NOWHERE
        val digits = number?.let { box(w.width - SIDE - w.numberWidth * high, at, w.width - SIDE, at + high) } ?: NOWHERE
        fun seat(vararg boxes: SheetBox) = SheetPlace(left.toFloat(), top.toFloat(), (w.width / s).toFloat(), (w.height / s).toFloat(), boxes.toList(), ground.toFloat())
        return SheetSeat(
            seat(words, digits, NOWHERE, if (isOver) names else NOWHERE), seat(names, digits), seat(if (isOver) words else names, box(0.0, 0.0, w.width, foot)), number, s, w.width, w.height, foot,
        )
    }

    private const val LEAST = 24.0
    private const val NAMES = 30.0
    /** Where no letters stand nothing need grow thin. */
    private val NOWHERE = SheetBox(-999f, -999f, -998f, -998f)
}
