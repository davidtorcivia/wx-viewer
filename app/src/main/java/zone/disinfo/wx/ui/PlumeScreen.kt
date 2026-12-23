@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package zone.disinfo.wx.ui

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.R
import zone.disinfo.wx.data.*

/** One place's ensemble charts at its nearest station, with run comparison and readouts. */
@Composable
fun PlumeScreen(
    serverUrl: String,
    place: Place,
    units: DisplayUnits = Units.IMPERIAL,
    onOpenMap: (String, Long) -> Unit = { _, _ -> },
    networkAvailability: NetworkAvailability = NetworkAvailability.UNKNOWN,
    forecastStation: ForecastStation? = null,
    timeZone: String? = null,
) {
    val context = LocalContext.current
    val preferences =
        remember(context) { context.getSharedPreferences("ensemble_view", Context.MODE_PRIVATE) }
    val saved by
        produceState<Forecast?>(null, serverUrl, place, forecastStation) {
            if (forecastStation == null)
                value = WeatherRepository(context, serverUrl).cachedForecast(place)?.forecast
        }
    val nearest = forecastStation ?: saved?.station
    val zone = timeZone ?: saved?.timeZone ?: ZoneId.systemDefault().id
    var chosen by rememberSaveable(place.id) { mutableStateOf<String?>(null) }
    val station = chosen ?: nearest?.id?.takeIf { nearest.near }
    var epoch by rememberSaveable { mutableLongStateOf(EnsembleCycle.latest().epoch) }
    val cycle = EnsembleCycle(epoch)
    var following by rememberSaveable { mutableStateOf(true) }
    var styleMode by rememberSaveable {
        mutableStateOf(preferences.getString("mode", "bands") ?: "bands")
    }
    var hiddenRuns by rememberSaveable { mutableStateOf(listOf(1, 2)) }
    var refresh by remember { mutableIntStateOf(0) }
    val data =
        remember(serverUrl, station, epoch, refresh) {
            mutableStateMapOf<PlumeParameter, PlumeBundle>().apply {
                if (station != null)
                    for (spec in PlumeParameter.entries)
                        EnsembleRepository.peek(serverUrl, station, "refs", cycle, spec.api)
                            ?.let { put(spec, PlumeBundle(it, emptyList())) }
            }
        }
    val failures =
        remember(serverUrl, station, epoch, refresh) { mutableStateMapOf<PlumeParameter, String>() }
    var loading by remember(serverUrl, station, epoch, refresh) { mutableStateOf(true) }
    var building by remember(serverUrl, station, epoch, refresh) { mutableStateOf(false) }
    var ptypes by
        remember(serverUrl, station, epoch, refresh) {
            mutableStateOf<List<PrecipTypeHour>>(emptyList())
        }
    var help by remember { mutableStateOf(false) }
    var showTools by rememberSaveable { mutableStateOf(false) }
    var minute by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(styleMode) { preferences.edit().putString("mode", styleMode).apply() }
    LaunchedEffect(life, serverUrl, station, epoch, refresh, networkAvailability) {
        if (station == null) return@LaunchedEffect
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            loading = data.isEmpty()
            coroutineScope {
                PlumeParameter.entries.forEach { spec ->
                    launch {
                        val prior = arrayOfNulls<EnsembleData>(3)
                        fun publish(current: EnsembleData) {
                            data[spec] = PlumeBundle(current,
                                priorPlumes(current, prior.toList(), spec.total))
                            loading = false
                            building = false
                            failures.remove(spec)
                        }
                        coroutineScope {
                            (1..3).forEach { age ->
                                launch {
                                    try {
                                        EnsembleRepository.observe(serverUrl, station, "refs",
                                            cycle.previous(age), spec.api).collect { item ->
                                            prior[age - 1] = item
                                            data[spec]?.current?.let(::publish)
                                        }
                                    } catch (error: CancellationException) { throw error }
                                    catch (_: Exception) { /* Prior cycles are optional. */ }
                                }
                            }
                            try {
                                EnsembleRepository.observe(serverUrl, station, "refs", cycle,
                                    spec.api, refresh > 0,
                                    allowPreviousCycle = following,
                                    awaitBuild = true,
                                    onBuilding = { building = true }).collect { current -> publish(current) }
                            } catch (error: CancellationException) { throw error }
                            catch (error: Exception) {
                                failures[spec] = error.message ?: "No data"
                            }
                        }
                    }
                }
                launch {
                    try {
                        EnsembleRepository.observePrecipitationTypes(serverUrl, station, cycle)
                            .collect { ptypes = it }
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { /* Precipitation type overlays are optional. */ }
                }
            }
            loading = false
        }
    }
    LaunchedEffect(life, serverUrl, station) {
        if (station == null) return@LaunchedEffect
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(60_000)
                minute = System.currentTimeMillis()
                if (following) {
                    val latest = EnsembleCycle.latest()
                    if (
                        latest.epoch != epoch &&
                            EnsembleRepository.optional(
                                serverUrl,
                                station,
                                "refs",
                                latest,
                                "Total-QPF",
                            ) != null
                    )
                        epoch = latest.epoch
                }
            }
        }
    }
    val sections = buildList {
        if (data[PlumeParameter.SNOW]?.current?.hasSnow() == true) add(PlumeParameter.SNOW)
        add(PlumeParameter.TEMPERATURE)
        add(PlumeParameter.PRECIPITATION)
        add(PlumeParameter.WIND)
    }
    val shownCycle = data.values.firstOrNull()?.current?.cycle ?: cycle
    fun showCycle(next: EnsembleCycle) {
        epoch = next.epoch
        following = next == EnsembleCycle.latest()
    }
    fun toggleRun(rank: Int) {
        hiddenRuns = if (rank in hiddenRuns) hiddenRuns - rank else hiddenRuns + rank
    }
    Column(Modifier.fillMaxSize().testTag("full_plumes")) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WebText(
                    "Plumes",
                    30f,
                    58f,
                    800,
                    Modifier.alignByBaseline().semantics { heading() },
                    lineHeight = 36f,
                )
                WebText("REFS", 13f, weight = 500, modifier = Modifier.alignByBaseline(), color = Wx.colors.inkSoft)
            }
            IconButton(
                onClick = {
                    showTools = !showTools
                    if (showTools) scope.launch { list.scrollToItem(0) }
                },
                modifier =
                    Modifier.size(48.dp).testTag("plume_tools").semantics { selected = showTools },
            ) {
                Icon(Icons.Outlined.Tune, "Station, run and chart options", Modifier.size(22.dp))
            }
            IconButton(
                onClick = { help = true },
                modifier = Modifier.size(48.dp).testTag("plume_help"),
            ) {
                Icon(Icons.Outlined.Info, "About plumes", Modifier.size(22.dp))
            }
        }
        LazyColumn(Modifier.fillMaxSize().testTag("plumes_scroll"), list) {
            item(key = "summary") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    if (station != null) {
                        WebText(
                            plumeSource(station, nearest, place, zone, units),
                            13f,
                            color = Wx.colors.inkSoft,
                        )
                        data.values.map { ensembleSavedAge(it.current, minute) }
                            .firstOrNull { it.isNotEmpty() }?.let { savedStatus ->
                                WebText(savedStatus, 12f, color = Wx.colors.inkSoft,
                                    modifier = Modifier.padding(top = 2.dp)
                                        .testTag("full_ensemble_cache_age"))
                            }
                    }
                    androidx.compose.animation.AnimatedVisibility(showTools) {
                        PlumeOptions(
                            cycle,
                            shownCycle,
                            ::showCycle,
                            station,
                            nearest,
                            { chosen = it.takeIf { id -> id != nearest?.id || !nearest.near } },
                            styleMode,
                            { styleMode = it },
                            hiddenRuns,
                            ::toggleRun,
                            onShare = {
                                val url =
                                    "${normalizeServerUrl(serverUrl)}/plumes?station=$station" +
                                        if (following) "" else "&run=${cycle.run}&date=${cycle.date}"
                                context.startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_SEND)
                                            .setType("text/plain")
                                            .putExtra(Intent.EXTRA_TEXT, url),
                                        "Share plumes",
                                    )
                                )
                            },
                            onReload = { refresh++ },
                        )
                    }
                    if (station != null) FullPlumeSummary(data, failures, building, units, zone)
                    else PlumeStationMissing(place, nearest, units) { chosen = it }
                }
            }
            if (station != null) {
                items(sections, key = { it.name }) { section ->
                    FullPlumeSection(
                        section,
                        data,
                        failures,
                        building,
                        station,
                        units,
                        zone,
                        styleMode,
                        hiddenRuns,
                        ::toggleRun,
                        ptypes.takeIf { section == PlumeParameter.PRECIPITATION }.orEmpty(),
                        onOpenMap,
                        serverUrl,
                    )
                }
                item(key = "source") {
                    val next = EnsembleCycle.latest(minute).previous(-1)
                    // Ready 3.6 hours after it starts, the lag EnsembleCycle.latest assumes.
                    val ready = next.epoch + 216 * 60_000L
                    WebText(
                        (if (building) "Preparing the ${cycle.run}Z run. "
                        else if (loading) "Loading the ${cycle.run}Z run. "
                        else if (data.isEmpty())
                            "No data at $station from the ${cycle.run}Z run on ${plumeDate(cycle)}. It may not be published yet. "
                        else "From the ${shownCycle.run}Z run on ${plumeDate(shownCycle)}. ") +
                            "The ${next.run}Z run is due around ${units.timeOf(ready, zone)}.",
                        12f,
                        color = Wx.colors.inkSoft,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 28.dp),
                    )
                }
            }
        }
    }
    if (help) PlumeHelp { help = false }
}

