package zone.disinfo.wx.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.*
import zone.disinfo.wx.data.*

/** Marks on the sky itself, where the paper tokens would not separate from blue or black. */
internal fun SkyPalette.precipitationMark(kind: PrecipKind): Color =
    when (kind) {
        PrecipKind.RAIN -> if (night) Color(0xff8fcbff) else Color(0xff0f4f91)
        PrecipKind.SNOW,
        PrecipKind.WET_SNOW -> if (night) Color(0xffcfc5ff) else Color(0xff5a3ea6)
        PrecipKind.SLEET,
        PrecipKind.FREEZING_RAIN -> if (night) Color(0xffff9dbe) else Color(0xff9e1b4c)
        PrecipKind.UNKNOWN -> inkSoft
    }

private const val ARC_STEP = 20 * 60_000L

/** How far a body is between rising (0) and setting (1), without caring where midnight falls. */
internal fun arcProgress(time: Long, horizon: Double, altitude: (Long) -> Double): Float {
    fun reach(direction: Int): Long {
        var t = time
        repeat(60) {
            t += direction * ARC_STEP
            if (altitude(t) < horizon) return abs(t - time)
        }
        return 60 * ARC_STEP
    }
    val since = reach(-1)
    val left = reach(1)
    return (since.toDouble() / (since + left)).toFloat()
}

/** The live scan speaks for now; a model hour speaks for any other time. */
internal fun skyConditions(
    row: WeatherHour?,
    live: RainNowcast?,
    place: Place,
    time: Long,
): SkyConditions {
    val sun = webSunAltitude(time, place.lat, place.lon)
    val sunlit = sun > DAY_SKY_ALTITUDE
    val moon = webMoonAltitude(time, place)
    val falling =
        if (live != null) {
            val event = live.activeRain(time)?.takeIf { (it.startMillis ?: live.timeMillis) <= time }
            event?.let {
                val kind =
                    it.kind ?: if (live.snow.firstOrNull() == true) PrecipKind.SNOW else PrecipKind.RAIN
                kind to (it.rateMmH ?: 1.0) / 25.4
            }
        } else
            row?.takeIf(::wetHour)?.let {
                (if (it.snowy == true) PrecipKind.SNOW else PrecipKind.RAIN) to (it.precipIn ?: .02)
            }
    return SkyConditions(
        sunAltitude = sun,
        tempF = row?.tempF,
        cloud = row?.cloud,
        precipitation = falling?.first,
        rateInPerHour = falling?.second ?: 0.0,
        windMph = row?.windMph,
        sunProgress =
            if (sunlit) arcProgress(time, DAY_SKY_ALTITUDE) { webSunAltitude(it, place.lat, place.lon) }
            else .5f,
        moonAltitude = moon,
        moonProgress =
            if (!sunlit && moon > 0) arcProgress(time, 0.0) { webMoonAltitude(it, place) } else .5f,
        moonPhase = webMoonPhase(time).phase,
    )
}

/** "Feels like 71°" and today's remaining range. Omits whatever is not known. */
private fun heroFacts(
    forecast: Forecast,
    selected: WeatherHour?,
    units: DisplayUnits,
    now: Long,
): List<String> = buildList {
    val row = selected ?: observationRow(forecast, now)
    feelsLike(row?.tempF, row?.dewpointF, row?.windMph)?.let { add("Feels like ${degrees(it, units)}") }
    if (selected != null) {
        selected.windMph?.let {
            add("Wind ${direction(selected.windFrom)} ${wind(it, units)}".replace("  ", " "))
        }
        if (wetHour(selected))
            selected.precipIn?.let { add("${units.precip(it)} an hour") }
        return@buildList
    }
    val today = dailyTemperatureForecasts(forecast, now).firstOrNull() ?: return@buildList
    if (today.period != DailyTemperaturePeriod.REST_OF_DAY || today.hours.size < 2) return@buildList
    val low = today.day.lowF ?: return@buildList
    val high = today.day.highF ?: return@buildList
    val from = degrees(low, units)
    val to = degrees(high, units)
    if (from != to) add("Rest of today $from to $to")
}

