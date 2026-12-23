package zone.disinfo.wx.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZoneId
import kotlin.math.*
import zone.disinfo.wx.data.*

/** A thick stretch of the scale. Quantities fill from zero; ranges sit where they fall. */
internal data class GaugeSpan(val from: Double, val to: Double, val color: (WxColors) -> Color)

/** A name on the scale, with a tick unless it names a stretch or an end. */
internal data class GaugeMark(val at: Double, val label: String, val tick: Boolean = true)

internal data class Gauge(
    val from: Double,
    val to: Double,
    val pointer: Double? = null,
    val spans: List<GaugeSpan> = emptyList(),
    /** Most important first: a name with no room is left out along with its tick. */
    val marks: List<GaugeMark> = emptyList(),
    val temperatureScale: Boolean = false,
)

internal data class CellReading(
    val key: String,
    val title: String,
    val value: String,
    val sub: String,
    val gauge: Gauge? = null,
    val detail: String? = null,
    val unit: String = "",
    val windFrom: Double? = null,
)

internal fun ensembleAt(points: List<ChartEnsemblePoint>, at: Long): Pair<Double, Double>? {
    val right = points.indexOfFirst { it.timeMillis >= at }
    if (right < 0) return null
    if (right == 0) {
        val p = points[0]
        return if (at == p.timeMillis && p.p10 != null && p.p90 != null) p.p10 to p.p90 else null
    }
    val a = points[right - 1]
    val b = points[right]
    if (a.p10 == null || a.p90 == null || b.p10 == null || b.p90 == null) return null
    val t = (at - a.timeMillis).toDouble() / (b.timeMillis - a.timeMillis)
    return (a.p10 + (b.p10 - a.p10) * t) to (a.p90 + (b.p90 - a.p90) * t)
}

private val COMPASS =
    listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")

/** "north-northwest", the way a person would say it. */
internal fun directionWords(degrees: Double): String {
    val point = ((degrees / 22.5).roundToInt() % 16 + 16) % 16
    if (point % 2 == 0) return COMPASS[point / 2]
    val sides = listOf(COMPASS[point / 2], COMPASS[(point / 2 + 1) % 8])
    return "${sides.first { it.length <= 5 }}-${sides.first { it.length > 5 }}"
}

/** Daylight inside one local day. In far northern summers the sun can set after midnight. */
internal fun daylightSpans(
    rise: Long?, set: Long?, start: Long, end: Long, sunUp: Boolean,
): List<Pair<Long, Long>> =
    when {
        rise != null && set != null ->
            if (rise < set) listOf(rise to set) else listOf(start to set, rise to end)
        rise != null -> listOf(rise to end)
        set != null -> listOf(start to set)
        sunUp -> listOf(start to end)
        else -> emptyList()
    }

private fun feelsReading(r: WeatherHour?, units: DisplayUnits): CellReading {
    val air = r?.tempF
    // Humidity only counts from 80° up and wind only down to 50°: a gap elsewhere is harmless.
    val feels =
        feelsLike(
            air,
            r?.dewpointF ?: air?.takeIf { it < 80 },
            r?.windMph ?: 0.0.takeIf { (air ?: 0.0) > 50 },
        )
    val sub =
        if (air == null) "Temperature not available."
        else if (feels == null) "${if (air >= 80) "Humidity" else "Wind"} not available."
        else {
            val gap = units.toTemp(feels).roundToInt() - units.toTemp(air).roundToInt()
            when {
                gap < 0 -> "Wind makes it feel ${-gap}° colder than the air."
                gap > 0 -> "Humidity makes it feel $gap° hotter than the air."
                else -> "Same as the air temperature."
            }
        }
    return CellReading(
        "feels",
        "Feels like",
        degrees(feels, units),
        sub,
        feels?.let {
            Gauge(
                min(0.0, it - 4),
                max(110.0, it + 4),
                it,
                marks =
                    listOf(
                        GaugeMark(32.0, "${degrees(32.0, units)} freezing"),
                        GaugeMark(90.0, "${degrees(90.0, units)} hot"),
                    ),
                temperatureScale = true,
            )
        },
        "feels",
    )
}

