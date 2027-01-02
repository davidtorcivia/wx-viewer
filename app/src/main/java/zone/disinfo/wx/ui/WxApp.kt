package zone.disinfo.wx.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import zone.disinfo.wx.BuildConfig
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.data.*
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.location.LocationAccess
import zone.disinfo.wx.map.screen.MapDoors
import zone.disinfo.wx.map.screen.MapFrame
import zone.disinfo.wx.map.screen.MapSearchState
import zone.disinfo.wx.map.screen.PaintedMapScreen
import zone.disinfo.wx.map.screen.Survey
import zone.disinfo.wx.ui.city.CityWeatherScreen
import zone.disinfo.wx.ui.city.PageDoors
import zone.disinfo.wx.ui.city.PageLie
import zone.disinfo.wx.ui.city.PageNotice
import zone.disinfo.wx.ui.city.footSign
import zone.disinfo.wx.ui.city.WarningTexts
import zone.disinfo.wx.ui.rooms.AlertsRoom
import zone.disinfo.wx.ui.rooms.OpenPage
import zone.disinfo.wx.ui.rooms.PlacesRoom
import zone.disinfo.wx.ui.rooms.PlumesRoom
import zone.disinfo.wx.ui.rooms.SettingsRoom
import zone.disinfo.wx.ui.rooms.SheetWord
import zone.disinfo.wx.ui.rooms.roomInk

