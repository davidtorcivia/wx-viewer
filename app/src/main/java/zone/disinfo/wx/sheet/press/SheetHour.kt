package zone.disinfo.wx.sheet.press

import zone.disinfo.wx.sheet.MoonAt
import zone.disinfo.wx.sheet.SheetState

/**
 * The hour as the press reckons with it: all of [SheetState], and what the library tells the press besides ([noon], [dust], [dustGoes], [after]), for which the page's side has no word yet. Where nothing is
 * known of it, morning turns to evening at once at noon, no dust comes, and a storm leaves nothing behind.
 *
 * [noon]: hours from the middle between sunrise and sunset, -12 to 12. [after]: hours since a storm has left the page, [NEVER] if there was none, null while it stands.
 */
internal data class SheetHour(
    val sun: Double, val isMorning: Boolean, val day: Double?, val moon: MoonAt?, val cloud: Double, val storm: Double, val rain: Double, val snow: Double, val hail: Double, val white: Double, val fog: Double, val wind: Double,
    val month: Int, val clock: Double, val degrees: Double, val stormGoes: Boolean, val whiteGoes: Boolean, val wet: Double, val since: Double?, val tide: Double?,
    val noon: Double? = null, val dust: Double = 0.0, val dustGoes: Boolean = false, val after: Double? = null,
) {
    companion object {
        const val NEVER = 999.0

        fun of(s: SheetState) = SheetHour(
            s.sun.toDouble(), s.isMorning, s.day?.toDouble(), s.moon, s.cloud.toDouble(), s.storm.toDouble(), s.rain.toDouble(), s.snow.toDouble(), s.hail.toDouble(), s.white.toDouble(), s.fog.toDouble(), s.wind.toDouble(), s.month,
            s.clock.toDouble(), s.degrees.toDouble(), s.stormGoes, s.whiteGoes, s.wet.toDouble(), s.since?.toDouble(), s.tide?.toDouble(),
        )
    }
}