private fun plumeSource(
    station: String,
    nearest: ForecastStation?,
    place: Place,
    zone: String,
    units: DisplayUnits,
): String {
    val where =
        when {
            station != nearest?.id -> "At $station, the station you chose."
            nearest.km == null -> "At $station, the nearest station to ${place.name}."
            else -> "At $station, ${plumeDistance(nearest.km, units)} from ${place.name}."
        }
    val now = Instant.now()
    val here = ZoneId.systemDefault().rules.getOffset(now)
    return if (chartZone(zone).rules.getOffset(now) == here) where
    else "$where Times are local."
}

/** No station is close enough to speak for the place, or the forecast has not named one yet. */
@Composable
private fun PlumeStationMissing(
    place: Place,
    nearest: ForecastStation?,
    units: DisplayUnits,
    onStation: (String) -> Unit,
) {
    Column(
        Modifier.padding(vertical = 20.dp).testTag("plume_station_missing"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WebText(
            if (nearest == null) "No station for ${place.name} yet"
            else "No station near ${place.name}",
            22f,
            70f,
            750,
            lineHeight = 26f,
        )
        WebText(
            if (nearest == null)
                "The nearest one comes with the forecast. You can also enter an airport code."
            else
                "The nearest is ${nearest.id}" +
                    nearest.km?.let { ", ${plumeDistance(it, units)} away" }.orEmpty() +
                    ". Its weather may be quite different.",
            14f,
        )
        if (nearest != null) PlumeAction("Show ${nearest.id} anyway", { onStation(nearest.id) })
        PlumeStationField(onStation)
    }
}

@Composable
private fun PlumeStationField(onStation: (String) -> Unit, modifier: Modifier = Modifier) {
    var code by rememberSaveable { mutableStateOf("") }
    val valid = code.length >= 3
    val submit = { if (valid) onStation(code) }
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicTextField(
            code,
            { code = it.filter { c -> c.isLetter() && c.code < 128 }.uppercase(Locale.US).take(4) },
            singleLine = true,
            textStyle = webTextStyle(15f, weight = 650).copy(color = Wx.colors.ink),
            cursorBrush = SolidColor(Wx.colors.ink),
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Go,
                ),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            modifier =
                Modifier.weight(1f, fill = false)
                    .semantics { contentDescription = "Airport code" }
                    .testTag("plume_station"),
            decorationBox = { field ->
                Box(
                    Modifier.widthIn(min = 150.dp)
                        .heightIn(min = 48.dp)
                        .border(1.dp, Wx.colors.edge, RoundedCornerShape(50))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (code.isEmpty()) WebText("Airport code", 13f, color = Wx.colors.inkSoft)
                    field()
                }
            },
        )
        PlumeAction("Go", submit, enabled = valid)
    }
}