@Composable
internal fun WeatherHero(
    forecast: Forecast?,
    history: WeatherHistory?,
    live: RainNowcast?,
    loading: Boolean,
    warnings: List<OfficialAlert>,
    warningsUnavailable: Boolean,
    place: Place,
    units: DisplayUnits,
    zone: String,
    now: Long,
    rows: List<WeatherHour>,
    selectedTime: Long?,
    onSelect: (Long?) -> Unit,
    onWarnings: () -> Unit,
    onRetryWarnings: () -> Unit,
    conditions: SkyConditions,
    palette: SkyPalette,
    minHeight: Dp,
    /** What a visit hours ago would be surprised by. */
    changed: String? = null,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val selected = selectedTime?.let { weatherRowAt(forecast?.hours.orEmpty(), it) }
    val current = forecast?.let { observationRow(it, now) }
    val temp = selected?.tempF ?: current?.tempF
    val keepOut = remember(place.id) { SkyKeepOut() }
    var origin by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun Modifier.quiet(key: String) =
        onPlaced { at ->
            val root = origin?.takeIf { it.isAttached } ?: return@onPlaced
            keepOut.set(key, root.localBoundingBoxOf(at, clipBounds = false))
        }
    val groundBase = with(density) { 46.sp.toDp() } + 22.dp
    val groundHeight = groundBase + 54.dp
    Box(modifier.fillMaxWidth().heightIn(min = minHeight).onPlaced { origin = it }) {
        SkyBackdrop(
            conditions,
            palette,
            keepOut,
            Modifier.matchParentSize(),
            horizonInset = with(density) { groundBase.toPx() },
        )
        Column(Modifier.fillMaxWidth().padding(bottom = groundHeight + 20.dp)) {
            if (warnings.isNotEmpty()) WarningRibbon(warnings, zone, units, now, onWarnings)
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                val label =
                    if (selected != null) {
                        val day =
                            if (weatherDate(selected.timeMillis, zone) == weatherDate(now, zone)) "Today"
                            else clock(selected.timeMillis, zone, "EEE")
                        "$day ${units.hourText(selected.timeMillis, zone)} · forecast"
                    } else
                        forecast?.observation?.takeIf { it.tempF != null }?.let {
                            "Now · observed ${units.timeOf(it.timeMillis, zone)} " +
                                "${clock(it.timeMillis, zone, "z")}" +
                                "${observationAge(it.timeMillis, now)} · ${place.name}"
                        } ?: if (temp != null) "Now · forecast · ${place.name}" else "Now · ${place.name}"
                WebText(label, 14.5f, weight = 460, modifier = Modifier.quiet("label"), color = palette.ink)
                HeroNumeral(degrees(temp, units), palette.ink, minHeight, Modifier.quiet("numeral"))
                val story =
                    if (selected != null)
                        HeroStory(
                            weatherCondition(
                                    selected,
                                    webSunAltitude(selected.timeMillis, place.lat, place.lon) < -.8,
                                )
                                .let { if (it.isBlank()) "" else "$it." },
                            "",
                        )
                    else
                        remember(forecast, live, place, units, now) {
                            heroStory(forecast, live, place, units, now)
                        }
                            .let {
                                if (it.lead.isBlank() && forecast == null && !loading)
                                    HeroStory("Forecast unavailable.", "Try again in a moment.")
                                else it
                            }
                if (story.lead.isNotBlank()) HeroLead(story.lead, palette.ink, Modifier.quiet("lead"))
                if (forecast != null)
                    HeroFacts(
                        remember(forecast, selected, units, now) {
                            heroFacts(forecast, selected, units, now)
                        },
                        palette,
                        Modifier.quiet("facts"),
                    )
                if (story.rest.isNotBlank())
                    WebText(
                        story.rest,
                        17f,
                        460,
                        Modifier.padding(top = 8.dp).quiet("rest"),
                        palette.ink,
                        lineHeight = 24f,
                    )
                if (forecast != null && selected == null) {
                    lightningLine(live?.lightning, units, now)?.let {
                        LightningNotice(it, palette, Modifier.padding(top = 14.dp).quiet("lightning"))
                    }
                    if (live?.rain != null)
                        LiveRainMinutes(
                            live,
                            zone,
                            Modifier.fillMaxWidth().padding(top = 14.dp).quiet("rain"),
                            units,
                            nowMillis = now,
                            ink = palette.ink,
                            markColor = palette::precipitationMark,
                        )
                    StormFigures(
                        // The lead already says when it starts.
                        remember(forecast, units, now) {
                            stormFacts(forecast.storm, PlaceClock(zone, now, units)).filter {
                                it.label != "Starts"
                            }
                        },
                        palette,
                        Modifier.quiet("storm"),
                    )
                    val insights =
                        remember(forecast, history, place, units, now, changed) {
                            (listOfNotNull(changed?.let { HeroInsight(it) }) +
                                    heroInsights(forecast, history, place, units, now))
                                .take(2)
                        }
                    if (insights.isNotEmpty())
                        Column(
                            Modifier.padding(top = 14.dp).quiet("insights"),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            insights.forEach { insight ->
                                WebText(
                                    insight.text,
                                    15.5f,
                                    520,
                                    Modifier.semantics {
                                        insight.detail?.let { contentDescription = "${insight.text}. $it" }
                                    },
                                    palette.inkSoft,
                                    lineHeight = 21f,
                                )
                            }
                        }
                }
                if (warningsUnavailable)
                    WebText(
                        "Official warnings unavailable · Retry",
                        14.5f,
                        600,
                        Modifier.clickable(role = Role.Button, onClick = onRetryWarnings)
                            .heightIn(min = 48.dp)
                            .wrapContentHeight()
                            .testTag("retry_warnings")
                            .quiet("unchecked"),
                        palette.ink,
                    )
            }
        }
        if (rows.isNotEmpty())
            HourGround(
                rows,
                selectedTime,
                onSelect,
                place,
                units,
                zone,
                palette,
                groundBase,
                groundHeight,
                Modifier.align(Alignment.BottomCenter),
            )
    }
}