private fun dewReading(r: WeatherHour?, units: DisplayUnits): CellReading {
    val dew = r?.dewpointF
    val comfort =
        when {
            dew == null -> ""
            dew < 40 -> "dry"
            dew < 55 -> "comfortable"
            dew < 61 -> "a little humid"
            dew < 66 -> "humid"
            dew < 71 -> "muggy"
            else -> "oppressive"
        }
    return CellReading(
        "dew",
        "Dew point",
        degrees(dew, units),
        if (dew == null) "Humidity not available."
        else
            "Feels $comfort" +
                (r.tempF?.let { ", at ${humidity(it, dew)} relative humidity." } ?: "."),
        dew?.let {
            Gauge(
                min(20.0, it - 3),
                max(80.0, it + 3),
                it,
                listOf(GaugeSpan(40.0, 55.0) { c -> c.edge }),
                listOf(
                    GaugeMark(47.5, "comfortable", tick = false),
                    GaugeMark(73.0, "muggy", tick = false),
                    GaugeMark(30.0, "dry", tick = false),
                ),
            )
        },
        "humidity",
    )
}

private fun windReading(r: WeatherHour?, units: DisplayUnits): CellReading {
    val speed = r?.windMph
    val gust = r?.gustMph?.takeIf { it - (speed ?: 0.0) >= 5 }
    val calm = speed != null && units.toWind(speed).roundToInt() == 0
    val from = r?.windFrom?.takeIf { !calm }
    val gusts = gust?.let { "gusts to ${units.toWind(it).roundToInt()}" }
    return CellReading(
        "wind",
        "Wind",
        if (speed == null) "--"
        else if (calm) "Calm" else units.toWind(speed).roundToInt().toString(),
        when {
            speed == null -> "Not available."
            calm -> gusts?.let { "But $it ${units.windLabel}." } ?: "Less than 1 ${units.windLabel}."
            else ->
                listOfNotNull(from?.let { "from the ${directionWords(it)}" }, gusts)
                    .joinToString(", ")
                    .ifBlank { "Direction not available" }
                    .replaceFirstChar { it.uppercase() } + "."
        },
        speed?.let {
            Gauge(
                0.0,
                max(40.0, max(it, gust ?: 0.0)),
                spans =
                    listOfNotNull(
                        gust?.let { g -> GaugeSpan(it, g) { c -> c.wind.copy(alpha = .4f) } },
                        GaugeSpan(0.0, it) { c -> c.wind },
                    ),
                marks = listOf(GaugeMark(15.0, "breezy"), GaugeMark(30.0, "very windy")),
            )
        },
        "wind",
        if (speed == null || calm) "" else units.windLabel,
        from,
    )
}

private fun cloudReading(r: WeatherHour?, night: Boolean): CellReading {
    val cloud = r?.cloud?.coerceIn(0.0, 100.0)
    return CellReading(
        "sky",
        "Cloud cover",
        cloud?.let { "${it.roundToInt()}%" } ?: "--",
        weatherSky(cloud, night).ifBlank { "Not available" } + ".",
        cloud?.let {
            Gauge(
                0.0,
                100.0,
                spans = listOf(GaugeSpan(0.0, it) { c -> c.inkSoft }),
                marks =
                    listOf(
                        GaugeMark(0.0, "clear", tick = false),
                        GaugeMark(100.0, "overcast", tick = false),
                    ),
            )
        },
    )
}

/**
 * The chance comes from the daily forecast's day or night window holding [t], and the amount from
 * the hourly forecast for what is left of it. The two can disagree, so a low chance never leads
 * when hours of rain are ahead.
 */
