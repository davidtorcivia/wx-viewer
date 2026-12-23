package zone.disinfo.wx.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.TemperatureUnit
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.data.WindUnit

class RadarUnitsTest {
    private val us = UnitPreferences()
    private val metric =
        UnitPreferences(TemperatureUnit.C, WindUnit.KMH, PrecipitationUnit.MM, ClockFormat.H24)

    @Test
    fun legendKeepsServerNumbersAndConvertsOnlyWhenAsked() {
        val ticks = listOf(.2f to .03, .3333f to .1, .4667f to .5, .6f to 2.0)
        assertEquals(listOf(".03", ".1", ".5", "2"), radarRateTicks(ticks, us).map { it.second })
        assertEquals(listOf(".76", "2.5", "13", "51"), radarRateTicks(ticks, metric).map { it.second })
        assertEquals("Ticks stay on their colors", ticks.map { it.first }, radarRateTicks(ticks, metric).map { it.first })
        assertEquals("in/hr", radarRateUnit(us))
        assertEquals("mm/hr", radarRateUnit(metric))
        assertEquals("1.25", radarLegendTick("snowtot", 1.25, us))
        assertEquals("100", radarLegendTick("cloud", 100.0, metric))
        assertEquals("-18", radarLegendTick("tmp", 0.0, metric))
        assertEquals("0", radarLegendTick("tmp", 32.0, metric))
        assertEquals("30", radarLegendTick("wind", 30.0, us))
        assertEquals("48", radarLegendTick("wind", 30.0, metric))
    }

    @Test
    fun unitsTheyKeptStayAsTheServerWroteThem() {
        assertEquals("°F", radarFieldUnit("tmp", "°F", us))
        assertEquals("°C", radarFieldUnit("tmp", "°F", metric))
        assertEquals("km/h", radarFieldUnit("gust", "mph", metric))
        assertEquals("mm", radarFieldUnit("qpf", "in", metric))
        assertEquals("cm", radarFieldUnit("snowtot", "in", metric))
        assertEquals("%", radarFieldUnit("cloud", "%", metric))
    }

    @Test
    fun mapNumbersMatchTheLegend() {
        val meta = RadarGridMeta(-75.0, 41.0, 1.0, 2, 2, 1.0, "°", peak = false, uv = false)
        fun grid(value: Int, meta: RadarGridMeta) = RadarGrid(meta, ByteArray(if (meta.uv) 8 else 4) { value.toByte() })
        fun label(value: Int, meta: RadarGridMeta, field: String, units: UnitPreferences) =
            grid(value, meta).label(-75.0, 41.0, field, units)
        val inches = meta.copy(scale = 10.0, suffix = "\"", peak = true)
        assertEquals("68°", label(68, meta, "tmp", us))
        assertEquals("20°", label(68, meta, "tmp", metric))
        assertEquals("30 mph", label(30, meta.copy(suffix = " mph"), "gust", us))
        assertEquals("48 km/h", label(30, meta.copy(suffix = " mph"), "gust", metric))
        assertEquals("0 km/h", label(0, meta.copy(suffix = " mph", uv = true), "wind", metric))
        assertEquals(".3\"", label(3, inches, "qpf", us))
        assertEquals("7.6 mm", label(3, inches, "qpf", metric))
        assertEquals("7.6 cm", label(30, inches, "snowtot", metric))
    }

    @Test
    fun distanceFollowsTheWindUnit() {
        assertEquals("20 mi", radarDistance(40_000.0, us).first)
        assertEquals(32_186.88, radarDistance(40_000.0, us).second, .01)
        assertEquals("2000 ft", radarDistance(1_000.0, us).first)
        assertEquals("20 km", radarDistance(40_000.0, metric).first)
        assertEquals("500 m", radarDistance(900.0, metric).first)
        assertEquals("5 mi", radarDistance(10_000.0, us.copy(windUnit = WindUnit.KNOTS)).first)
    }

    @Test
    fun tappedPointReadsInTheirUnitsAndSaysWhereItCameFrom() {
        val json = JSONObject(
            """{"tmp":68,"dpt":50,"wind":{"mph":12,"from":225},"gust":25,"cloud":40,"qpf":0.25,"snowtot":1.2}"""
        )
        val observed = RadarFrame(1_797_973_200L, "rtma", field = "tmp/rtma")
        val forecast = observed.copy(source = "rrfs", field = "tmp/rrfs", cycle = "12", forecastHour = 9)
        assertEquals(
            listOf("68°F  dew point 50°", "Wind SW 12 mph, gusts 25", "Clouds 40%", "Precip 0.25\" since run start",
                "Snow 1.2\" since run start", "Tue 9:00 PM UTC · observed (RTMA)"),
            radarPointLines(json, observed, "UTC", us),
        )
        assertEquals(
            listOf("20°C  dew point 10°", "Wind SW 19 km/h, gusts 40", "Clouds 40%", "Precip 6 mm since run start",
                "Snow 3.0 cm since run start", "Tue 21:00 UTC · forecast (RRFS 12Z run)"),
            radarPointLines(json, forecast, "UTC", metric),
        )
        // Calm is judged on the server's mph, before 0.9 mph rounds up to 1 km/h.
        assertEquals("Wind calm", radarPointLines(JSONObject("""{"wind":{"mph":0.9,"from":10}}"""), observed, "UTC", metric)[0])
        assertEquals("Outside the model area", radarPointLines(JSONObject(), observed, "UTC", us)[0])
    }
}
