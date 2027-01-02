package zone.disinfo.wx.sheet.press

import zone.disinfo.wx.sheet.MoonAt
import zone.disinfo.wx.sheet.SheetState

/**
 * [SheetState] in the numbers the press reckons with. Where nothing is known of [noon], morning turns to evening at once.
 *
 * [noon]: hours from the middle between sunrise and sunset, -12 to 12. [after]: hours since a storm has left the page, [NEVER] if there was none, null while it stands.
 */
internal data class SheetHour(
    val sun: Double, val isMorning: Boolean, val day: Double?, val moon: MoonAt?, val cloud: Double, val storm: Double, val rain: Double, val snow: Double, val hail: Double, val white: Double, val fog: Double, val wind: Double,
    val month: Int, val clock: Double, val degrees: Double, val stormGoes: Boolean, val whiteGoes: Boolean, val wet: Double, val since: Double?, val tide: Double?,
    val noon: Double? = null, val dust: Double = 0.0, val dustGoes: Boolean = false, val after: Double? = null, val smoke: Double = 0.0, val dress: Boolean = false,
) {
    companion object {
        const val NEVER = 999.0

        fun of(s: SheetState) = SheetHour(
            s.sun.toDouble(), s.isMorning, s.day?.toDouble(), s.moon, s.cloud.toDouble(), s.storm.toDouble(), s.rain.toDouble(), s.snow.toDouble(), s.hail.toDouble(), s.white.toDouble(), s.fog.toDouble(), s.wind.toDouble(), s.month,
            s.clock.toDouble(), s.degrees.toDouble(), s.stormGoes, s.whiteGoes, s.wet.toDouble(), s.since?.toDouble(), s.tide?.toDouble(),
            s.noon?.toDouble(), s.dust.toDouble(), s.dustGoes, s.after?.toDouble(), s.smoke.toDouble(), s.dress,
        )
    }
}
