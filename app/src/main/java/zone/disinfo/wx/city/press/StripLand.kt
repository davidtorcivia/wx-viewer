package zone.disinfo.wx.city.press

import zone.disinfo.wx.city.CityPack

/** The land of a city as it is drawn on the strip of hours: a part of its own in the pack. The hours give it their light, see [StripPainter]. */
internal class StripLand private constructor() {
    companion object {
        /** Null where a pack has none; then the strip is sky and weather alone. */
        fun of(pack: CityPack): StripLand? = null
    }
}
