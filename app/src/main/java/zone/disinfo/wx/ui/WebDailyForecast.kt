@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package zone.disinfo.wx.ui

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.*
import zone.disinfo.wx.data.*

/** With the names, these keep the bars as wide as a phone allows. */
private val NAME_GAP = 5.dp
private val GLYPH_COLUMN = 28.dp
private val DayStyle = webTextStyle(20f, 620, 26f)
private val DayNoteStyle = webTextStyle(11.5f, 460, 14f)
private val ChanceStyle = webTextStyle(12f, 620, 16f, tabular = true)

/** Weekday names repeat after a week, so those rows also carry their date. */
internal fun dayNote(date: LocalDate, today: LocalDate, period: DailyTemperaturePeriod): String =
    when {
        date == today ->
            when (period) {
                DailyTemperaturePeriod.REST_OF_DAY -> "Rest of day"
                DailyTemperaturePeriod.PARTIAL_REST_OF_DAY -> "Partial day"
                DailyTemperaturePeriod.FULL_DAY -> "Full day"
            }
        date >= today.plusDays(7) ->
            clock(date.atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli(), "UTC", "MMM d")
        else -> ""
    }

/** "Chance of rain: 5% by day, 29% overnight." */
internal fun chanceSentence(periods: List<PrecipPeriod>, date: LocalDate, now: Long): String {
    val parts =
        periods
            .filter { it.date == date && it.endMillis > now && it.chance != null }
            .joinToString(", ") {
                "${it.chance!!.roundToInt()}% ${if (it.night) "overnight" else "by day"}"
            }
    val kind = wettestPeriod(periods, date, now)?.kind ?: return ""
    return "Chance of ${kind.label}: $parts."
}

/**
 * "8 in 10 chance: high 68° to 75°, low 52° to 57°, rain 0.1" to 0.4"." Only for a whole day; what
 * is left of today is not what these ranges are about.
 */
internal fun rangeSentence(day: WeatherDay, units: DisplayUnits): String {
    fun span(range: ValueRange, say: (Double) -> String): String {
        val low = say(range.low)
        val high = say(range.high)
        return if (low == high) low else "$low to $high"
    }
    fun amount(name: String, range: ValueRange?, least: Double, snow: Boolean): String? {
        if (range == null || range.high < least) return null
        val say = { inches: Double -> units.precip(inches, snow) }
        return "$name ${if (range.low < least) "up to ${say(range.high)}" else span(range, say)}"
    }
    val snowy = day.precipType == "snow" || (day.snowIn ?: 0.0) >= .1
    val parts =
        listOfNotNull(
            day.highRange?.let { "high ${span(it) { value -> degrees(value, units) }}" },
            day.lowRange?.let { "low ${span(it) { value -> degrees(value, units) }}" },
            if (snowy) amount("snow", day.snowRange, .1, true)
            else amount("rain", day.precipRange, .05, false),
        )
    return if (parts.isEmpty()) "" else "8 in 10 chance: ${parts.joinToString(", ")}."
}

/** "40% chance of thunderstorms. 20% chance of a freeze." The same limits as the web's. */
internal fun dayHazards(day: WeatherDay, wholeDay: Boolean): String {
    val thunder =
        day.thunder?.takeIf { it >= 15 }?.let { "${chanceText(it / 100)} chance of thunderstorms." }
    // News only where days thaw, and only before the morning it belongs to.
    val freeze =
        day.freezeChance
            ?.takeIf { wholeDay && it >= 5 && (day.highF ?: 0.0) >= 40 }
            ?.let { "${chanceText(it / 100)} chance of a freeze in the morning." }
    return listOfNotNull(thunder, freeze).joinToString(" ")
}