@Composable
fun WxApp(
    model: WxViewModel,
    onLocate: () -> Unit,
    onEnableNotifications: () -> Unit,
    onEnableBackgroundLocation: () -> Unit,
) {
    val state = model.state
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(
        lifecycle,
        state.place?.id,
        state.place?.lat,
        state.place?.lon,
        state.settings.serverUrl,
    ) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                NetworkConnectivity.observe(model.getApplication()).collectLatest { availability ->
                    delay(350)
                    model.onNetworkChanged(availability)
                }
            }
            var requestGeneration = -1
            try {
                while (isActive) {
                    requestGeneration = model.refreshRain()
                    model.awaitRainRefresh(requestGeneration)
                    delay(120_000)
                }
            } finally {
                model.pauseRain(requestGeneration)
            }
        }
    }
    val pageStates = rememberSaveableStateHolder()
    var page by rememberSaveable { mutableStateOf("Weather") }
    var radarLayer by rememberSaveable { mutableStateOf<String?>(null) }
    var radarTime by rememberSaveable { mutableStateOf<Long?>(null) }
    // The radar as it was, asked for from the painted map or needed because this phone cannot paint.
    var plainRadar by rememberSaveable { mutableStateOf(false) }
    // Remembered through a turn of the phone, but tried again with each new start of the app and each use of the switch.
    var refusedIn by rememberSaveable { mutableIntStateOf(0) }
    val cannotPaint = refusedIn == android.os.Process.myPid()
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showWarnings by rememberSaveable { mutableStateOf(false) }
    var locationConsent by rememberSaveable { mutableStateOf(false) }
    val consent = remember { LocationConsent(model.getApplication()) }
    // Asked once for each server that would receive the coordinates.
    val locate = {
        if (consent.given(state.settings.serverUrl)) onLocate() else locationConsent = true
    }
    var hideLocationProblem by remember { mutableStateOf(false) }
    LaunchedEffect(state.locating) { if (state.locating) hideLocationProblem = false }
    var handledNotification by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(
        lifecycle, page, showSettings, showSearch,
        state.place?.id, state.place?.lat, state.place?.lon, state.settings.serverUrl,
    ) {
        if (page != "Weather" || showSettings || showSearch || state.place == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                delay(model.visibleWeatherRefreshDelayMillis())
                model.refreshVisibleWeather()
                // Failure has no new fetchedAt. Keep retrying at the same restrained cadence.
                delay(WxViewModel.VISIBLE_REFRESH_MILLIS)
            }
        }
    }
    val placeScroll = rememberLazyListState()
    LaunchedEffect(state.notificationNavigation) {
        if (state.notificationNavigation > handledNotification) {
            page = "Weather"
            showSettings = false
            showSearch = false
            model.search("")
            handledNotification = state.notificationNavigation
        }
    }
    BackHandler(showSettings || showSearch || page != "Weather") {
        when {
            showSearch -> {
                model.search("")
                showSearch = false
            }
            showSettings -> showSettings = false
            page == "Radar" && plainRadar && !cannotPaint && paintedMapWanted(state.settings) -> {
                plainRadar = false
                radarLayer = null
            }
            else -> page = "Weather"
        }
    }
    val sunUp by
        produceState(true, state.place, state.settings.themeMode) {
            val place = state.place
            while (state.settings.themeMode == ThemeMode.SKY && place != null) {
                val now = System.currentTimeMillis()
                value = webSunAltitude(now, place.lat, place.lon) > DAY_SKY_ALTITUDE
                delay(60_000L - now % 60_000L)
            }
        }
    val painted =
        page == "Radar" && !showSettings && state.place != null && !plainRadar && !cannotPaint &&
            radarLayer == null && radarTime == null
    // Painted pages only: every place opens on its city print or regional land sheet.
    val hasCity = state.place != null
    val cityPage = page == "Weather" && !showSettings && hasCity
    val plainRadarPage = page == "Radar" && !showSettings && !painted && state.place != null
    val whole = !plainRadarPage
    var cityTop by remember { mutableStateOf(true) }
    var wantsDays by rememberSaveable { mutableStateOf(false) }
    val go = { title: String ->
        WxDiag.log("nav", "tap_tab $page->$title showSettings=$showSettings")
        // A map link from Plumes picks the layer once; the tab always opens live radar.
        radarLayer = null
        radarTime = null
        plainRadar = false
        showWarnings = false
        wantsDays = title == PageLie.TEN_DAYS
        page = if (title == PageLie.TEN_DAYS) PageLie.WEATHER else title
    }
    val doors: @Composable (Place) -> PageDoors = { here ->
        PageDoors(
            state.places,
            here,
            onPlace = { model.selectPlace(it.id) },
            onSearch = {
                model.search("")
                showSearch = true
            },
            onSettings = { showSettings = true },
            onPage = go,
            notice = locationNotice(state, hideLocationProblem, onLocate) { hideLocationProblem = true },
            onRefresh = model::refreshFromGesture,
            onLocate = locate,
            wantsDays = wantsDays,
            onDays = { wantsDays = false },
        )
    }
    WxTheme(
        state.settings.themeMode,
        sunUp,
        // The map is printed on the paper of the day or on that of the night, as the theme is.
        if (painted || plainRadarPage) null else cityTop,
        toTheFoot = whole,
    ) {
        // Keep the heavy GL surfaces (living woodblock print & painted MapLibre map) alive and paused
        // across tab / Settings transitions so returning to Weather or Radar is instant with zero GL teardown.
        var cityMounted by remember { mutableStateOf(false) }
        var mapMounted by remember { mutableStateOf(false) }
        if (cityPage) cityMounted = true
        if (painted) mapMounted = true
        if (state.place == null) {
            cityMounted = false
            mapMounted = false
        }
        if (cannotPaint) mapMounted = false
        val otherSurface = painted || plainRadarPage
        // Keep Weather's SurfaceView alive behind Compose-only rooms if it was already on screen,
        // but don't recreate it when coming from Radar into Plumes/Alerts/Settings.
        var keepWeatherSurface by remember { mutableStateOf(false) }
        if (cityPage) keepWeatherSurface = true
        else if (otherSurface || state.place == null) keepWeatherSurface = false
        val weatherSurfaceVisible = cityPage || keepWeatherSurface
        LaunchedEffect(page, showSettings, showSearch, cityPage, painted, otherSurface, cityMounted, mapMounted) {
            WxDiag.onRoute(page, showSettings, showSearch, cityPage, painted, otherSurface, cityMounted, mapMounted)
        }

        val content: @Composable (Modifier) -> Unit = { boxModifier ->
            Box(boxModifier.fillMaxSize()) {
                val activePlace = state.place
                // Only hide Weather's SurfaceView when another SurfaceView (Radar) is active;
                // opaque Compose rooms (Plumes, Alerts, Settings, Places) sit cleanly over it with zero EGL teardown!
                if (activePlace != null && (cityPage || cityMounted)) {
                    // Another place is another page, which begins at Now; each keeps the hour that was looked at there.
                    pageStates.SaveableStateProvider("${activePlace.id}:City") {
                        CityWeatherScreen(
                            state,
                            doors(activePlace),
                            onNoPicture = {},
                            onTop = { cityTop = it },
                            active = cityPage,
                            surfaceVisible = weatherSurfaceVisible,
                        )
                    }
                }
                if (activePlace != null && !cannotPaint && (painted || mapMounted)) {
                    PaintedMapScreen(
                        state.settings.serverUrl,
                        activePlace,
                        timeZone = state.forecast?.timeZone ?: ZoneId.systemDefault().id,
                        units = state.settings.displayUnits,
                        nowcast = state.rainNowcast,
                        doors =
                            MapDoors(
                                state.places,
                                onPlace = { model.selectPlace(it.id) },
                                onSearch = {
                                    model.search("")
                                    showSearch = true
                                },
                                onLocate = locate,
                                onSettings = { showSettings = true },
                                onLayer = {
                                    radarLayer = it
                                    plainRadar = true
                                },
                            ),
                        onRefused = { refusedIn = android.os.Process.myPid() },
                        modifier = Modifier.zIndex(if (painted) 1f else -1f),
                        locating = locationState(state, hideLocationProblem, onLocate) { hideLocationProblem = true },
                        active = painted,
                    )
                }
                if (!cityPage && !painted) {
                    pageStates.SaveableStateProvider(
                        if (showSettings) "settings" else "${state.place?.id}:$page"
                    ) {
                        when {
                            showSettings ->
                                SettingsRoom(state, model, { showSettings = false }, { cityTop = it }, locate, cannotPaint) { refusedIn = 0 }
                            state.place == null ->
                                OpenPage("WX Viewer", "Find a place", { showSearch = true }, "empty_places_screen") {
                                    WebText(
                                        "Weather,\nwherever you are",
                                        31f,
                                        580,
                                        Modifier.padding(top = 14.dp, bottom = 22.dp),
                                        roomInk,
                                        35f,
                                        letterSpacing = -.012f,
                                    )
                                    WebText("Save a place to begin.", 17f, 460, Modifier.padding(bottom = 18.dp), roomInk)
                                    SheetWord("Find a place", "find_place") { showSearch = true }
                                    SheetWord("Use my location", "locate_place") { locate() }
                                }
                            page == "Alerts" -> {
                                AlertsRoom(state, model, doors(state.place!!), { cityTop = it }, onEnableNotifications, onEnableBackgroundLocation, locate) { showWarnings = true }
                                if (showWarnings) WarningTexts(state) { showWarnings = false }
                            }
                            page == "Radar" ->
                                RadarScreen(
                                    state.settings.serverUrl,
                                    state.place!!,
                                    radarLayer,
                                    radarTime,
                                    onLocate = locate,
                                    timeZone = state.forecast?.timeZone ?: "UTC",
                                    displayUnits = state.settings.displayUnits,
                                )
                            page == "Plumes" -> PlumesRoom(state, doors(state.place!!), { cityTop = it }) { layer, time ->
                                radarLayer = layer
                                radarTime = time
                                page = "Radar"
                            }
                        }
                    }
                }
                if (painted) {
                    Box(Modifier.align(Alignment.BottomCenter).zIndex(2f)) { MapTabs(page, go) }
                }
            }
        }

        if (whole) {
            content(Modifier)
        } else {
            Scaffold(
                topBar = {
                    val paper = MaterialTheme.colorScheme.surface
                    val ink = MaterialTheme.colorScheme.onSurface
                    val chipHeight =
                        with(LocalDensity.current) { 17.sp.toDp() + 14.sp.toDp() + 12.dp }.coerceAtLeast(48.dp)
                    Column(Modifier.background(paper).statusBarsPadding()) {
                        LaunchedEffect(state.place?.id, state.places) {
                            val index = state.places.indexOfFirst { it.id == state.place?.id }
                            if (index >= 0) placeScroll.animateScrollToItem(index)
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.weight(1f)) {
                                LazyRow(
                                    Modifier.fillMaxWidth(),
                                    state = placeScroll,
                                    contentPadding = PaddingValues(start = 2.dp, end = 28.dp, top = 2.dp, bottom = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(state.places, key = { it.id }) { place ->
                                        val selected = state.place?.id == place.id
                                        val temp =
                                            if (selected) state.forecast?.observation?.tempF ?: state.placeTemperatures[place.id]
                                            else state.placeTemperatures[place.id]
                                        val temperatureLabel =
                                            if (selected) state.forecast?.temperatureLabel(state.cached)
                                            else state.placeTemperatureLabels[place.id]
                                        val color = if (selected) paper else ink
                                        Row(
                                            Modifier.heightIn(min = chipHeight)
                                                .clip(CircleShape)
                                                .background(if (selected) ink else ink.copy(alpha = .06f))
                                                .clickable(role = Role.Tab) { model.selectPlace(place.id) }
                                                .semantics { this.selected = selected }
                                                .padding(start = 6.dp, end = 13.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        ) {
                                            Box(Modifier.size(28.dp).background(temperatureColor(temp), CircleShape))
                                            Column(Modifier.widthIn(max = 160.dp)) {
                                                val status = temperatureLabel?.takeIf { temp != null }
                                                WebText(
                                                    if (place.isCurrent) hereLabel(place.updatedAt, System.currentTimeMillis())
                                                    else place.name.substringBefore(','),
                                                    14f, 460, color = color,
                                                    lineHeight = if (status == null) 14f * 1.35f else 17f,
                                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                )
                                                status?.let {
                                                    WebText(it, 12.5f, 460, color = color, lineHeight = 15f, maxLines = 1)
                                                }
                                            }
                                            temp?.let {
                                                WebText(degrees(it, state.settings.displayUnits), 17f, 620, color = color, maxLines = 1)
                                            }
                                        }
                                    }
                                }
                                if (placeScroll.canScrollForward)
                                    Box(
                                        Modifier.matchParentSize()
                                            .wrapContentWidth(Alignment.End)
                                            .width(20.dp)
                                            .background(Brush.horizontalGradient(listOf(paper.copy(alpha = 0f), paper)))
                                    )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IconButton(
                                    onClick = { model.search(""); showSearch = true },
                                    modifier = Modifier.size(48.dp).background(ink.copy(alpha = .06f), CircleShape).testTag("find_place"),
                                ) { Icon(Icons.Outlined.Search, "Find a place", Modifier.size(22.dp), tint = ink) }
                                IconButton(
                                    onClick = { showSettings = true },
                                    modifier = Modifier.size(48.dp).testTag("settings"),
                                ) { Icon(Icons.Outlined.Settings, "Settings", Modifier.size(22.dp), tint = ink) }
                            }
                        }
                        LocationStatus(state, ink, hideLocationProblem, onLocate) { hideLocationProblem = true }
                        Box(Modifier.fillMaxWidth().height(2.dp)) {
                            if (state.loading) LinearProgressIndicator(Modifier.fillMaxSize(), color = ink, trackColor = ink.copy(alpha = .15f))
                        }
                    }
                },
                bottomBar = { WxNavigationBar(page, go) },
            ) { padding -> content(Modifier.padding(padding)) }
        }
        if (showSearch) {
            val shut = {
                model.search("")
                showSearch = false
            }
            val find = {
                shut()
                locate()
            }
            PlacesRoom(state, model, shut, find)
        }
        if (locationConsent)
            AlertDialog(
                onDismissRequest = { locationConsent = false },
                title = { Text("Weather at your location") },
                text = {
                    Text(
                        "Send your coordinates to ${state.settings.serverUrl} for weather and place lookup? Background updates are a separate choice in Alerts."
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            locationConsent = false
                            consent.give(state.settings.serverUrl)
                            onLocate()
                        }
                    ) {
                        Text("Use my location")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { locationConsent = false }) { Text("Cancel") }
                },
            )
    }
}

