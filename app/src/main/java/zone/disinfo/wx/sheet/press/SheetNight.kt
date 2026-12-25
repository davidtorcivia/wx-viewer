package zone.disinfo.wx.sheet.press

import zone.disinfo.wx.city.press.Pixels

/** The inks of the night, for the finished pictures on the page's side. The press has the same in its shader, and both must give the same picture. */
internal object SheetNight {
    /** [day] printed [dark] 0..1 of the way into the night; what [glow] says stays warm (a grey picture of any size, over all of [day]; null: nothing). NOT BUILT YET. */
    fun print(day: Pixels, glow: Pixels?, dark: Float): Pixels = day
}