@Composable
private fun PlumeOption(label: String, content: @Composable FlowRowScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        WebText(label, 12f, weight = 500, color = Wx.colors.inkSoft)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
private fun PlumeOptions(
    cycle: EnsembleCycle,
    shownCycle: EnsembleCycle,
    onCycle: (EnsembleCycle) -> Unit,
    station: String?,
    nearest: ForecastStation?,
    onStation: (String) -> Unit,
    mode: String,
    onMode: (String) -> Unit,
    hiddenRuns: List<Int>,
    onRun: (Int) -> Unit,
    onShare: () -> Unit,
    onReload: () -> Unit,
) {
    val context = LocalContext.current
    val datePickerTheme =
        if (Wx.colors.dark) R.style.Theme_WxViewer_DatePicker_Dark
        else R.style.Theme_WxViewer_DatePicker_Light
    var runMenu by remember { mutableStateOf(false) }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider(color = Wx.colors.rule)
        PlumeOption("Model run, by its start in UTC") {
            PlumeAction(
                plumeDate(cycle),
                {
                    val date = LocalDate.parse(cycle.date)
                    DatePickerDialog(
                            context,
                            datePickerTheme,
                            { _, y, m, d ->
                                onCycle(
                                    EnsembleCycle.at(LocalDate.of(y, m + 1, d).toString(), cycle.run)
                                )
                            },
                            date.year,
                            date.monthValue - 1,
                            date.dayOfMonth,
                        )
                        .apply { datePicker.maxDate = System.currentTimeMillis() }
                        .show()
                },
                Modifier.testTag("plume_date"),
                Icons.Outlined.CalendarToday,
            )
            Box {
                PlumeAction(
                    "${cycle.run}Z run",
                    { runMenu = true },
                    Modifier.testTag("plume_run"),
                    Icons.Outlined.Schedule,
                )
                DropdownMenu(runMenu, { runMenu = false }) {
                    listOf("00", "06", "12", "18").forEach { run ->
                        DropdownMenuItem(
                            text = { Text("${run}Z") },
                            onClick = {
                                onCycle(EnsembleCycle.at(cycle.date, run))
                                runMenu = false
                            },
                        )
                    }
                }
            }
        }
        PlumeOption("Station") {
            if (nearest != null)
                PlumeSegments(Modifier.align(Alignment.CenterVertically)) {
                    PlumePill(
                        "Nearest: ${nearest.id}",
                        station == nearest.id,
                        { onStation(nearest.id) },
                        Modifier.testTag("plume_nearest"),
                    )
                }
            PlumeStationField(onStation, Modifier.align(Alignment.CenterVertically))
        }
        PlumeOption("Draw the ensemble as") {
            PlumeSegments {
                listOf("spaghetti" to "Lines", "bands" to "Bands", "both" to "Both").forEach {
                    (key, label) ->
                    PlumePill(
                        label,
                        mode == key,
                        { onMode(key) },
                        Modifier.testTag("chart_style_$key"),
                    )
                }
            }
        }
        PlumeOption("Compare with earlier runs") {
            (0..2).forEach { rank ->
                PlumePill(
                    "${shownCycle.previous(rank + 1).run}Z",
                    rank !in hiddenRuns,
                    { onRun(rank) },
                    Modifier.border(1.dp, Wx.colors.edge, RoundedCornerShape(50))
                        .testTag("compare_run_$rank"),
                    Role.Checkbox,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PlumeAction("Share link", onShare, icon = Icons.Outlined.Share)
            PlumeAction(
                "Reload",
                onReload,
                Modifier.testTag("reload_plumes"),
                Icons.Outlined.Refresh,
            )
        }
        HorizontalDivider(color = Wx.colors.rule)
    }
}

@Composable
private fun FullPlumeSummary(
    data: Map<PlumeParameter, PlumeBundle>,
    failures: Map<PlumeParameter, String>,
    building: Boolean,
    units: DisplayUnits,
    zone: String,
) {
    val snow = data[PlumeParameter.SNOW]?.current
    val rain = data[PlumeParameter.PRECIPITATION]?.current
    val headline = remember(snow, rain, units, zone) { plumeHeadline(snow, rain, units, zone) }
    val text = buildAnnotatedString {
        if (headline == null)
            append(
                when {
                    PlumeParameter.PRECIPITATION in failures -> "No forecast data"
                    building -> "Preparing this run…"
                    else -> "Loading the forecast…"
                }
            )
        else {
            withStyle(SpanStyle(fontFamily = webFont(62f, 800), fontWeight = FontWeight(800))) {
                append(headline.first)
            }
            append(headline.second)
        }
    }
    Text(
        text,
        style = webTextStyle(22f, 80f, 500, 27f),
        color = Wx.colors.ink,
        modifier = Modifier.padding(top = 14.dp),
    )
}

@Composable
private fun FullPlumeSection(
    section: PlumeParameter,
    data: Map<PlumeParameter, PlumeBundle>,
    failures: Map<PlumeParameter, String>,
    building: Boolean,
    station: String,
    units: DisplayUnits,
    zone: String,
    mode: String,
    hiddenRuns: List<Int>,
    onRun: (Int) -> Unit,
    ptypes: List<PrecipTypeHour>,
    onOpenMap: (String, Long) -> Unit,
    server: String,
) {
    var total by rememberSaveable(section) { mutableStateOf(true) }
    val parameter =
        when {
            total -> section
            section == PlumeParameter.SNOW -> PlumeParameter.SNOW_3H
            section == PlumeParameter.PRECIPITATION -> PlumeParameter.PRECIPITATION_3H
            else -> section
        }
    var hiddenLines by rememberSaveable(section) { mutableStateOf(emptyList<String>()) }
    val bundle = data[parameter]
    Column(
        Modifier.fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 28.dp)
            .testTag("section_${section.name}")
    ) {
        SectionHeading(
            if (total) section.label else parameter.title,
            if (parameter.total && bundle != null)
                "total since ${plumeHour(bundle.current.cycle.epoch, 0, units, zone)}"
            else parameter.unit(units),
            rule = true,
        )
        if (section.total)
            Box(Modifier.padding(top = 8.dp)) {
                PlumeSegments {
                    PlumePill("Total", total, { total = true })
                    PlumePill(
                        "3-Hour",
                        !total,
                        { total = false },
                        Modifier.testTag("three_hour_${section.name}"),
                    )
                }
            }
        if (bundle == null)
            Column(Modifier.fillMaxWidth().heightIn(min = 250.dp).padding(top = 12.dp)) {
                val failure = failures[parameter]
                WebText(
                    if (failure != null) "This chart could not be loaded."
                    else if (building) "Preparing this run…"
                    else "Loading…",
                    14f,
                )
                if (failure != null) WebText(failure, 12f, color = Wx.colors.inkSoft)
            }
        else
            FullPlumeChart(
                bundle,
                parameter,
                units,
                zone,
                PlumePlotStyle(mode, (hiddenLines + hiddenRuns.map { "run$it" }).toSet()),
                { key ->
                    if (key.startsWith("run")) onRun(key.removePrefix("run").toInt())
                    else hiddenLines = if (key in hiddenLines) hiddenLines - key else hiddenLines + key
                },
                section == PlumeParameter.SNOW && total,
                ptypes,
                station,
                onOpenMap,
                server,
            )
    }
}

@Composable
private fun FullPlumeChart(
    bundle: PlumeBundle,
    parameter: PlumeParameter,
    units: DisplayUnits,
    zone: String,
    style: PlumePlotStyle,
    onToggle: (String) -> Unit,
    featured: Boolean,
    ptypes: List<PrecipTypeHour>,
    station: String,
    onOpenMap: (String, Long) -> Unit,
    server: String,
) {
    val data = bundle.current
    var selected by remember(data, parameter, style.mode) { mutableStateOf<Long?>(null) }
    var release by remember { mutableIntStateOf(0) }
    LaunchedEffect(release) {
        if (release > 0) {
            delay(3000)
            selected = null
        }
    }
    val range = remember(data, style.mode) { plumeTimeRange(data, false, style.mode) }
    val now = System.currentTimeMillis()
    val time = selected ?: snapPlumeTime(now).coerceIn(range.first, range.second)
    val verdict = remember(data, parameter, units, zone) { plumeVerdict(data, parameter, units, zone) }
    val notes =
        remember(bundle, parameter, units, zone) {
            listOfNotNull(
                    plumePeaks(data, parameter, units, zone),
                    plumeTrend(bundle, parameter, units).takeIf { it.isNotEmpty() }?.let { "$it." },
                )
                .joinToString(" ")
        }
    if (verdict != null)
        WebText(
            verdict,
            17f,
            84f,
            650,
            Modifier.padding(top = 8.dp).testTag("plume_verdict_${parameter.api}"),
            lineHeight = 22f,
        )
    // In large text the notes and the readings fill a screen, so the chart goes above them.
    val chartFirst = LocalDensity.current.fontScale > 1.4f
    if (!chartFirst) PlumeNotes(notes)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            WebText(
                "${plumeTime(time, zone, "EEE")} ${units.timeOf(time, zone)}",
                16f,
                80f,
                700,
                Modifier.alignByBaseline(),
            )
            val hours = (abs(time - now).toDouble() / ENSEMBLE_HOUR).roundToInt()
            WebText(
                when {
                    selected == null -> "now"
                    hours == 0 -> "about now"
                    time > now -> "in $hours h"
                    else -> "$hours h ago"
                },
                13f,
                modifier = Modifier.alignByBaseline(),
                color = Wx.colors.inkSoft,
            )
        }
        PlumeAction(
            "Map",
            { onOpenMap(parameter.mapLayer, time / 1000) },
            Modifier.testTag("plume_map_${parameter.api}"),
            Icons.Outlined.Map,
        )
    }
    val readings =
        @Composable {
            PlumeReadout(
                plumeLines(data, parameter, bundle.previous, style.mode, Wx.colors),
                data,
                parameter,
                units,
                time,
                band = style.mode != "spaghetti",
                modifier = Modifier.padding(top = 4.dp),
                hidden = style.hidden,
                onToggle = onToggle,
            )
        }
    if (!chartFirst) readings()
    EnsemblePlot(
        data,
        parameter,
        units,
        zone,
        bundle.previous,
        selected,
        {
            selected = it
            release = 0
        },
        style = style,
        onRelease = { release++ },
        modifier = Modifier.padding(top = 4.dp),
        featured = featured,
    )
    if (ptypes.any { it.kind != null }) PrecipitationTypeStrip(ptypes, range, units, zone)
    if (chartFirst) {
        readings()
        PlumeNotes(notes)
    }
    PlumeSaveImage(bundle, parameter, units, zone, style, selected, featured, station, server)
}