/** Painted pages are always on across all builds (debug, preview, and release). */
internal fun paintedMapWanted(settings: AppSettings, debug: Boolean = BuildConfig.DEBUG): Boolean = true

/** Remembers which weather server the person agreed to send their position to. */
private class LocationConsent(context: Context) {
    private val prefs = context.getSharedPreferences("location_consent", Context.MODE_PRIVATE)

    fun given(server: String) = prefs.getString("server", null) == server

    fun give(server: String) = prefs.edit().putString("server", server).apply()
}

/** A phone that has moved since may no longer be where this weather is. */
internal fun hereLabel(measuredAt: Long, now: Long): String = listOfNotNull("Here", hoursAgo(measuredAt, now)).joinToString(", ")

private fun hoursAgo(time: Long, now: Long): String? {
    val hours = (now - time) / WX_HOUR
    return when {
        time <= 0 || hours < 1 -> null
        hours < 48 -> "$hours h ago"
        else -> "${hours / 24} days ago"
    }
}

/** How long ago the phone was at [place], if that is where it was and more than an hour has gone. */
internal fun positionAge(place: Place, now: Long): String? = if (place.isCurrent) hoursAgo(place.updatedAt, now) else null

/** [locationState] in the few words that the page of a city has room for. */
@Composable
private fun locationNotice(state: WxState, hidden: Boolean, onLocate: () -> Unit, onHide: () -> Unit): PageNotice? {
    val context = LocalContext.current
    return when {
        state.locating -> PageNotice("Finding your position")
        state.locationError == null || hidden -> null
        state.locationNeedsSettings -> PageNotice("Location is off", "Settings" to { onHide(); LocationAccess.openAppSettings(context) })
        else -> PageNotice("Position not found", "Try again" to onLocate)
    }
}

