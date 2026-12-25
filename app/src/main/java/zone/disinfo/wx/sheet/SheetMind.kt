package zone.disinfo.wx.sheet

/**
 * What the press must know and cannot find in a pack: which picture an hour has, and where it lies on the glass. The side of the page answers, the press asks, on the thread of the glass and
 * with every picture; so both answers are quick and read nothing.
 */
internal interface SheetMind {
    /** Between two whole hours the picture is that of the nearer one; [SheetLook.dark], fall and wind go softly. */
    fun look(hour: Float): SheetLook

    /** Where [picture] lies in a window of so many dots; null as long as the page has no size. */
    fun place(picture: SheetName, width: Int, height: Int): SheetPlace?
}

/**
 * [picture]: one that the pack has. [dark] 0..1: how far it is printed through the inks of the night. [amount] 0..1: how much falls, 0 nothing, whatever the picture was drawn with.
 * [wind] 1 is that of the print.
 */
internal data class SheetLook(val picture: SheetName, val dark: Float, val falling: Falling, val amount: Float, val wind: Float)

/**
 * The window shows of [plate] what begins at [left], [top] and is [width] x [height] units; that may reach over its upper edge, where there is only sky, never over another one.
 * [words]: three boxes in units, words, number and small lines, round which what falls grows thin; an empty one lies outside. [foot]: the upper edge of the strip of hours, in units.
 */
internal class SheetPlace(val plate: SheetPlate, val left: Float, val top: Float, val width: Float, val height: Float, val words: List<SheetBox>, val foot: Float)