private fun rainReading(f: Forecast, units: DisplayUnits, t: Long, now: Long): CellReading {
    val zone = f.timeZone
    val period = precipPeriods(f).firstOrNull { t >= it.startMillis && t < it.endMillis }
    val end = period?.endMillis ?: (t + WX_HOUR)
    val left = f.hours.filter { it.timeMillis + WX_HOUR > t && it.timeMillis < end }
    val wet = left.filter { (it.precipIn ?: 0.0) >= .01 }
    val snowy = if (wet.isEmpty()) period?.kind?.isSnow == true else wet.any { it.snowy == true }
    val kind =
        if (snowy) "snow"
        else (period?.kind?.takeUnless { wet.isNotEmpty() && it.isSnow } ?: PrecipKind.RAIN).label
    val today = weatherDate(now, zone)
    val span =
        when {
            period == null -> "this hour"
            period.date == today -> if (period.night) "tonight" else "today"
            period.night && period.date == today.minusDays(1) -> "overnight"
            else -> clock(t, zone, "EEE").let { day ->
                // After midnight the night still belongs to the evening it started.
                if (period.night) clock(period.startMillis, zone, "EEE") + " night" else day
            }
        }
    val chance = period?.chance
    val until = units.hourText(min(end, (left.lastOrNull()?.timeMillis ?: t) + WX_HOUR), zone)
    val covered = left.isNotEmpty() && left.last().timeMillis + WX_HOUR >= end
    val amount =
        units.precip(wet.sumOf { (if (snowy) it.snowIn else it.precipIn) ?: 0.0 }, snowy)
    val chanceText = chance?.let { "${it.roundToInt()}%" }
    val leadAmount = chanceText == null || (wet.isNotEmpty() && chance < 20)
    return CellReading(
        "rain",
        if (leadAmount) "${kind.replaceFirstChar { it.uppercase() }} $span"
        else "Chance of $kind $span",
        when {
            !leadAmount -> chanceText!!
            wet.isNotEmpty() -> amount
            left.any { it.precipIn != null } -> "Dry"
            else -> "--"
        },
        when {
            leadAmount && wet.isNotEmpty() ->
                if (chanceText == null) "Expected by $until."
                else "By $until. The daily forecast gives it only $chanceText."
            leadAmount -> if (left.any { it.precipIn != null }) "Until $until." else "Not available."
            wet.isNotEmpty() -> "About $amount by $until."
            chance == 0.0 -> "No $kind expected."
            !covered -> ""
            chance!! < 20 -> "Probably dry until $until."
            else -> "The hourly forecast stays dry until $until."
        },
        chance?.let {
            Gauge(
                0.0,
                100.0,
                spans =
                    listOf(
                        GaugeSpan(0.0, it) { c ->
                            when {
                                snowy -> c.snow
                                kind == PrecipKind.FREEZING_RAIN.label -> c.ice
                                else -> c.rain
                            }
                        }
                    ),
                marks = listOf(GaugeMark(30.0, "possible"), GaugeMark(60.0, "likely")),
            )
        },
        "precip",
    )
}

private fun laterReading(
    f: Forecast,
    units: DisplayUnits,
    ensemble: List<ChartEnsemblePoint>,
    base: Long,
    baseTemp: Double?,
    selected: Boolean,
    now: Long,
    hours: Int,
): CellReading {
    val at = base + hours * WX_HOUR
    val temp = weatherRowAt(f.hours, at)?.tempF
    val range = ensembleAt(ensemble, at)
    val clockText =
        units.hourText(at, f.timeZone) +
            if (weatherDate(at, f.timeZone) == weatherDate(now, f.timeZone)) ""
            else " " + clock(at, f.timeZone, "EEE")
    fun whole(v: Double) = units.toTemp(v).roundToInt()
    val runs = range?.let { (a, b) ->
        val span = if (whole(a) == whole(b)) "${whole(b)}°" else "${whole(a)}–${whole(b)}°"
        when {
            temp == null -> ""
            whole(temp) > whole(b) -> " Most model runs are cooler, $span."
            whole(temp) < whole(a) -> " Most model runs are warmer, $span."
            else -> " Most model runs say $span."
        }
    }
    // Both later cells share the coming day's scale, so a wide band means an uncertain hour.
    val dayAhead = base..base + 24 * WX_HOUR
    val around =
        f.hours.filter { it.timeMillis in dayAhead }.mapNotNull { it.tempF } +
            ensemble.filter { it.timeMillis in dayAhead }.flatMap { listOfNotNull(it.p10, it.p90) } +
            listOfNotNull(baseTemp, temp, range?.first, range?.second)
    val slack = max(1.0, (10 - ((around.maxOrNull() ?: 0.0) - (around.minOrNull() ?: 0.0))) / 2)
    return CellReading(
        "later$hours",
        if (selected) "$hours hours later" else "In $hours hours",
        degrees(temp, units),
        if (temp == null) "Not in this forecast." else "At $clockText.${runs.orEmpty()}",
        temp?.let {
            val low = around.min() - slack
            val high = around.max() + slack
            Gauge(
                low,
                high,
                it,
                listOfNotNull(range?.let { (a, b) -> GaugeSpan(a, b) { c -> c.edge } }),
                listOfNotNull(
                    baseTemp?.let { now ->
                        GaugeMark(now, "${if (selected) "then" else "now"} ${degrees(now, units)}")
                    },
                    GaugeMark(low, degrees(low, units), tick = false),
                    GaugeMark(high, degrees(high, units), tick = false),
                ),
            )
        },
    )
}