/** What there is to say of a location request, wherever it was started, and what can be done about it. */
@Composable
private fun locationState(state: WxState, hidden: Boolean, onLocate: () -> Unit, onHide: () -> Unit): MapSearchState? {
    val context = LocalContext.current
    if (state.locating) return MapSearchState("Finding your position…")
    val problem = state.locationError?.takeUnless { hidden } ?: return null
    return MapSearchState(
        problem,
        listOf(
            if (state.locationNeedsSettings) "Open Android settings" to { LocationAccess.openAppSettings(context) }
            else "Try again" to onLocate,
            "Dismiss" to onHide,
        ),
    )
}

/** Follows a location request started from the search or the radar, on whichever page is open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocationStatus(state: WxState, ink: Color, hidden: Boolean, onLocate: () -> Unit, onHide: () -> Unit) {
    val now = locationState(state, hidden, onLocate, onHide) ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("location_status")) {
        WebText(
            now.says,
            14.5f,
            520,
            Modifier.padding(bottom = if (now.actions.isEmpty()) 10.dp else 0.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            ink,
            lineHeight = 19f,
        )
        if (now.actions.isNotEmpty())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for ((label, act) in now.actions)
                    TextButton(act, contentPadding = PaddingValues(0.dp)) { WebText(label, 14f, 620, color = ink) }
            }
    }
}

private const val TAB_SIZE = 12f

private val destinations =
    listOf("Weather", "Radar", "Plumes", "Alerts").zip(
        listOf(Icons.Outlined.WbSunny, Icons.Outlined.Radar, Icons.Outlined.ShowChart, Icons.Outlined.NotificationsNone)
    )

/** The largest type, up to [size], in which each of the four words fits its cell. */
@Composable
private fun BoxWithConstraintsScope.tabSize(size: TextUnit): TextUnit {
    val metrics = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val room = (maxWidth - 8.dp * (destinations.size - 1)) / destinations.size - 5.dp
    return remember(room, metrics, size) {
        val style = webTextStyle(size.value, STRONG_WEIGHT)
        val widest = with(metrics) {
            destinations.maxOf { measurer.measure(it.first, style, maxLines = 1).size.width }.toDp()
        }
        with(metrics) { (size.toDp() * (room / widest).coerceAtMost(1f)).toSp() }
    }
}

