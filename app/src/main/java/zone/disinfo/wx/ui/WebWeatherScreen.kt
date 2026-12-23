package zone.disinfo.wx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.WxState
import zone.disinfo.wx.data.*
import zone.disinfo.wx.ui.land.landForecast
import zone.disinfo.wx.ui.land.rememberWeatherTime

/** What the app bar needs to continue the hero's sky. Null once the page has scrolled past it. */
@Immutable internal data class HeroSky(val color: Color, val ink: Color, val night: Boolean)

/** The rest of the hero is land. */
private const val SKY_SHARE = .8f

private fun SkyPalette.at(fraction: Float): Color {
    val position = fraction.coerceIn(0f, 1f) * (stops.size - 1)
    val index = position.toInt().coerceAtMost(stops.size - 2)
    return lerp(stops[index], stops[index + 1], position - index)
}

private fun chartSpread(hour: WeatherHour): ChartEnsemblePoint? {
    val spread = hour.tempSpread ?: return null
    return ChartEnsemblePoint(
        hour.timeMillis,
        hour.tempF ?: return null,
        spread.p10,
        spread.p25,
        spread.p75,
        spread.p90,
    )
}

/**
 * The mobile overview's content order and geometry, with Android navigation outside this surface.
 */
@Composable
internal fun WebWeatherScreen(
    state: WxState,
    onRefresh: () -> Unit,
    onOpenRadar: () -> Unit,
    onFullPlumes: (String) -> Unit,
    onSky: (HeroSky?) -> Unit = {},
    /** Set when another page asks for the warnings' full text; [onWarningsShown] answers it. */
    showWarnings: Boolean = false,
    onWarningsShown: () -> Unit = {},
) {
    val place = state.place ?: return
    val forecast = state.forecast
    val units = state.settings.displayUnits
    val clockMinute by
        produceState(System.currentTimeMillis() / 60_000L, place.id) {
            while (true) {
                val time = System.currentTimeMillis()
                value = time / 60_000L
                kotlinx.coroutines.delay(60_000L - time % 60_000L)
            }
        }
    // Shared cursors must not move "now" and invalidate every chart during a scrub.
    // Refresh the snapshot with live data and at each minute boundary instead.
    val now =
        remember(clockMinute, forecast, state.history, state.rainNowcast) {
            System.currentTimeMillis()
        }
    val zone = forecast?.timeZone ?: "UTC"
    val rows =
        remember(forecast, now / WX_HOUR) {
            forecast?.hours?.filter { it.timeMillis + WX_HOUR > now }?.take(49).orEmpty()
        }
    val landRows =
        remember(rows, state.rainNowcast, now) {
            underRadar(rows, state.rainNowcast?.takeIf { it.isFresh(now) }, forecast?.storm, now)
        }
    // By the quarter hour: some zones have their midnight there. Without the station's readings:
    // this page looks its chosen hour up in the forecast, so an hour that is over must mean now.
    val land = remember(forecast, now / (WX_HOUR / 4)) { landForecast(forecast, null, now) }
    val weatherTime = rememberWeatherTime(place.id)
    val selectedTime = weatherTime.moment(land, now)
    LaunchedEffect(land, selectedTime) {
        weatherTime.forgetIfOver(land, now, readingsPending = false)
    }
    var openDetail by rememberSaveable(place.id) { mutableStateOf<String?>(null) }
    // The forecast's own ranges are calibrated and for this exact spot. The nearest airport's
    // ensemble stands in only where the server sends none.
    val hourSpread = remember(forecast) { forecast?.hours.orEmpty().mapNotNull(::chartSpread) }
    var stationEnsemble by
        remember(state.settings.serverUrl, forecast?.station) {
            mutableStateOf<List<ChartEnsemblePoint>>(emptyList())
        }
    val ensemble = hourSpread.ifEmpty { stationEnsemble }
    val listState = rememberLazyListState()
    var ensembleRefreshRevision by
        remember(state.settings.serverUrl, forecast?.station?.id) {
            mutableIntStateOf(state.refreshRevision)
        }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(
        lifecycle,
        state.settings.serverUrl,
        forecast?.station,
        hourSpread.isEmpty(),
        state.networkAvailability,
        state.refreshRevision,
    ) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val station = forecast?.station
            if (
                hourSpread.isNotEmpty() ||
                    station == null ||
                    (station.km ?: Double.POSITIVE_INFINITY) > 40
            ) {
                stationEnsemble = emptyList()
                return@repeatOnLifecycle
            }
            // A manual revision bypasses the freshness interval once. Resuming the same
            // screen should go back to the normal cache policy, including after a failure.
            val force = ensembleRefreshRevision != state.refreshRevision
            ensembleRefreshRevision = state.refreshRevision
            try {
                EnsembleRepository.observe(
                        state.settings.serverUrl,
                        station.id,
                        "refs",
                        EnsembleCycle.latest(),
                        "3hrly-TMP",
                        force = force,
                    )
                    .collect {
                        stationEnsemble = it.chartPoints()
                    }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                /* Preserve a cached overlay when a refresh cannot connect. */
            }
        }
    }
    val clearSelection by
        rememberUpdatedState<() -> Unit>({
            weatherTime.followNow()
            openDetail = null
        })
    BackHandler(selectedTime != null || openDetail != null) {
        weatherTime.followNow()
        openDetail = null
    }
    val clock = remember(zone, now, units) { PlaceClock(zone, now, units) }
    val context = LocalContext.current
    val changed by
        produceState<String?>(null, place, forecast, units, state.cached) {
            val latest = forecast ?: return@produceState
            value =
                withContext(Dispatchers.IO) {
                    val store = SeenForecasts(context)
                    val seen = store.read(place)
                    // A saved copy is only on screen until the fresh one arrives.
                    if (!state.cached && !latest.dailyBuilding)
                        store.write(place, rememberVisit(seen, latest, System.currentTimeMillis()))
                    changeSince(seen, latest, PlaceClock(zone, System.currentTimeMillis(), units))
                }
        }
    val air by
        produceState<AirReport?>(null, place, state.settings.serverUrl, state.refreshRevision, state.networkAvailability) {
            try {
                value = AirRepository.report(state.settings.serverUrl, place)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                /* Older servers have no air report, and the page is whole without one. */
            }
        }
    val odds = remember(forecast, clock) { oddsBlocks(forecast?.odds, clock) }
    val hazards = remember(forecast, clock) { forecast?.let { hazardGroups(it, clock) }.orEmpty() }
    val dark = Wx.colors.dark
    val live = state.rainNowcast?.takeIf { it.isFresh(now) }
    val conditions =
        remember(forecast, live, place, selectedTime, now) {
            val hour = selectedTime?.let { weatherRowAt(forecast?.hours.orEmpty(), it) }
            if (hour != null) skyConditions(hour, null, place, hour.timeMillis)
            else skyConditions(forecast?.let { observationRow(it, now) }, live, place, now)
        }
    val palette = remember(conditions, dark) { skyPalette(conditions, dark) }
    val reportSky by rememberUpdatedState(onSky)
    LaunchedEffect(palette, listState) {
        // The bar above continues the sky while the sky is what scrolls beneath it.
        snapshotFlow {
                val info = listState.layoutInfo
                val top = info.visibleItemsInfo.firstOrNull()
                when (top?.key) {
                    null,
                    "saved_status" -> 0f
                    "hero" -> (-top.offset.toFloat() / (top.size * SKY_SHARE)).takeIf { it < 1f }
                    else -> null
                }
            }
            .collect { fraction ->
                reportSky(fraction?.let { HeroSky(palette.at(it), palette.ink, palette.night) })
            }
    }
    DisposableEffect(Unit) { onDispose { reportSky(null) } }
    val scope = rememberCoroutineScope()
    val showSavedStatus =
        state.error != null ||
            state.cached && forecast != null && now - forecast.fetchedAt > 15 * 60_000
    var previouslyShowingSavedStatus by remember(place.id) { mutableStateOf(showSavedStatus) }
    LaunchedEffect(place.id, showSavedStatus) {
        if (showSavedStatus && !previouslyShowingSavedStatus) {
            // LazyColumn preserves the hero's key when a status row is prepended. At the
            // top, reveal the new error/retry row instead of leaving it just off-screen.
            // Do not pull someone away from a chart they scrolled to during the request.
            val firstVisible = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            if (firstVisible?.key == "hero" && listState.firstVisibleItemScrollOffset == 0) {
                listState.scrollToItem(0)
            }
        }
        previouslyShowingSavedStatus = showSavedStatus
    }
    val warningsIndex = if (showSavedStatus) 2 else 1
    LaunchedEffect(showWarnings) {
        if (!showWarnings) return@LaunchedEffect
        if (state.warnings.isNotEmpty()) listState.scrollToItem(warningsIndex)
        onWarningsShown()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Leaves the next section showing, so the page visibly continues.
        val heroMinimum = maxHeight * .86f
        WeatherRefreshBox(
            isRefreshing = state.refreshing,
            placeName = place.name,
            listState = listState,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                modifier =
                    Modifier.fillMaxSize()
                        .testTag("weather_overview")
                        .semantics {
                            customActions =
                                if (state.refreshing) emptyList()
                                else
                                    listOf(
                                        CustomAccessibilityAction("Refresh weather for ${place.name}") {
                                            onRefresh()
                                            true
                                        }
                                    )
                            stateDescription =
                                if (state.rainNowcast?.isFresh(now) == true)
                                    "Live precipitation available"
                                else if (state.rainStatus != null) "Live precipitation unavailable"
                                else "Live precipitation loading"
                        }
                        .pointerInput(place.id) {
                            awaitEachGesture {
                                val down =
                                    awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Final,
                                    )
                                var moved = false
                                var consumed = down.isConsumed
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Final)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change != null) {
                                        if (
                                            (change.position - down.position).getDistance() >
                                                6.dp.toPx()
                                        )
                                            moved = true
                                        consumed = consumed || change.isConsumed
                                    }
                                } while (event.changes.any { it.pressed })
                                if (!moved && !consumed) clearSelection()
                            }
                        },
            ) {
                if (showSavedStatus)
                    item(key = "saved_status", contentType = "status") {
                        Row(
                            Modifier.fillMaxWidth()
                                .background(palette.zenith)
                                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val status =
                                if (state.cached && forecast != null) {
                                    val minutes = ((now - forecast.fetchedAt).coerceAtLeast(0) / 60_000)
                                    val age =
                                        when {
                                            minutes < 1 -> "just now"
                                            minutes < 60 -> "${minutes}m ago"
                                            minutes < 24 * 60 -> "${minutes / 60}h ago"
                                            else -> "${minutes / (24 * 60)}d ago"
                                        }
                                    val phase =
                                        when {
                                            state.loading -> "updating"
                                            state.networkAvailability == NetworkAvailability.OFFLINE ->
                                                "offline"
                                            state.error != null -> "update unavailable"
                                            else -> null
                                        }
                                    "Saved $age" + (phase?.let { " · $it" } ?: "")
                                } else state.error ?: "Weather unavailable"
                            WebText(
                                status,
                                13.5f,
                                weight = 460,
                                modifier = Modifier.weight(1f),
                                color = palette.ink,
                            )
                            TextButton(onClick = onRefresh, enabled = !state.refreshing) {
                                WebText("Retry", 14.5f, weight = 620, color = palette.ink)
                            }
                        }
                    }
                item(key = "hero", contentType = "hero") {
                    WeatherHero(
                        forecast,
                        state.history,
                        live,
                        state.loading,
                        state.warnings,
                        state.warningsUnavailable && state.warnings.isEmpty(),
                        place,
                        units,
                        zone,
                        now,
                        landRows,
                        selectedTime,
                        {
                            weatherTime.pick(it)
                            openDetail = null
                        },
                        onWarnings = {
                            scope.launch {
                                listState.animateScrollToItem(warningsIndex)
                            }
                        },
                        onRetryWarnings = onRefresh,
                        conditions = conditions,
                        palette = palette,
                        minHeight = heroMinimum,
                        changed = changed,
                    )
                }
                if (state.warnings.isNotEmpty())
                    item(key = "warnings", contentType = "warnings") {
                        Column(
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.warnings.sortedBy(::severityRank).forEach { warning ->
                                WarningCard(warning, zone, units, now)
                            }
                        }
                    }
                if (forecast != null) {
                    val expected = forecast.odds
                    if (expected != null && odds.isNotEmpty())
                        item(key = "odds", contentType = "odds") {
                            OddsSection(
                                expected,
                                odds,
                                clock,
                                Modifier.padding(horizontal = 16.dp).padding(top = 32.dp),
                            )
                        }
                    if (hazards.isNotEmpty())
                        item(key = "hazards", contentType = "hazards") {
                            HazardSection(hazards, Modifier.padding(horizontal = 16.dp).padding(top = 32.dp))
                        }
                    if (rows.size >= 2)
                        item(key = "hourly", contentType = "hourly") {
                        Column(Modifier.padding(horizontal = 16.dp).padding(top = 40.dp)) {
                            SectionHeading("Hour by hour", rule = true)
                            WebHourlyChart(
                                    rows,
                                    selectedTime,
                                    {
                                        weatherTime.pick(it)
                                        openDetail = null
                                    },
                                    units,
                                    zone,
                                    ensemble,
                                    Modifier.padding(top = 12.dp),
                                    nowMillis = now,
                                    place = place,
                                )
                        }
                        }
                    if (forecast.days.isNotEmpty())
                        item(key = "daily", contentType = "daily") {
                        Column(Modifier.padding(horizontal = 16.dp).padding(top = 40.dp)) {
                            SectionHeading("Next days", rule = true)
                            WebDailyForecast(
                                    forecast,
                                    units,
                                    Modifier.padding(top = 4.dp),
                                    now,
                                )
                        }
                        }
                    item(key = "conditions", contentType = "conditions") {
                        Column(Modifier.padding(horizontal = 16.dp).padding(top = 40.dp)) {
                            SectionHeading("Right now", rule = true)
                            WebConditionCells(
                                forecast,
                                place,
                                units,
                                selectedTime,
                                ensemble,
                                openDetail,
                                { openDetail = it },
                                Modifier.padding(top = 12.dp),
                                now,
                            )
                            air?.let {
                                AirCells(
                                    it,
                                    weatherDate(now, zone).toString(),
                                    units,
                                    Modifier.padding(top = 24.dp),
                                )
                            }
                        }
                    }
                    item(key = "spiral", contentType = "spiral") {
                        Column(Modifier.padding(horizontal = 16.dp).padding(top = 40.dp)) {
                            SectionHeading("Yesterday to tomorrow", rule = true)
                            WebTemperatureSpiral(
                                state.history?.hours.orEmpty(),
                                forecast.hours,
                                forecast.observation,
                                place,
                                selectedTime,
                                {
                                    weatherTime.pick(it)
                                    openDetail = null
                                },
                                units,
                                zone,
                                Modifier.fillMaxWidth().padding(top = 12.dp),
                                nowMillis = now,
                            )
                        }
                    }
                    item(key = "radar_plumes", contentType = "radar_plumes") {
                        Column(Modifier.padding(horizontal = 16.dp).padding(top = 40.dp)) {
                            SectionHeading("Nearby radar", rule = true)
                            CompactRadarPanel(
                                state.settings.serverUrl,
                                place,
                                onOpenRadar,
                                Modifier.padding(top = 12.dp),
                                timeZone = zone,
                                displayUnits = units,
                            )
                            // Drawn only where a station is close enough to speak for the place.
                            if (forecast.station?.near == true)
                                SectionHeading(
                                    "Range of forecasts",
                                    modifier = Modifier.padding(top = 40.dp, bottom = 12.dp),
                                    rule = true,
                                )
                            CompactPlumes(
                                state.settings.serverUrl,
                                forecast.station,
                                units,
                                zone,
                                { station ->
                                    weatherTime.followNow()
                                    openDetail = null
                                    onFullPlumes(station)
                                },
                                networkAvailability = state.networkAvailability,
                                refreshRevision = state.refreshRevision,
                            )
                        }
                    }
                    item(key = "sources", contentType = "sources") {
                        val sources = buildList {
                            forecast.observation?.let {
                                add("Observed ${units.timeOf(it.timeMillis,zone)}, NOAA RTMA · 2.5 km analysis")
                            }
                            forecast.sourceRun?.let { add("Hours: RRFS ${it.takeLast(2)}Z") }
                            forecast.station?.let { add("Ensemble: REFS at ${it.id}") }
                            forecast.dailySourceRun?.let { add("Days: NBM ${it.takeLast(2)}Z") }
                        }
                            .joinToString(" · ")
                        Column(
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            WebText(sources, 13f, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = onOpenRadar, contentPadding = PaddingValues(horizontal = 14.dp)) {
                                WebText("Radar map", 13.5f, weight = 600)
                            }
                        }
                    }
                }
            }
        }
    }
}

