package zone.disinfo.wx.map.words

import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.map.paint.PaintCamera
import zone.disinfo.wx.map.paint.PaintLevels
import zone.disinfo.wx.map.paint.PaintReader
import zone.disinfo.wx.map.paint.PaintTimeline

/**
 * The painted rain, read for words: the same scans, the same motion, told in the steps of the
 * alerts. [ice] knows better than the radar, which cannot see sleet and freezing rain: it gives the
 * kind of the precipitation model at a longitude, latitude and epoch millisecond, or null.
 */
internal class PaintedRain(
    timeline: PaintTimeline,
    /** Another number for other news of [ice]. */
    iceKey: Long = 0,
    private val ice: ((Double, Double, Long) -> PrecipKind?)? = null,
) : RainOverTime {
    private val reader = PaintReader(timeline)
    override val from = requireNotNull(timeline.first) { "no scan" } * 1000
    override val lastScan = requireNotNull(timeline.last) * 1000
    override val until = lastScan + if (timeline.moves) PaintTimeline.NOWCAST * 1000L else 0
    override val revision =
        timeline.scans.fold(17L + iceKey) { a, s -> a * 31 + s.id.hashCode() * 7L + s.time }

    /** See [PaintReader.drift]; [at] in seconds. */
    fun drift(camera: PaintCamera, at: Double) = reader.drift(camera, at)

    override fun strength(x: Double, y: Double, at: Long): Float {
        if (at > until) return Float.NaN
        val lon = World.lon(x)
        val lat = World.lat(y)
        val r = reader.at(lon, lat, at / 1000.0) ?: return Float.NaN
        if (r.covered < .5f) return Float.NaN
        val kind = kind(lon, lat, at, r.snow)
        return RainSteps.strength(rate(dbz(r.level), kind), kind)
    }

    /** How strong the echo is there, null where no radar looks. */
    fun dbz(x: Double, y: Double, at: Long): Double? =
        if (at > until) null else reader.at(World.lon(x), World.lat(y), at / 1000.0)?.takeIf { it.covered >= .5f }?.let { dbz(it.level) }

    override fun asked(x: Double, y: Double, at: Long): Boolean =
        reader.at(World.lon(x), World.lat(y), at / 1000.0)?.known != false

    override fun kind(x: Double, y: Double, at: Long): PrecipKind {
        val lon = World.lon(x)
        val lat = World.lat(y)
        val r = reader.at(lon, lat, at / 1000.0) ?: return PrecipKind.UNKNOWN
        return kind(lon, lat, at, r.snow)
    }

    private fun kind(lon: Double, lat: Double, at: Long, snow: Float) =
        ice?.invoke(lon, lat, at) ?: if (snow > .5f) PrecipKind.SNOW else PrecipKind.RAIN

    companion object {
        /** Back from the paint's level on the scale of rain to the radar's dBZ. */
        fun dbz(level: Float): Double {
            if (level <= 0) return -32.0
            return PaintLevels.dbz(level).toDouble()
        }

        /** Liquid mm an hour, by the server's own two laws (dbz_rate), so that alerts agree. */
        fun rate(dbz: Double, kind: PrecipKind): Double {
            if (dbz <= -32) return .0
            val z = 10.0.pow(dbz / 10)
            return if (kind.isSnow) sqrt(z / 150) else (z / 200).pow(1 / 1.6)
        }
    }
}