@Composable
private fun PlumeNotes(notes: String) {
    if (notes.isNotEmpty())
        WebText(notes, 13f, color = Wx.colors.inkSoft, modifier = Modifier.padding(top = 2.dp))
}

@Composable
private fun PlumeSaveImage(
    bundle: PlumeBundle,
    parameter: PlumeParameter,
    units: DisplayUnits,
    zone: String,
    style: PlumePlotStyle,
    cursor: Long?,
    featured: Boolean,
    station: String,
    server: String,
) {
    val context = LocalContext.current
    val colors = Wx.colors
    var pending by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val save =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri
            ->
            val bitmap = pending ?: return@rememberLauncherForActivityResult
            scope.launch {
                if (uri != null)
                    failed =
                        try {
                            withContext(Dispatchers.IO) {
                                context.contentResolver.openOutputStream(uri)?.use {
                                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                                } != true
                            }
                        } catch (_: Exception) {
                            true
                        }
                bitmap.recycle()
                pending = null
            }
        }
    val cycle = bundle.current.cycle
    PlumeAction(
        "Save image",
        {
            pending?.recycle()
            pending =
                plumeImage(context, bundle, parameter, units, zone, style, cursor, featured, station, server, colors)
            save.launch("REFS_${station}_${cycle.date}_${cycle.run}Z_${parameter.api}.png")
        },
        Modifier.padding(top = 12.dp).testTag("save_${parameter.api}"),
        Icons.Outlined.FileDownload,
    )
    if (failed)
        WebText("Could not save the image", 12f, color = MaterialTheme.colorScheme.error)
}