/**
 * Sized in pixels, not sp: it fills the width at any font setting, and Android's nonlinear scaling
 * would otherwise grow the tracking faster than the digits and fuse them.
 */
@Composable
private fun HeroNumeral(text: String, color: Color, screen: Dp, modifier: Modifier = Modifier) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val limit = minOf(260.dp, screen * .40f)
        val size =
            remember(text, maxWidth, limit, density) {
                with(density) {
                    val natural = numeralStyle(limit.toPx().toSp())
                    val width = measurer.measure(text, natural, softWrap = false, maxLines = 1).size.width
                    (limit.toPx() * (maxWidth.toPx() / width.coerceAtLeast(1)).coerceAtMost(1f)).toSp()
                }
            }
        // Figures are .70 em tall, plus a little where round ones overshoot. The font's own line
        // metrics put them in the middle of their line.
        val line = with(density) { (size.toPx() * .73f).toDp() }
        val context = LocalContext.current
        // The paper beside a figure grows with it and would set the numeral in from the words below.
        val inset =
            remember(text, size, density) {
                val ink = android.graphics.Rect()
                val paint = android.graphics.Paint()
                paint.typeface = textFace(baseTypeface(context), NUMERAL_WEIGHT, NUMERAL_CUT)
                paint.textSize = 1000f
                paint.getTextBounds(text, 0, text.length, ink)
                with(density) { (size.toPx() * ink.left.coerceAtLeast(0) / 1000).toDp() }
            }
        Text(
            text,
            modifier
                .padding(top = 8.dp)
                .offset(x = -inset)
                // Named here, so that readers and tests see the figures' own box, not the line's.
                .testTag("hero_temperature")
                // Trims the empty ascent and descent around figures, which have neither.
                .height(line)
                .wrapContentHeight(Alignment.CenterVertically, unbounded = true),
            color = color,
            style = numeralStyle(size),
            maxLines = 1,
            softWrap = false,
        )
    }
}

private const val NUMERAL_WEIGHT = 600

/** The design size drawn for the largest display. */
private const val NUMERAL_CUT = 72f

private fun numeralStyle(size: androidx.compose.ui.unit.TextUnit) =
    webTextStyle(NUMERAL_CUT, NUMERAL_WEIGHT).copy(fontSize = size, lineHeight = .92.em, letterSpacing = (-.02).em)

/**
 * Already several times body size, so it follows the font setting only part of the way: at 2x it
 * would otherwise break "Thunderstorms" across two lines.
 */
@Composable
private fun HeroLead(text: String, color: Color, modifier: Modifier) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style =
            remember(text, maxWidth, density) {
                val base = if (text.length > 44) 26.dp else 31.dp
                val full = density.fontScale.coerceIn(.85f, 1.35f)
                fun at(growth: Float) = leadStyle(with(density) { (base * growth).toSp() })
                // A little less growth is worth it where it saves a third line.
                listOf(full, minOf(full, 1.25f), minOf(full, 1.15f)).map(::at).firstOrNull {
                    measurer.measure(text, it, constraints = Constraints(maxWidth = constraints.maxWidth)).lineCount <= 2
                } ?: at(full)
            }
        Text(text, modifier.padding(top = 12.dp), color = color, style = style)
    }
}

