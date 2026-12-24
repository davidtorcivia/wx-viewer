package zone.disinfo.wx.map.screen

import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.map.paint.PaintReader
import zone.disinfo.wx.map.paint.PaintTimeline
import zone.disinfo.wx.ui.RadarBounds

/** Sleet and freezing rain: the radar cannot tell them from rain and snow, so the page says where they may be. */
internal object MapFrost {
    private const val SIDE = 9

    /** The newest scan has snow somewhere: only then is it worth asking how cold the air is. */
    fun snow(timeline: PaintTimeline): Boolean {
        val p = timeline.scans.lastOrNull()?.wide ?: return false
        if (p.channels < 3) return false
        var i = 0
        // Every seventh cell is enough to find a field of snow.
        while (i < p.width * p.height) {
            if (p.pixels[i * p.channels].toInt() != 0 && p.pixels[i * p.channels] != 255.toByte() && p.pixels[i * p.channels + 1] < 0) return true
            i += 7
        }
        return false
    }

    /** Whether something falls in [view] through air near freezing, [warmth] in Fahrenheit. */
    fun doubtful(timeline: PaintTimeline, view: RadarBounds, time: Double, warmth: (Double, Double) -> Double?): Boolean {
        val reader = PaintReader(timeline)
        var found = 0
        for (j in 0 until SIDE) for (i in 0 until SIDE) {
            val lon = view.west + (view.east - view.west) * (i + .5) / SIDE
            val lat = view.south + (view.north - view.south) * (j + .5) / SIDE
            val t = warmth(lon, lat) ?: continue
            if (t !in 26.0..34.0) continue
            val r = reader.at(lon, lat, time) ?: continue
            if (r.covered > .5f && r.level > .4f) found++
        }
        return found >= 2
    }

    /** What the server's minutes for this place know better than the radar; for the ground a few kilometres around it. */
    fun known(nowcast: RainNowcast?, lon: Double, lat: Double): ((Double, Double, Long) -> PrecipKind?)? {
        if (nowcast == null || nowcast.kinds.none { it == PrecipKind.SLEET || it == PrecipKind.FREEZING_RAIN }) return null
        return { x, y, at ->
            val i = Math.floorDiv(at - nowcast.timeMillis, nowcast.stepSeconds * 1000L).toInt()
            val near = Math.hypot((x - lon) * Math.cos(Math.toRadians(lat)), y - lat) < NEAR
            nowcast.kinds.getOrNull(i)?.takeIf { near && (it == PrecipKind.SLEET || it == PrecipKind.FREEZING_RAIN) }
        }
    }

    /** Degrees: eight kilometres, as far as the server itself looks around a place. */
    private const val NEAR = .072
}
