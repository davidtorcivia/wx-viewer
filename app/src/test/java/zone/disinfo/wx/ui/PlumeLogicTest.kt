package zone.disinfo.wx.ui

import androidx.compose.ui.graphics.Color
import java.time.Instant
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.*

class PlumeLogicTest {
    private val zone = "America/New_York"
    private val cycle = EnsembleCycle(Instant.parse("2026-12-22T12:00:00Z").toEpochMilli())
    // Tuesday 11 AM in New York.
    private val now = cycle.epoch + 4 * ENSEMBLE_HOUR
    private val metric =
        UnitPreferences(TemperatureUnit.C, WindUnit.KMH, PrecipitationUnit.MM, ClockFormat.H24)
    private val imperial = UnitPreferences()

    private fun String?.plain() = this?.replace('\u00A0', ' ')

    private fun run(
        cycle: EnsembleCycle = this.cycle,
        half: (Int) -> Double? = { null },
        value: (Int) -> Double,
    ) =
        EnsembleData(
            mapOf(
                "Mean" to
                    (3..60 step 3).map { h ->
                        val v = value(h)
                        val s = half(h)
                        EnsemblePoint(
                            cycle.epoch + h * ENSEMBLE_HOUR,
                            v,
                            s?.let { v - it },
                            s?.let { v - it / 2 },
                            s?.let { v + it / 2 },
                            s?.let { v + it },
                        )
                    }
            ),
            cycle,
            "refs",
        )

    /** The same weather, issued 6 h apart: older totals already hold rain the new run never counts. */
    @Test
    fun totalsCompareTheSameWindow() {
        fun total(from: EnsembleCycle) =
            run(from) { h -> ((from.epoch - cycle.epoch) / ENSEMBLE_HOUR + h + 48) * .01 }.let { data ->
                val start = ((from.epoch - cycle.epoch) / ENSEMBLE_HOUR + 48) * .01
                data.copy(series = mapOf("Mean" to data.mean.map { it.copy(value = it.value - start) }))
            }
        val current = total(cycle)
        val priors =
            priorPlumes(current, listOf(total(cycle.previous(1)), null, total(cycle.previous(3))), true)
        assertEquals(listOf(0, 2), priors.map { it.rank })
        assertEquals(listOf("06Z", "18Z"), priors.map { it.label })
        for (prior in priors) for (point in prior.points) {
            ensembleInterpolate(current.mean, point.timeMillis)?.let {
                assertEquals(it, point.value, 1e-9)
            }
            assertTrue(point.timeMillis >= cycle.epoch)
        }
    }

    @Test
    fun runsThatCannotBeComparedAreLeftOut() {
        val current = run { .5 }
        // Shown data can be an older saved run, making the "previous" request the same run.
        assertTrue(priorPlumes(current, listOf(run { .5 }), false).isEmpty())
        // Ends before the current run starts.
        assertTrue(priorPlumes(current, listOf(run(cycle.previous(11)) { .5 }), true).isEmpty())
    }

    /** Client's law: the drawn band shows the range, no sentence does, and the forecast has no snow. */
    @Test
    fun theChartsShowNoSnowAndSayOnlyPeaks() {
        assertEquals(listOf("TEMPERATURE", "PRECIPITATION", "WIND", "PRECIPITATION_3H"), PlumeParameter.shown.map { it.name })
        assertTrue(compactParameters.none { it.snow })
        val peak = run(half = { 7.0 }) { if (it == 9) 60.0 else 50.0 }
        assertEquals("High 60° at 4 PM, low 50° at 1 PM.", plumePeaks(peak, PlumeParameter.TEMPERATURE, imperial, zone, now).plain())
        assertNull(plumePeaks(peak, PlumeParameter.PRECIPITATION, imperial, zone, now))
    }

    @Test
    fun ticksAreRoundAndCoverTheData() {
        assertEquals(listOf(45.0, 50.0, 55.0, 60.0, 65.0, 70.0, 75.0), niceTicks(48.0, 74.0, 6))
        assertEquals(listOf("0.0", "0.5", "1.0", "1.5 in"), tickLabels(niceTicks(0.0, 1.21, 5), PlumeParameter.PRECIPITATION, imperial))
        assertEquals(listOf("-10°", "-5°", "0°"), tickLabels(niceTicks(-9.0, -1.0, 2), PlumeParameter.TEMPERATURE, metric))
        for (most in 5..6) for (lo in listOf(-31.7, 0.0, 3.3)) for (span in listOf(.1, .37, 1.0, 9.9, 1234.0)) {
            val ticks = niceTicks(lo, lo + span, most)
            assertTrue(ticks.size in 2..most + 1)
            assertTrue(ticks.first() <= lo + 1e-6 && ticks.last() >= lo + span - 1e-6 * span)
        }
    }

    @Test
    fun valuesUseTheDisplayUnits() {
        assertEquals("0.58 to 1.21 in", PlumeParameter.PRECIPITATION.range(.58, 1.21, imperial))
        assertEquals("15 to 31 mm", PlumeParameter.PRECIPITATION.range(.58, 1.21, metric))
        assertEquals("5.1 cm", PlumeParameter.SNOW.text(2.0, metric))
        assertEquals("19 km/h", PlumeParameter.WIND.text(10.0, metric))
        assertEquals("12 mi", plumeDistance(18.7, imperial))
        assertEquals("19 km", plumeDistance(18.7, metric))
    }

    @Test
    fun precipitationTypesReadAsASentence() {
        fun types(vararg kinds: String?) =
            precipitationTypeText(
                kinds.mapIndexed { i, kind -> PrecipTypeHour(cycle.epoch + i * 3 * ENSEMBLE_HOUR, kind) },
                imperial,
                zone,
                now,
            ).plain()
        assertEquals(
            "Snow from 1 PM, then freezing rain from Wed 1 AM",
            types(null, null, "snow", "snow", "snow", null, "zr", "zr"),
        )
        assertEquals("Brief or mixed precipitation", types(null, "rain", "snow", null))
    }

    @Test
    fun theBestEstimateIsTheStrongestMark() {
        fun luminance(c: Color): Double {
            fun f(v: Float) = if (v <= .04045f) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
            return .2126 * f(c.red) + .7152 * f(c.green) + .0722 * f(c.blue)
        }
        val current = run { 1.0 }.let { it.copy(series = it.series + ("RRFS" to it.mean) + ("M001" to it.mean)) }
        val priors = priorPlumes(current, (1..3).map { run(cycle.previous(it)) { 1.0 } }, false)
        for (dark in listOf(false, true)) for (p in PlumeParameter.entries) {
            val colors = wxColors(dark)
            val lines = plumeLines(current, p, priors, "both", colors)
            assertEquals(listOf("Mean", "RRFS", "MEM", "run0", "run1", "run2"), lines.map { it.key })
            assertTrue(lines.drop(1).all { it.width <= lines[0].width / 2 })
            for (line in lines.filter { it.key != "MEM" }) {
                val a = luminance(line.color)
                val b = luminance(colors.paper)
                val contrast = (maxOf(a, b) + .05) / (minOf(a, b) + .05)
                assertTrue("$p ${line.key} dark=$dark $contrast", contrast >= 3)
            }
        }
        assertTrue(plumeLines(current, PlumeParameter.WIND, priors, "bands", wxColors(false)).none { it.key == "MEM" })
    }
}