/** Amber that clears 3:1 on both papers; the glyph sun is a small filled shape, this is a bar. */
internal fun daylightColor(dark: Boolean) =
    if (dark) oklch(.80, .14, 78.0) else oklch(.62, .14, 62.0)

private fun sunReading(
    f: Forecast, place: Place, units: DisplayUnits, t: Long, now: Long, sunUp: Boolean,
): CellReading {
    val zone = f.timeZone
    val sun = webSolarDay(t, place, zone)
    val next = webNextSolarEvent(t, place, zone)
    val date = weatherDate(t, zone)
    val id = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.of("UTC"))
    val start = date.atStartOfDay(id).toInstant().toEpochMilli()
    val end = date.plusDays(1).atStartOfDay(id).toInstant().toEpochMilli()
    val light = daylightSpans(sun.rise, sun.set, start, end, sunUp)
    val minutes = (light.sumOf { it.second - it.first } / 60_000.0).roundToInt()
    val day = if (date == weatherDate(now, zone)) "today" else "on " + clock(t, zone, "EEEE")
    return CellReading(
        "sun",
        next?.name ?: "Sun",
        next?.let { units.timeOf(it.timeMillis, zone) } ?: if (sunUp) "Up" else "Down",
        when {
            sun.rise == null && sun.set == null ->
                "${if (sunUp) "Up" else "Down"} all day $day."
            else -> "${minutes / 60} h ${minutes % 60} min of daylight $day."
        },
        Gauge(
            start.toDouble(),
            end.toDouble(),
            t.toDouble(),
            light.map { GaugeSpan(it.first.toDouble(), it.second.toDouble()) { c -> daylightColor(c.dark) } },
            listOfNotNull(sun.rise, sun.set).map {
                GaugeMark(it.toDouble(), units.timeOf(it, zone))
            },
        ),
        "sun",
    )
}

internal fun conditionReadings(
    f: Forecast,
    place: Place,
    units: DisplayUnits,
    at: Long?,
    ensemble: List<ChartEnsemblePoint>,
    now: Long,
): List<CellReading> {
    val t = at ?: now
    val r = if (at == null) observationRow(f, now) else weatherRowAt(f.hours, t)
    val sunUp = webSunAltitude(t, place.lat, place.lon) >= -.8
    fun later(hours: Int) =
        laterReading(f, units, ensemble, t, r?.tempF, at != null, now, hours)
    return listOf(
        feelsReading(r, units),
        dewReading(r, units),
        windReading(r, units),
        cloudReading(r, night = !sunUp),
        rainReading(f, units, t, now),
        later(3),
        later(12),
        sunReading(f, place, units, t, now, sunUp),
    )
}

private val TitleStyle = webTextStyle(14f, 96f, 600, 18f)
private val SentenceStyle = webTextStyle(13f, 96f, 400, 18f)
private val GaugeStyle = webTextStyle(11f, 84f, 500, 14f)
private val ColumnGap = 20.dp

