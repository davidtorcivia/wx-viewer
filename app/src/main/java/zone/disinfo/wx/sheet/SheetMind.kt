package zone.disinfo.wx.sheet

import zone.disinfo.wx.city.press.Air
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.MoonNight

/**
 * What the press must know and cannot find in a pack: what an hour looks like, and where the land lies on the glass. The side of the page answers, the press asks, on the thread of the
 * glass and with every picture; so both answers are quick and read nothing.
 */
internal interface SheetMind {
    /**
     * Any hour, not only whole ones: all in it goes softly with [hour], so the finger moves light, sky and weather without a step. Nothing in the picture goes over by a clock of its own.
     * The press may ask for hours near by, to have their lights ready.
     */
    fun look(hour: Float): SheetLook

    /** Where the land lies in a window of so many dots; null as long as the page has no size. All lights of a land share one place, unless a pack draws them otherwise. */
    fun place(light: SheetName, width: Int, height: Int): SheetPlace?
}

/** How much of a [light] there is, over 0 to 1. */
internal data class LightShare(val light: SheetName, val share: Float)

/**
 * One moment of the land. [lights]: one to three that the pack has, the strongest first; their shares make 1. [dark] 0..1: how far it is printed through the inks of the night, with lamps
 * and windows kept warm; 0 where a light is a night itself. [air] is that of the cities: rain, falling and lying snow, fog, cover, wet and wind, each by its amount. By [clock], [sun] and [moon]
 * the press hangs sun, moon and stars and knows, with the weather, who is about.
 */
internal class SheetLook(val lights: List<LightShare>, val dark: Float, val air: Air, val clock: Double, val sun: DayLight, val moon: MoonNight?)

/** A box in units of the sheet. */
internal class SheetBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * The window shows of [sheet] what begins at [left], [top] and is [width] x [height] units. It may reach over an edge; there the sheet goes on, turned over.
 * [words]: three boxes, words, number and small lines, round which what falls grows thin; an empty one lies outside. [foot]: the height of the sheet that touches the strip of hours.
 */
internal class SheetPlace(val sheet: Sheet, val left: Float, val top: Float, val width: Float, val height: Float, val words: List<SheetBox>, val foot: Float)