/** The chart with its title, legend and source, drawn at twice the size of a 400dp screen. */
internal fun plumeImage(
    context: Context,
    bundle: PlumeBundle,
    parameter: PlumeParameter,
    units: DisplayUnits,
    zone: String,
    style: PlumePlotStyle,
    cursor: Long?,
    featured: Boolean,
    station: String,
    server: String,
    colors: WxColors,
): Bitmap {
    val font = ResourcesCompat.getFont(context, R.font.anybody_variable) ?: Typeface.DEFAULT
    val chartHeight = if (featured) 290f else 250f
    val bitmap = Bitmap.createBitmap(800, (chartHeight * 2).toInt() + 224, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    canvas.drawColor(colors.paper.toArgb())
    canvas.scale(2f, 2f)
    val cycle = bundle.current.cycle
    canvas.drawText(
        "${parameter.title} (${parameter.unit(units)})",
        16f,
        32f,
        chartTextPaint(font, colors.ink.toArgb(), 22f, 760, 56),
    )
    val soft = chartTextPaint(font, colors.inkSoft.toArgb(), 12f, 450)
    canvas.drawText("REFS ensemble at $station, ${cycle.run}Z run of ${plumeDate(cycle)}", 16f, 51f, soft)
    canvas.save()
    canvas.translate(0f, 60f)
    drawPlumeCanvas(
        canvas,
        400f,
        chartHeight,
        1f,
        bundle.current,
        parameter,
        units,
        zone,
        bundle.previous,
        false,
        style,
        colors,
        font,
    )(canvas, cursor)
    canvas.restore()
    var x = 16f
    val y = 60f + chartHeight + 20f
    plumeLines(bundle.current, parameter, bundle.previous, style.mode, colors)
        .filter { it.key !in style.hidden }
        .forEach { line ->
            val pen = stroke(line.color.toArgb(), line.width, line.dash)
            canvas.drawLine(x, y - 4, x + 18, y - 4, pen)
            canvas.drawText(line.label, x + 24, y, soft)
            x += 24 + soft.measureText(line.label) + 16
        }
    canvas.drawText(server.substringAfter("://").trimEnd('/'), 16f, y + 20, soft)
    return bitmap
}

/** What falls when, on the time axis of the chart above it. */
@Composable
private fun PrecipitationTypeStrip(
    hours: List<PrecipTypeHour>,
    range: Pair<Long, Long>,
    units: DisplayUnits,
    zone: String,
) {
    val colors = Wx.colors
    fun color(kind: String) =
        when (kind) {
            "snow" -> colors.snow
            "rain" -> colors.rain
            else -> colors.ice
        }
    val spells =
        remember(hours, range) {
            buildList<Triple<String, Long, Long>> {
                hours.forEachIndexed { index, hour ->
                    val kind = hour.kind ?: return@forEachIndexed
                    val end = hours.getOrNull(index + 1)?.timeMillis ?: range.second
                    val last = lastOrNull()
                    if (last != null && last.first == kind && last.third == hour.timeMillis)
                        set(lastIndex, last.copy(third = end))
                    else add(Triple(kind, hour.timeMillis, end))
                }
            }
        }
    val axis = plumeAxisWidth(plumeTextScale(LocalDensity.current.fontScale))
    Canvas(Modifier.fillMaxWidth().padding(start = axis.dp, end = 12.dp, top = 4.dp).height(8.dp)) {
        fun x(time: Long) =
            ((time - range.first).toFloat() / (range.second - range.first) * size.width)
                .coerceIn(0f, size.width)
        spells.forEach { (kind, start, end) ->
            drawRect(color(kind), Offset(x(start), 0f), Size(x(end) - x(start), size.height))
        }
    }
    val text = remember(hours, units, zone) { precipitationTypeText(hours, units, zone) }
    WebText("$text.", 13f, modifier = Modifier.padding(top = 6.dp))
    val kinds = spells.map { it.first }.distinct()
    if (kinds.size > 1)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            kinds.forEach { kind ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(12.dp, 8.dp).background(color(kind)))
                    WebText(
                        precipitationTypeName(kind).replaceFirstChar(Char::uppercase),
                        12f,
                        color = colors.inkSoft,
                    )
                }
            }
        }
}