/** The signs of the pages alone, lying on the map in the columns that they have on every other page. */
@Composable
private fun MapTabs(page: String, onSelect: (String) -> Unit) {
    val hand = Survey.now
    Row(
        Modifier.windowInsetsPadding(NavigationBarDefaults.windowInsets).fillMaxWidth().height(MapFrame.TABS.dp).padding(horizontal = PageLie.FOOT_SIDE.dp).selectableGroup(),
    ) {
        for (title in PageDoors.ROW) {
            val selected = page == title
            Box(
                Modifier.weight(1f)
                    .fillMaxHeight()
                    .selectable(selected, remember { MutableInteractionSource() }, null, role = Role.Tab) { onSelect(title) }
                    .semantics { contentDescription = title }
                    .testTag("tab_${title.lowercase()}"),
                Alignment.Center,
            ) {
                Canvas(Modifier.offset(y = (MapFrame.TABS / 2 - MapFrame.SIGN_MIDDLE).dp).size(MapFrame.SIGN.dp)) { footSign(title, selected, hand.ink, rim = !hand.night) }
            }
        }
    }
}

/** The top rule is a horizon; a small sun stands on it over the current page. */
@Composable
private fun WxNavigationBar(page: String, onSelect: (String) -> Unit) {
    val colors = Wx.colors
    val index = destinations.indexOfFirst { it.first == page }.coerceAtLeast(0)
    val position by animateFloatAsState(index + .5f, tween(260), label = "tab sun")
    BoxWithConstraints {
        val labelSize = tabSize(TAB_SIZE.sp)
        NavigationBar(containerColor = colors.paper, tonalElevation = 0.dp) {
            destinations.forEach { (title, icon) ->
                val selected = page == title
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(title) },
                    icon = { Icon(icon, null, Modifier.size(23.dp)) },
                    label = {
                        Text(
                            title,
                            color = if (selected) colors.ink else colors.inkSoft,
                            style =
                                webTextStyle(TAB_SIZE, if (selected) STRONG_WEIGHT else BODY_WEIGHT)
                                    .copy(fontSize = labelSize, lineHeight = 1.35.em),
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    modifier = Modifier.testTag("tab_${title.lowercase()}"),
                    colors =
                        NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.ink,
                            unselectedIconColor = colors.inkSoft,
                            indicatorColor = Color.Transparent,
                        ),
                )
            }
        }
        Canvas(Modifier.matchParentSize()) {
            val line = 1.dp.toPx()
            drawRect(colors.rule, size = Size(size.width, line))
            val radius = 6.dp.toPx()
            // NavigationBar puts 8dp between its equal cells.
            val gap = 8.dp.toPx()
            val cell = (size.width - gap * (destinations.size - 1)) / destinations.size
            val x = position * cell + (position - .5f) * gap
            clipRect(top = line) {
                drawCircle(if (colors.dark) colors.advisory else colors.ink, radius, Offset(x, line))
            }
        }
    }
}

/** A dialog has its own window, which does not inherit the activity's icon colors. */
@Composable
internal fun DialogBars(dark: Boolean) {
    val view = LocalView.current
    SideEffect {
        (view.parent as? DialogWindowProvider)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
}