private fun leadStyle(size: androidx.compose.ui.unit.TextUnit) =
    webTextStyle(31f, TITLE_WEIGHT).copy(
        fontSize = size,
        lineHeight = 1.13.em,
        letterSpacing = (-.012).em,
        // Even lines, so a sentence never leaves "min." alone on the second one.
        lineBreak = LineBreak.Heading,
    )

/** The storm's own numbers, two to a row on a phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StormFigures(facts: List<StormFact>, palette: SkyPalette, modifier: Modifier) {
    if (facts.isEmpty()) return
    FlowRow(
        modifier.fillMaxWidth().padding(top = 16.dp).testTag("storm"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.5f) 1 else 2,
    ) {
        facts.forEach { fact ->
            Column(
                Modifier.weight(1f)
                    .drawBehind {
                        drawRect(palette.ink, size = Size(size.width, 1.dp.toPx()))
                    }
                    .padding(top = 6.dp)
                    .semantics(mergeDescendants = true) {}
            ) {
                WebText(fact.label, 13.5f, 520, color = palette.inkSoft, lineHeight = 17f)
                WebText(fact.value, 20f, 620, color = palette.ink, lineHeight = 26f)
                fact.detail?.let { WebText(it, 13.5f, 460, color = palette.inkSoft, lineHeight = 17f) }
            }
        }
        // Keeps a last odd figure at half width.
        if (facts.size % 2 == 1) Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun LightningNotice(line: LightningLine, palette: SkyPalette, modifier: Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(palette.ink)
            .padding(horizontal = 12.dp, vertical = 9.dp)
            .testTag("lightning")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val on = if (palette.night) Color(0xff141312) else Color(0xfff7f3ea)
        Spacer(
            Modifier.size(14.dp, 22.dp).drawBehind {
                val w = size.width
                val h = size.height
                drawPath(
                    Path().apply {
                        moveTo(w * .62f, 0f)
                        lineTo(0f, h * .56f)
                        lineTo(w * .44f, h * .56f)
                        lineTo(w * .34f, h)
                        lineTo(w, h * .4f)
                        lineTo(w * .54f, h * .4f)
                        close()
                    },
                    if (palette.night) Color(0xffb06a00) else Color(0xffffc53d),
                )
            }
        )
        Column {
            WebText(line.title, 16f, 620, color = on, lineHeight = 21f)
            if (line.detail.isNotBlank())
                WebText(
                    line.detail.replaceFirstChar { it.uppercase() },
                    13.5f,
                    460,
                    color = on,
                    lineHeight = 17f,
                )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroFacts(facts: List<String>, palette: SkyPalette, modifier: Modifier) {
    if (facts.isEmpty()) return
    FlowRow(
        modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        facts.forEach { WebText(it, 17f, 600, color = palette.ink, lineHeight = 23f, maxLines = 2) }
    }
}

private val HourTempStyle = webTextStyle(18f, 620, 23f)
private val HourStyle = webTextStyle(12.5f, 520, 16f)

/** The land under the sky: its ridge and its color are the next 24 hours of temperature. */
@Composable
private fun HourGround(
    rows: List<WeatherHour>,
    selectedTime: Long?,
    onSelect: (Long?) -> Unit,
    place: Place,
    units: DisplayUnits,
    zone: String,
    palette: SkyPalette,
    base: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val hours = rows.take(24)
    val cells = hours.filterIndexed { index, _ -> index % 2 == 0 }
    val labels =
        remember(cells, units, zone) {
            cells.mapIndexed { i, row -> if (i == 0) "Now" else units.hourOf(row.timeMillis, zone) }
        }
    val metrics = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val cell =
        remember(cells, labels, units, metrics) {
            val widest =
                maxOf(
                    cells.maxOfOrNull {
                        measurer.measure(degrees(it.tempF, units), HourTempStyle).size.width
                    } ?: 0,
                    labels.maxOfOrNull { measurer.measure(it, HourStyle).size.width } ?: 0,
                )
            maxOf(48.dp, with(metrics) { widest.toDp() } + 10.dp)
        }
    val lead = 10.dp
    val known = hours.mapNotNull { it.tempF }
    // Ten degrees at least, so an even night reads as flat land and not as mountains.
    val low = known.minOrNull() ?: 0.0
    val high = known.maxOrNull() ?: 0.0
    val middle = (low + high) / 2
    val span = max(high - low, 10.0)
    val colors = remember(hours, palette.night) { hours.map { groundColor(it.tempF, palette.night) } }
    val selectedInk = if (palette.night) Color(0xff141312) else Color(0xfff7f3ea)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val screen = maxWidth
        Row(
            Modifier.horizontalScroll(rememberScrollState())
                .widthIn(min = screen)
                .heightIn(min = height)
                .drawBehind {
                    val step = cell.toPx() / 2
                    val first = lead.toPx() + step / 2
                    val relief = height.toPx() - base.toPx() - 6.dp.toPx()
                    val floor = size.height - base.toPx()
                    fun y(temp: Double?) =
                        floor - relief * (((temp ?: middle) - middle) / span + .5).toFloat()
                    fun x(i: Int) = first + i * step
                    val ridge = Path()
                    ridge.moveTo(0f, y(hours.first().tempF))
                    hours.forEachIndexed { i, row ->
                        // Midpoint curves pass near each hour and never overshoot a neighbor.
                        val here = Offset(x(i), y(row.tempF))
                        val next = hours.getOrNull(i + 1)?.let { Offset(x(i + 1), y(it.tempF)) }
                        if (i == 0) ridge.lineTo(here.x, here.y)
                        if (next != null) {
                            val mid = (here.x + next.x) / 2
                            ridge.cubicTo(mid, here.y, mid, next.y, next.x, next.y)
                        }
                    }
                    ridge.lineTo(size.width, y(hours.last().tempF))
                    val land =
                        Path().apply {
                            addPath(ridge)
                            lineTo(size.width, size.height)
                            lineTo(0f, size.height)
                            close()
                        }
                    hours.forEachIndexed { i, row ->
                        if (!wetHour(row)) return@forEachIndexed
                        val kind = if (row.snowy == true) PrecipKind.SNOW else PrecipKind.RAIN
                        val amount = sqrt(((row.precipIn ?: .01) / .3).coerceIn(.03, 1.0)).toFloat()
                        val tall = (5 + 17 * amount).dp.toPx()
                        drawRect(
                            palette.precipitationMark(kind),
                            Offset(x(i) - step / 2 + 1.dp.toPx(), y(row.tempF) - tall - 3.dp.toPx()),
                            Size(step - 2.dp.toPx(), tall),
                        )
                    }
                    drawPath(
                        land,
                        if (colors.size < 2) SolidColor(colors.first())
                        else
                            Brush.horizontalGradient(
                                colors,
                                startX = x(0),
                                endX = x(colors.lastIndex),
                            ),
                    )
                    val active = cells.indexOfFirst { selectedTime.within(it) }
                    if (active >= 0)
                        clipPath(land) {
                            drawRect(
                                palette.ink,
                                Offset(lead.toPx() + active * cell.toPx(), 0f),
                                Size(cell.toPx(), size.height),
                            )
                        }
                    drawPath(ridge, palette.ink, style = Stroke(1.5f.dp.toPx()))
                }
                .padding(horizontal = lead)
        ) {
            cells.forEachIndexed { index, row ->
                val active = selectedTime.within(row)
                val color = if (active) selectedInk else palette.ink
                Column(
                    Modifier.width(cell)
                        .height(height)
                        .clickable(role = Role.Button) {
                            val time = if (index == 0) null else row.timeMillis
                            onSelect(if (selectedTime == time) null else time)
                        }
                        .semantics(mergeDescendants = true) {
                            this.selected = active
                            val falling =
                                if (!wetHour(row)) "" else if (row.snowy == true) ", snow" else ", rain"
                            contentDescription =
                                "${units.hourText(row.timeMillis, zone)}, " +
                                    "${degrees(row.tempF, units)}$falling"
                        }
                        .testTag("hour_strip_$index")
                        .padding(start = 6.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    WebText(degrees(row.tempF, units), 18f, 620, color = color, lineHeight = 23f, maxLines = 1)
                    WebText(
                        labels[index],
                        12.5f,
                        520,
                        color = color,
                        lineHeight = 16f,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun Long?.within(row: WeatherHour): Boolean =
    this != null && this >= row.timeMillis && this < row.timeMillis + WX_HOUR