@Composable
private fun PlumeHelp(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            WebText("Understanding Ensemble Plumes", 26f, 58f, 800, lineHeight = 30f)
        },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                        "" to
                            "An ensemble runs a forecast model several times from slightly different starting points. Where the runs stay close, the forecast is more certain. Where they fan out, several outcomes are possible.",
                        "On the charts" to
                            "The heavy line is the estimate, the middle of the ensemble. The shading is the likely range, meant to hold the real weather about 8 times in 10. The darker part is meant to hold it about half the time. The dashed line is RRFS, a single run of the same model.",
                        "Earlier runs" to
                            "Grey lines show what earlier runs said, so you can see how the forecast has moved. Rain and snow totals are counted from the same moment in every run.",
                        "Bands and lines" to
                            "Bands show the likely range. Lines show each run in the ensemble.",
                        "Reading along" to
                            "Slide along a chart to read any hour. Tap a name above it to hide or show that line.",
                        "The model" to
                            "REFS is NOAA's 3 km ensemble for the lower 48 states and Hawaii. It runs at 00, 06, 12 and 18Z (UTC), is ready about 4 hours later and looks 60 hours ahead. It replaced SREF, which ended on October 6, 2026.",
                    )
                    .forEach { (title, body) ->
                        if (title.isNotEmpty())
                            WebText(title, 14f, weight = 700, modifier = Modifier.padding(top = 8.dp))
                        WebText(body, 14f, lineHeight = 20f)
                    }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Got it") } },
    )
}
