@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package zone.disinfo.wx.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import zone.disinfo.wx.data.*

/** Empty while the copy is within the repository's 15-minute refresh interval. */
internal fun ensembleSavedAge(data: EnsembleData, now: Long = System.currentTimeMillis()): String {
    if (!data.fromCache) return ""
    val minutes = ((now - data.fetchedAt).coerceAtLeast(0) / 60_000)
    if (minutes < 15) return ""
    val age = when {
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} d ago"
    }
    return "Saved $age · ${data.cycle.run}Z run, ${plumeDate(data.cycle)}" +
        if (minutes >= 6 * 60) " · older data" else ""
}

/** Runs are named by their UTC start, so their date is UTC too. */
internal fun plumeDate(cycle: EnsembleCycle) = plumeTime(cycle.epoch, "UTC", "MMM d")

internal val compactParameters =
    listOf(
        PlumeParameter.TEMPERATURE,
        PlumeParameter.PRECIPITATION,
        PlumeParameter.WIND,
        PlumeParameter.SNOW,
    )

@Composable
fun CompactPlumes(
    serverUrl: String,
    station: ForecastStation?,
    units: DisplayUnits,
    timeZone: String,
    onFullPlumes: (String) -> Unit,
    modifier: Modifier = Modifier,
    networkAvailability: NetworkAvailability = NetworkAvailability.UNKNOWN,
    refreshRevision: Int = 0,
) {
    if (station == null || !station.near) return
    var selected by rememberSaveable(station.id) { mutableStateOf(PlumeParameter.TEMPERATURE.name) }
    var userSelected by remember(station.id) { mutableStateOf(false) }
    var showSnow by remember(station.id) { mutableStateOf(false) }
    val parameter = PlumeParameter.valueOf(selected)
    val tabScroll = rememberScrollState()
    var tabViewport by remember { mutableIntStateOf(0) }
    var selectedTabBounds by remember { mutableStateOf(0 to 0) }
    LaunchedEffect(parameter, selectedTabBounds, tabViewport) {
        if (tabViewport > 0 && selectedTabBounds.second > selectedTabBounds.first) {
            val (start, end) = selectedTabBounds
            val target = when {
                start < tabScroll.value -> start
                end > tabScroll.value + tabViewport -> end - tabViewport
                else -> tabScroll.value
            }
            tabScroll.animateScrollTo(target.coerceAtLeast(0))
        }
    }
    val cycle = remember(refreshRevision) { EnsembleCycle.latest() }
    var bundle by remember(serverUrl, station.id, selected) {
        mutableStateOf(EnsembleRepository.peek(serverUrl, station.id, "refs", cycle, parameter.api)
            ?.let { PlumeBundle(it, emptyList()) })
    }
    var pending by remember(serverUrl, station.id, selected) { mutableStateOf(bundle == null) }
    var building by remember(serverUrl, station.id, selected) { mutableStateOf(false) }
    var snowRefreshRevision by remember(serverUrl, station.id) {
        mutableIntStateOf(refreshRevision)
    }
    var bundleRefreshRevision by remember(serverUrl, station.id, parameter) {
        mutableIntStateOf(refreshRevision)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, serverUrl, station.id, cycle, networkAvailability, refreshRevision) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val force = snowRefreshRevision != refreshRevision
            snowRefreshRevision = refreshRevision
            try {
                EnsembleRepository.observe(serverUrl, station.id, "refs", cycle, "Total-SNO",
                    force = force, allowPreviousCycle = true)
                    .collect { d ->
                        showSnow = (d.mean.mapNotNull { it.p90 } + d.rrfs.map { it.value })
                            .any { it >= .1 }
                        if (d.mean.any { it.value >= 1 } && !userSelected)
                            selected = PlumeParameter.SNOW.name
                    }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { /* Optional snow discovery should not hide other cached charts. */ }
        }
    }
    LaunchedEffect(lifecycle, serverUrl, station.id, parameter, cycle, networkAvailability,
        refreshRevision) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val force = bundleRefreshRevision != refreshRevision
            bundleRefreshRevision = refreshRevision
            pending = bundle == null
            val loaded = arrayOfNulls<EnsembleData>(3)
            fun publish() {
                val current = loaded[0] ?: return
                bundle = PlumeBundle(current,
                    priorPlumes(current, loaded.drop(1), parameter.total))
                pending = false
            }
            coroutineScope {
                (0..2).forEach { index ->
                    launch {
                        try {
                            EnsembleRepository.observe(serverUrl, station.id, "refs",
                                cycle.previous(index), parameter.api,
                                force = force && index == 0,
                                allowPreviousCycle = index == 0,
                                onBuilding = { if (index == 0) building = true }).collect { data ->
                                loaded[index] = data
                                publish()
                            }
                        } catch (error: CancellationException) { throw error }
                        catch (_: Exception) { /* Keep current and successful prior runs visible. */ }
                        finally { if (index == 0) pending = false }
                    }
                }
            }
        }
    }
    Column(modifier.fillMaxWidth().testTag("compact_plumes")) {
        Row(Modifier.fillMaxWidth().onSizeChanged { tabViewport = it.width }.horizontalScroll(tabScroll)) {
        PlumeSegments {
            compactParameters
                .filter { it != PlumeParameter.SNOW || showSnow }
                .forEach { spec ->
                    PlumePill(
                        spec.label,
                        parameter == spec,
                        onClick = {
                            userSelected = true
                            selected = spec.name
                        },
                        modifier = Modifier.onGloballyPositioned { coordinates ->
                            if (parameter == spec) {
                                val start = coordinates.positionInParent().x.toInt()
                                selectedTabBounds = start to (start + coordinates.size.width)
                            }
                        }.testTag("compact_tab_${spec.name}"),
                    )
                }
        }
        }
        Spacer(Modifier.height(12.dp))
        val b = bundle
        if (b == null)
            WebText(
                if (pending) { if (building) "Preparing this run…" else "Loading ensemble…" } else "Ensemble not available right now",
                13.5f,
                modifier = Modifier.heightIn(min = 36.dp),
            )
        else {
            val savedAge = ensembleSavedAge(b.current)
            if (savedAge.isNotEmpty())
                WebText(savedAge, 13f, color = Wx.colors.inkSoft,
                    modifier = Modifier.padding(bottom = 6.dp).testTag("compact_ensemble_cache_age"))
            val verdict = remember(b, parameter, units, timeZone) {
                plumeVerdict(b.current, parameter, units, timeZone)
            }
            if (verdict != null) WebText(verdict, 19f, 620, lineHeight = 24f)
            val trend = remember(b, parameter, units) { plumeTrend(b, parameter, units) }
            if (trend.isNotBlank())
                WebText(trend, 13.5f, color = Wx.colors.inkSoft, modifier = Modifier.padding(top = 2.dp))
            val mean =
                remember(b) {
                    b.current.mean.filter {
                        it.timeMillis >= System.currentTimeMillis() - 3 * ENSEMBLE_HOUR
                    }
                }
            if (mean.size < 2) WebText("Ensemble not available right now", 13.5f)
            else {
                val first = mean.first().timeMillis
                val last = mean.last().timeMillis
                var selectedCursor by
                    rememberSaveable(serverUrl, station.id, parameter.name) {
                        mutableLongStateOf(
                            snapPlumeTime(System.currentTimeMillis() + 21 * ENSEMBLE_HOUR)
                                .coerceIn(first, last)
                        )
                    }
                val cursor = selectedCursor.coerceIn(first, last)
                val data =
                    remember(b, mean) {
                        b.current.copy(
                            series =
                                mapOf(
                                    "Mean" to mean,
                                    "RRFS" to
                                        b.current.rrfs.filter {
                                            it.timeMillis >= first - ENSEMBLE_HOUR &&
                                                it.timeMillis <= last + ENSEMBLE_HOUR
                                        },
                                )
                        )
                    }
                WebText(
                    plumeTime(cursor, timeZone, "EEE") + " " + units.timeOf(cursor, timeZone),
                    15f,
                    620,
                    Modifier.padding(top = 10.dp),
                    tabular = true,
                )
                PlumeReadout(
                    plumeLines(data, parameter, b.previous, "bands", Wx.colors),
                    data,
                    parameter,
                    units,
                    cursor,
                    band = true,
                )
                EnsemblePlot(
                    data,
                    parameter,
                    units,
                    timeZone,
                    b.previous,
                    cursor,
                    { selectedCursor = it },
                    compact = true,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WebText(
                "REFS ensemble at ${station.id}" +
                    station.km?.let { ", ${plumeDistance(it, units)} away" }.orEmpty(),
                13f,
                color = Wx.colors.inkSoft,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            PlumeAction(
                "Full plumes",
                { onFullPlumes(station.id) },
                Modifier.testTag("open_full_plumes"),
            )
        }
    }
}