@Composable
fun WebConditionCells(
    forecast: Forecast,
    place: Place,
    units: DisplayUnits,
    selectedTime: Long?,
    ensemble: List<ChartEnsemblePoint>,
    openDetail: String?,
    onDetail: (String?) -> Unit,
    modifier: Modifier = Modifier,
    nowMillis: Long = System.currentTimeMillis(),
) {
    val colors = Wx.colors
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val half = (maxWidth - ColumnGap) / 2
        val columns = if (half / density.fontScale.coerceAtLeast(1f) >= 118.dp) 2 else 1
        val cellWidth = if (columns == 2) half else maxWidth
        val content =
            remember(forecast, place, units, selectedTime, ensemble, nowMillis / 60_000) {
                conditionReadings(forecast, place, units, selectedTime, ensemble, nowMillis)
            }
        // Reserve each cell's tallest text over every hour that can be picked, so scrubbing a
        // chart never moves the page under the finger.
        fun tallest(texts: List<String>, style: TextStyle, width: Dp): Dp {
            val room = Constraints(maxWidth = with(density) { width.roundToPx() })
            // The longest few contain the tallest; measuring all of them is slow.
            val height =
                texts.distinct().sortedByDescending { it.length }.take(4).maxOf {
                    measure.measure(AnnotatedString(it), style, constraints = room).size.height
                }
            return with(density) { height.toDp() }
        }
        fun titleWidth(cell: CellReading) = cellWidth - if (cell.detail != null) 18.dp else 0.dp
        val reserved =
            remember(forecast, place, units, ensemble, cellWidth, density, nowMillis / WX_HOUR) {
                val hours =
                    listOf<Long?>(null) +
                        forecast.hours
                            .filter { it.timeMillis + WX_HOUR > nowMillis }
                            .take(49)
                            .map { it.timeMillis }
                val all =
                    hours.map {
                        conditionReadings(forecast, place, units, it, ensemble, nowMillis)
                    }
                content.indices.map { i ->
                    tallest(all.map { it[i].title }, TitleStyle, titleWidth(content[i])) to
                        tallest(all.map { it[i].sub }, SentenceStyle, cellWidth)
                }
            }
        Column {
            content.zip(reserved).chunked(columns).forEach { row ->
                val cells = row.map { it.first }
                val titleHeight =
                    cells.maxOf { tallest(listOf(it.title), TitleStyle, titleWidth(it)) }
                // A longer title to come is held as space under the sentence, not above the value.
                val spare = (row.maxOf { it.second.first } - titleHeight).coerceAtLeast(0.dp)
                val sentenceHeight = row.maxOf { it.second.second } + spare
                Column {
                    HorizontalDivider(color = colors.rule)
                    Row(horizontalArrangement = Arrangement.spacedBy(ColumnGap)) {
                        cells.forEach { cell ->
                            ConditionCell(
                                cell,
                                openDetail == cell.detail && cell.detail != null,
                                { open -> onDetail(if (open) cell.detail else null) },
                                titleHeight,
                                sentenceHeight,
                                Modifier.weight(1f),
                            )
                        }
                    }
                    val active = cells.firstOrNull { it.detail != null && it.detail == openDetail }
                    SwitchingCardDetail(
                        detail = active?.detail,
                        modifier = Modifier.testTag("condition_detail_row_${cells.first().key}"),
                    ) { retainedDetail ->
                        Column(Modifier.padding(bottom = 24.dp).testTag("condition_detail")) {
                            // The heavy stretch sits under the reading this detail belongs to.
                            Row(horizontalArrangement = Arrangement.spacedBy(ColumnGap)) {
                                cells.forEach { cell ->
                                    Box(
                                        Modifier.weight(1f)
                                            .height(2.dp)
                                            .background(
                                                if (cell.detail == retainedDetail) colors.ink
                                                else Color.Transparent
                                            )
                                    )
                                }
                            }
                            WebConditionDetail(
                                retainedDetail,
                                forecast,
                                place,
                                units,
                                nowMillis,
                                Modifier.fillMaxWidth().padding(top = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConditionCell(
    cell: CellReading,
    expanded: Boolean,
    onExpand: (Boolean) -> Unit,
    titleHeight: Dp,
    sentenceHeight: Dp,
    modifier: Modifier,
) {
    val colors = Wx.colors
    Column(
        modifier
            .then(
                if (cell.detail != null)
                    Modifier.clickable(role = Role.Button) { onExpand(!expanded) }
                else Modifier
            )
            .semantics(mergeDescendants = true) {
                if (cell.detail != null)
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .testTag("condition_${cell.key}")
            .padding(top = 12.dp, bottom = 16.dp)
    ) {
        Row(Modifier.heightIn(min = titleHeight), verticalAlignment = Alignment.Top) {
            WebText(cell.title, 14f, 96f, 600, Modifier.weight(1f), lineHeight = 18f)
            if (cell.detail != null)
                CardExpansionHint(
                    expanded,
                    colors.ink,
                    Modifier.padding(start = 6.dp, top = 3.dp)
                        .testTag("condition_hint_${cell.key}"),
                )
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WebText(
                cell.value,
                38f,
                56f,
                820,
                Modifier.alignByBaseline(),
                lineHeight = 40f,
                maxLines = 1,
            )
            if (cell.unit.isNotBlank())
                WebText(cell.unit, 16f, 72f, 600, Modifier.alignByBaseline(), maxLines = 1)
            cell.windFrom?.let { WindArrow(it, colors.wind, Modifier.align(Alignment.CenterVertically)) }
        }
        WebText(
            cell.sub,
            13f,
            modifier = Modifier.padding(top = 4.dp).heightIn(min = sentenceHeight),
            color = colors.inkSoft,
            lineHeight = 18f,
        )
        ConditionGauge(cell.gauge, Modifier.padding(top = 10.dp).widthIn(max = 280.dp))
    }
}

/** Points the way the wind blows, like the arrows on the hourly chart. */
@Composable
private fun WindArrow(from: Double, color: Color, modifier: Modifier) {
    val size = with(LocalDensity.current) { 22.sp.toDp() }
    Canvas(modifier.padding(start = 2.dp).size(size)) {
        val a = Math.toRadians(from + 180)
        val along = Offset(sin(a).toFloat(), -cos(a).toFloat()) * (this.size.width / 2)
        val across = Offset(-along.y, along.x)
        val tip = center + along
        drawLine(color, center - along, center + along * .5f, this.size.width * .1f)
        drawPath(
            Path().apply {
                moveTo(tip.x, tip.y)
                (tip - along * .8f + across * .42f).let { lineTo(it.x, it.y) }
                (tip - along * .8f - across * .42f).let { lineTo(it.x, it.y) }
                close()
            },
            color,
        )
    }
}

/** Left edges for centered labels, kept inside the width; null where an earlier one is in the way. */
internal fun placeLabels(
    centers: List<Float>, widths: List<Float>, total: Float, gap: Float,
): List<Float?> {
    val taken = mutableListOf<ClosedFloatingPointRange<Float>>()
    return centers.indices.map { i ->
        val left = (centers[i] - widths[i] / 2).coerceIn(0f, max(0f, total - widths[i]))
        val room = left - gap..left + widths[i] + gap
        if (widths[i] > total || taken.any { it.start < room.endInclusive && it.endInclusive > room.start })
            null
        else left.also { taken += left..left + widths[i] }
    }
}

/** The sentence above says the same thing in words, so the drawing itself stays silent. */
@Composable
private fun ConditionGauge(gauge: Gauge?, modifier: Modifier) {
    val colors = Wx.colors
    val measure = rememberTextMeasurer()
    val labelHeight = with(LocalDensity.current) { 14.sp.toDp() }
    Canvas(modifier.fillMaxWidth().height(17.dp + labelHeight)) {
        gauge ?: return@Canvas
        val mid = 7.dp.toPx()
        fun x(value: Double) =
            ((value - gauge.from) / (gauge.to - gauge.from)).coerceIn(0.0, 1.0).toFloat() * size.width
        fun bar(from: Float, to: Float, thick: Float, brush: Brush) =
            drawRect(brush, Offset(from, mid - thick / 2), Size(max(0f, to - from), thick))
        val labels = gauge.marks.map { measure.measure(it.label, GaugeStyle, maxLines = 1) }
        val places =
            placeLabels(
                gauge.marks.map { x(it.at) },
                labels.map { it.size.width.toFloat() },
                size.width,
                4.dp.toPx(),
            )
        if (gauge.temperatureScale) {
            val stops = (0..12).map { temperatureColor(gauge.from + (gauge.to - gauge.from) * it / 12) }
            bar(0f, size.width, 4.dp.toPx(), Brush.horizontalGradient(stops))
        } else bar(0f, size.width, 2.dp.toPx(), SolidColor(colors.rule))
        gauge.spans.forEach {
            bar(x(it.from), x(it.to), 6.dp.toPx(), SolidColor(it.color(colors)))
        }
        gauge.marks.forEachIndexed { i, mark ->
            val left = places[i] ?: return@forEachIndexed
            if (mark.tick) {
                val at = x(mark.at).coerceIn(.5.dp.toPx(), size.width - .5.dp.toPx())
                drawLine(
                    colors.inkSoft,
                    Offset(at, mid - 5.dp.toPx()),
                    Offset(at, mid + 7.dp.toPx()),
                    1.dp.toPx(),
                )
            }
            drawText(labels[i], colors.inkSoft, Offset(left, 17.dp.toPx()))
        }
        gauge.pointer?.let {
            val radius = 5.dp.toPx()
            val at = Offset(x(it).coerceIn(radius, size.width - radius), mid)
            drawCircle(colors.paper, radius + 1.5.dp.toPx(), at)
            drawCircle(colors.ink, radius, at)
        }
    }
}