@Composable
fun WebDailyForecast(
    forecast: Forecast,
    units: DisplayUnits,
    modifier: Modifier = Modifier,
    nowMillis: Long = System.currentTimeMillis(),
) {
    val today = weatherDate(nowMillis, forecast.timeZone)
    val outlook = remember(forecast, nowMillis) { dailyTemperatureForecasts(forecast, nowMillis) }
    val periods = remember(forecast) { precipPeriods(forecast) }
    val days = outlook.map { it.day }
    // Keep rows visible even when the source has no temperatures at all.
    val values = days.flatMap { listOfNotNull(it.lowF, it.highF) }
    val low = values.minOrNull()?.minus(2) ?: 0.0
    val high = values.maxOrNull()?.plus(2) ?: 1.0
    val freezing = values.isNotEmpty() && 32.0 in low + 2..high - 2
    val colors = Wx.colors
    val ink = colors.ink
    val context = LocalContext.current
    val face = remember(context) { baseTypeface(context) }
    val metrics = LocalDensity.current
    val density = metrics.density
    val measure = rememberTextMeasurer()
    fun label(sizeSp: Float, weight: Int, align: Paint.Align) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = textFace(face, weight, sizeSp)
            fontFeatureSettings = TABULAR
            textSize = with(metrics) { sizeSp.sp.toPx() }
            color = ink.toArgb()
            textAlign = align
        }
    val lowPaint = remember(face, metrics, ink) { label(14f, BODY_WEIGHT, Paint.Align.RIGHT) }
    val highPaint = remember(face, metrics, ink) { label(17f, STRONG_WEIGHT, Paint.Align.LEFT) }
    // Share measured gutters across days so the scale stays aligned, including -100°/100°.
    // Keep the existing normal-weather gutters: all recovered rain width goes to the bars.
    val leftGutter =
        remember(days, units, lowPaint, density) {
            max(
                30 * density,
                (days
                    .mapNotNull { it.lowF }
                    .maxOfOrNull {
                        lowPaint.measureText(degrees(it, units))
                    } ?: 0f) + 7 * density,
            )
        }
    val rightGutter =
        remember(days, units, highPaint, density) {
            max(
                34 * density,
                (days
                    .mapNotNull { it.highF }
                    .maxOfOrNull {
                        highPaint.measureText(degrees(it, units))
                    } ?: 0f) + 7 * density,
            )
        }
    fun title(item: DailyTemperatureForecast): String =
        if (item.day.date == today.toString()) "Today"
        else clock(weatherDayTime(item.day, forecast.timeZone), forecast.timeZone, "EEE")
    val nameWidth =
        remember(outlook, metrics) {
            val widest =
                outlook.maxOfOrNull { item ->
                    val note = dayNote(LocalDate.parse(item.day.date), today, item.period)
                    max(
                        measure.measure(title(item), DayStyle).size.width,
                        measure.measure(note, DayNoteStyle).size.width,
                    )
                } ?: 0
            (with(metrics) { widest.toDp() } + NAME_GAP).coerceAtLeast(62.dp)
        }
    val moonSize = with(metrics) { 9.sp.toDp() }
    // Measured: at large settings line heights grow less than the letters in them.
    val chanceHeight =
        remember(metrics) { with(metrics) { measure.measure("0%", ChanceStyle).size.height.toDp() } }
    val chanceWidth =
        remember(outlook, periods, metrics) {
            val widest =
                outlook.maxOfOrNull { item ->
                    val top = wettestPeriod(periods, LocalDate.parse(item.day.date), nowMillis)
                    val text = top?.chance?.let { "${it.roundToInt()}%" }.orEmpty()
                    with(metrics) { measure.measure(text, ChanceStyle).size.width.toDp() } +
                        if (top?.night == true) moonSize + 2.dp else 0.dp
                } ?: 0.dp
            widest.coerceAtLeast(36.dp)
        }
    val rowHeight = (with(metrics) { 26.sp.toDp() + 14.sp.toDp() } + 10.dp).coerceAtLeast(54.dp)

    /** Fractions of the shared temperature scale, between the label gutters. */
    fun across(width: Float, value: Double): Float =
        leftGutter +
            ((value - low) / (high - low) * (width - leftGutter - rightGutter).coerceAtLeast(1f))
                .toFloat()

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val beside = nameWidth + GLYPH_COLUMN + chanceWidth + 18.dp
        val plot = maxWidth - beside - with(metrics) { (leftGutter + rightGutter).toDp() }
        // Enlarged text can leave the bars no room beside it; they then take a line of their own.
        val stacked = metrics.fontScale > 1.15f && plot < 90.dp
        Column(Modifier.fillMaxWidth().testTag("daily_forecast")) {
            if (freezing) {
                val text = "${degrees(32.0, units)} freezing"
                Canvas(
                    Modifier.padding(
                            start = if (stacked) 0.dp else nameWidth + GLYPH_COLUMN,
                            end = if (stacked) 0.dp else chanceWidth + 18.dp,
                        )
                        .fillMaxWidth()
                        .height(with(metrics) { 14.sp.toDp() } + 6.dp)
                        .semantics { contentDescription = "Freezing line at ${degrees(32.0, units)}" }
                ) {
                    val name = measure.measure(text, DayNoteStyle)
                    val at = across(size.width, 32.0)
                    drawText(
                        name,
                        colors.inkSoft,
                        Offset(
                            (at - name.size.width / 2).coerceIn(0f, max(0f, size.width - name.size.width)),
                            0f,
                        ),
                    )
                    drawLine(
                        colors.edge.copy(alpha = .55f),
                        Offset(at, size.height - 5.dp.toPx()),
                        Offset(at, size.height),
                        1.dp.toPx(),
                    )
                }
            }
            outlook.forEach { item ->
                val day = item.day
                val date = LocalDate.parse(day.date)
                val note = dayNote(date, today, item.period)
                val wettest = wettestPeriod(periods, date, nowMillis)
                val chance = wettest?.chance
                val kind = wettest?.kind ?: PrecipKind.RAIN
                val periodLabel = if (date == today) note else "Full day"
                val temperatureDescription = when {
                    day.lowF == null && day.highF == null -> "Temperature forecast unavailable"
                    day.lowF == null -> "Low unavailable; high ${degrees(day.highF, units)}"
                    day.highF == null -> "Low ${degrees(day.lowF, units)}; high unavailable"
                    else -> "Low ${degrees(day.lowF, units)}; high ${degrees(day.highF, units)}"
                }
                var expanded by rememberSaveable(day.date) { mutableStateOf(false) }
                val wet = (chance ?: 0.0) >= 30 && (day.precipIn ?: 0.0) >= .01
                val icon =
                    when {
                        wet && kind == PrecipKind.SNOW -> "snow"
                        wet && kind == PrecipKind.FREEZING_RAIN -> "ice"
                        wet -> "rain"
                        day.cloud == null -> ""
                        day.cloud < 25 -> "clear"
                        day.cloud < 60 -> "partly"
                        else -> "cloudy"
                    }
                val name = @Composable {
                    Column(Modifier.width(nameWidth)) {
                        WebText(title(item), 20f, 620, lineHeight = 26f, maxLines = 1)
                        if (note.isNotBlank())
                            WebText(
                                note, 11.5f, 460,
                                color = colors.inkSoft,
                                lineHeight = 14f,
                                maxLines = 1,
                                modifier = Modifier.testTag("day_period_${day.date}"),
                            )
                    }
                    Box(Modifier.width(GLYPH_COLUMN)) {
                        if (icon.isNotBlank())
                            SourceWeatherGlyph(icon, Modifier.size(24.dp), colors.dark)
                    }
                }
                val temperature = @Composable { size: Modifier ->
                    Canvas(
                        size
                            .testTag("day_temperature_${day.date}")
                            .semantics {
                                contentDescription =
                                    "$periodLabel. $temperatureDescription"
                            }
                    ) {
                        val d = density
                        val c = drawContext.canvas.nativeCanvas
                        val plotEnd = this.size.width - rightGutter
                        // Digits share one baseline, centered on the bar.
                        val center = this.size.height / 2 + d
                        val baseline = center + highPaint.textSize * .36f
                        fun freezingLine(from: Float, to: Float) {
                            if (!freezing) return
                            val at = across(this.size.width, 32.0)
                            val line = colors.edge.copy(alpha = .55f)
                            // Step around the digits instead of striking them through.
                            val gap = if (at in from..to) highPaint.textSize * .55f else 0f
                            drawLine(line, Offset(at, 0f), Offset(at, center - gap), d)
                            drawLine(line, Offset(at, center + gap), Offset(at, this.size.height), d)
                        }
                        if (day.highF != null && day.lowF != null && day.highF >= day.lowF) {
                            val a = across(this.size.width, day.lowF)
                            // A very small range still has a visible bar and two separate labels.
                            val x1 = max(a + 6 * d, across(this.size.width, day.highF)).coerceAtMost(plotEnd)
                            val x0 = min(a, x1 - 6 * d)
                            val paint =
                                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    shader =
                                        LinearGradient(
                                            x0,
                                            0f,
                                            max(x0 + 1, x1),
                                            0f,
                                            temperatureColor(day.lowF).toArgb(),
                                            temperatureColor(day.highF).toArgb(),
                                            Shader.TileMode.CLAMP,
                                        )
                                }
                            val lowText = degrees(day.lowF, units)
                            val highText = degrees(day.highF, units)
                            freezingLine(
                                x0 - 8 * d - lowPaint.measureText(lowText),
                                x1 + 8 * d + highPaint.measureText(highText),
                            )
                            c.drawRect(x0, center - 6 * d, x1, center + 6 * d, paint)
                            c.drawText(lowText, x0 - 5 * d, baseline, lowPaint)
                            c.drawText(highText, x1 + 5 * d, baseline, highPaint)
                        } else {
                            // A missing high must not hide a known low, and one value must
                            // never paint a false zero-width range. Keep missing data visible.
                            val label = if (day.lowF == null && day.highF == null) "Temp unavailable"
                                else "L ${degrees(day.lowF, units)}   H ${degrees(day.highF, units)}"
                            val p = Paint(lowPaint).apply { textAlign = Paint.Align.CENTER }
                            val maxWidth = (this.size.width - 8 * d).coerceAtLeast(1f)
                            if (p.measureText(label) > maxWidth) p.textSize *= maxWidth / p.measureText(label)
                            freezingLine(0f, this.size.width)
                            c.drawText(label, this.size.width / 2, center - (p.ascent() + p.descent()) / 2, p)
                        }
                    }
                }
                val rainChance = @Composable {
                    Column(Modifier.width(chanceWidth), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
                        Canvas(
                            Modifier.width(36.dp)
                                .height(22.dp)
                                .testTag("day_precipitation_${day.date}")
                                .semantics {
                                    contentDescription =
                                        chance?.let {
                                            "${it.roundToInt()} percent chance of precipitation" +
                                                if (wettest.night) " overnight" else ""
                                        } ?: "Precipitation chance unavailable"
                                }
                        ) {
                            // Twenty 5% marks remain countable; five columns fit beside a wider range.
                            val active = ((chance ?: 0.0) / 5).roundToInt().coerceIn(0, 20)
                            val wetColor = precipitationColor(kind, colors.dark)
                            for (i in 0 until 20) drawRect(
                                if (i < active) wetColor else ink.copy(alpha = .18f),
                                Offset((4 + i % 5 * 6).dp.toPx(), (i / 5 * 6).dp.toPx()),
                                Size(4.dp.toPx(), 4.dp.toPx()),
                            )
                        }
                        // The line keeps its place when empty, so the marks stay level down the list.
                        Row(
                            Modifier.height(chanceHeight).clearAndSetSemantics {},
                            Arrangement.spacedBy(2.dp),
                            Alignment.CenterVertically,
                        ) {
                            if (chance != null && chance.roundToInt() >= 10) {
                                if (wettest.night)
                                    SourceWeatherGlyph("clear-night", Modifier.size(moonSize), colors.dark)
                                WebText(
                                    "${chance.roundToInt()}%", 12f, 620,
                                    color =
                                        when (kind) {
                                            PrecipKind.SNOW -> colors.snowText
                                            PrecipKind.FREEZING_RAIN -> colors.iceText
                                            else -> colors.rainText
                                        },
                                    lineHeight = 16f,
                                    maxLines = 1,
                                    tabular = true,
                                )
                            }
                        }
                    }
                }
                val hint = @Composable {
                    CardExpansionHint(
                        expanded,
                        ink,
                        Modifier.padding(end = 6.dp).testTag("day_hint_${day.date}"),
                    )
                }
                Column(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) { expanded = !expanded }
                        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                        .testTag("day_${day.date}")
                ) {
                    if (stacked)
                        Column(
                            Modifier.fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .testTag("day_header_${day.date}")
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                name()
                                Spacer(Modifier.weight(1f))
                                rainChance()
                                hint()
                            }
                            temperature(
                                Modifier.fillMaxWidth().height(with(metrics) { 28.sp.toDp() })
                            )
                        }
                    else
                        Row(
                            Modifier.fillMaxWidth()
                                .height(rowHeight)
                                .testTag("day_header_${day.date}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            name()
                            temperature(Modifier.weight(1f).fillMaxHeight())
                            rainChance()
                            hint()
                        }
                    CardExpansion(expanded) {
                        DayDetail(
                            item,
                            chanceSentence(periods, date, nowMillis),
                            date == today,
                            units,
                            forecast.timeZone,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayDetail(
    item: DailyTemperatureForecast,
    chance: String,
    isToday: Boolean,
    units: DisplayUnits,
    zone: String,
) {
    val day = item.day
    val soft = Wx.colors.inkSoft
    Column(
        Modifier.fillMaxWidth()
            .padding(top = 4.dp, bottom = 18.dp)
            .testTag("day_detail_${day.date}"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isToday) {
            val explanation = when (item.period) {
                DailyTemperaturePeriod.REST_OF_DAY -> "Temperature outlook from this hour to midnight"
                DailyTemperaturePeriod.PARTIAL_REST_OF_DAY -> "Partial hourly outlook; some remaining temperatures are unavailable"
                DailyTemperaturePeriod.FULL_DAY -> "Full-day forecast; remaining hourly temperatures are unavailable"
            }
            WebText(explanation, 13f, color = soft)
        }
        if (item.completeHours) {
            HourlyDayRibbon(item.hours, units, zone)
            WebText("Top to bottom: temperature, cloud cover, rain or snow.", 13f, color = soft)
        }
        val whole = !isToday && item.period == DailyTemperaturePeriod.FULL_DAY
        listOf(
                chance,
                if (whole) rangeSentence(day, units) else "",
                dayHazards(day, whole),
            )
            .filter { it.isNotBlank() }
            .forEach { WebText(it, 14.5f) }
        if (!item.completeHours)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val snow = (day.snowIn ?: 0.0) >= .1
                if ((day.precipIn ?: 0.0) >= .01 || snow)
                    DayStat(
                        if (snow) "Snow" else "Rain",
                        units.precip((if (snow) day.snowIn else day.precipIn) ?: 0.0, snow),
                    )
                day.cloud?.let { DayStat("Cloud cover", "${it.roundToInt()}%") }
                day.windMph?.let { DayStat("Wind", wind(it, units)) }
                day.gustMph
                    ?.takeIf { it - (day.windMph ?: 0.0) >= 5 }
                    ?.let { DayStat("Gusts", wind(it, units)) }
            }
    }
}

@Composable
private fun DayStat(label: String, value: String) {
    Column {
        WebText(label, 13f, color = Wx.colors.inkSoft)
        WebText(value, 21f, 620)
    }
}

@Composable
private fun HourlyDayRibbon(rows: List<WeatherHour>, units: DisplayUnits, zone: String) {
    val colors = Wx.colors
    val ink = colors.ink
    val context = LocalContext.current
    val face = remember(context) { baseTypeface(context) }
    val metrics = LocalDensity.current
    val scale = metrics.fontScale.coerceAtLeast(1f)
    Canvas(
        Modifier.fillMaxWidth()
            .padding(top = 4.dp)
            .height((58 + 39 * scale).dp)
            .testTag("daily_hourly_ribbon")
            .semantics {
                contentDescription = "Hourly temperature, cloud cover, precipitation and time"
            }
    ) {
        val d = density
        val c = drawContext.canvas.nativeCanvas
        val step = (size.width + d) / rows.size
        val w = step - d
        fun paint(sizeSp: Float, weight: Int) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = textFace(face, weight, sizeSp)
                textSize = with(metrics) { sizeSp.sp.toPx() }
                color = ink.toArgb()
                textAlign = Paint.Align.CENTER
            }
        val tempPaint = paint(12f, STRONG_WEIGHT)
        val hourPaint = paint(11.5f, BODY_WEIGHT)
        val widest = rows.maxOf { hourPaint.measureText(units.hourOf(it.timeMillis, zone)) }
        val every = listOf(3, 6).firstOrNull { it * step >= widest + 4 * d } ?: 12
        // The top band and the hour line grow with the text; cloud and rain keep their height.
        val top = (5 + 21 * scale) * d
        fun fill(color: Color, x: Float, y: Float, width: Float, height: Float) =
            drawRect(color, Offset(x, y), Size(width, height))
        rows.forEachIndexed { i, r ->
            val x = i * step
            fill(groundColor(r.tempF, colors.dark), x, 0f, w, top)
            fill(ink.copy(alpha = .06f), x, top + 3 * d, w, 26 * d)
            val cloud = (r.cloud ?: 0.0).coerceIn(0.0, 100.0).toFloat() / 100 * 26 * d
            fill(ink.copy(alpha = .38f), x, top + 29 * d - cloud, w, cloud)
            fill(ink.copy(alpha = .06f), x, top + 32 * d, w, 18 * d)
            if ((r.precipIn ?: 0.0) >= .01) {
                val h = min(100.0, 20 + (r.precipIn ?: 0.0) * 400).toFloat() / 100 * 18 * d
                fill(if (r.snowy == true) colors.snow else colors.rain, x + w * .2f, top + 50 * d - h, w * .6f, h)
            }
        }
        // After every block, so none paints over a wide label. The first may hang into the page
        // margin, but not off the screen.
        fun label(text: String, center: Float, y: Float, paint: Paint, overhang: Float) =
            c.drawText(text, max(center, paint.measureText(text) / 2 - overhang), y, paint)
        for (i in rows.indices step every) {
            val r = rows[i]
            val center = i * step + w / 2
            label(degrees(r.tempF, units), center, top / 2 - (tempPaint.ascent() + tempPaint.descent()) / 2, tempPaint, 2 * d)
            label(units.hourOf(r.timeMillis, zone), center, top + 53 * d - hourPaint.fontMetrics.ascent, hourPaint, 12 * d)
        }
    }
}
