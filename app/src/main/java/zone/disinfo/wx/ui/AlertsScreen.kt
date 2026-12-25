package zone.disinfo.wx.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.alerts.AlertScheduler
import zone.disinfo.wx.alerts.AlertStatusStore
import zone.disinfo.wx.alerts.RadarRainAlerts
import zone.disinfo.wx.data.*
import zone.disinfo.wx.location.LocationAccess

@Composable
fun AlertsScreen(
    state: WxState,
    model: WxViewModel,
    onEnableNotifications: () -> Unit,
    onEnableBackgroundLocation: () -> Unit,
    onLocate: () -> Unit,
    onOpenWarnings: (() -> Unit)? = null,
) {
    val settings = state.settings
    var showInfo by rememberSaveable { mutableStateOf(false) }
    fun save(change: AlertSettings.() -> AlertSettings) {
        val current = model.state.settings
        model.updateSettings(current.copy(alerts = current.alerts.change()))
    }
    val context = LocalContext.current
    val permission =
        remember(state.permissionRevision, settings) {
            LocationPermission(
                LocationAccess.foregroundGranted(context),
                LocationAccess.backgroundGranted(context),
                LocationAccess.deviceLocationEnabled(context),
            )
        }
    val here = currentLocationNote(settings, permission, System.currentTimeMillis())
    val store = remember { AlertStatusStore(context) }
    var checkedAt by remember { mutableLongStateOf(store.lastCheckedAt()) }
    var withoutRadar by remember { mutableStateOf(store.placesWithoutRadar()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                checkedAt = store.lastCheckedAt()
                withoutRadar = store.placesWithoutRadar()
                delay(2000)
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag("alerts_screen"),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Column {
                PageTitle(
                    "Alerts",
                    if (showInfo) "Hide info" else "Info",
                    Modifier.testTag("alerts_info"),
                ) {
                    showInfo = !showInfo
                }
                if (showInfo) AlertsInfo()
                CurrentWarnings(state, onOpenWarnings)
                NotificationStatus(state, here, store, checkedAt, ::save, onEnableNotifications)
            }
            RainWatchControls(settings)
            WhereSection(
                state,
                model,
                here,
                movingLocationNote(settings, permission),
                // Coverage only matters to someone who asked for live radar.
                withoutRadar.takeIf { settings.alerts.types.any { it in RadarRainAlerts.types } }
                    .orEmpty(),
                ::save,
                onEnableBackgroundLocation,
                onLocate,
            )
            WhatSection(state, ::save)
            QuietHoursSection(settings, ::save)
            Spacer(Modifier.height(8.dp))
        }
    }
}

private const val NO_RADAR = "No live radar here"

internal typealias SaveAlerts = (AlertSettings.() -> AlertSettings) -> Unit

@Composable
private fun AlertsInfo() {
    Column(
        Modifier.padding(top = 4.dp, bottom = 16.dp).testTag("alerts_info_details"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Note(
            "This is not an emergency warning service. Alerts can arrive late or not at all, so don't rely on them for your safety."
        )
        Note(
            "Checks run about every 15 minutes. They slow to 30 when radar shows two dry hours and no other alert is on. Sleep, battery saving and poor signal can delay them further."
        )
        Note(
            "Forecast alerts come once per cold, hot, windy or wet spell, and again only if it turns out much worse. If you are at a saved alert place, you get one alert, not two."
        )
        Note(
            "Following your location uses a position up to 30 minutes old. Without it, alerts use your last position for up to 6 hours. An approximate location gives an approximate forecast."
        )
        Note("Snow amounts assume ten inches of snow for each inch of water.")
    }
}

@Composable
private fun CurrentWarnings(state: WxState, onOpen: (() -> Unit)?) {
    val place = state.place ?: return
    val now = System.currentTimeMillis()
    val zone = state.forecast?.timeZone ?: java.time.ZoneId.systemDefault().id
    val units = state.settings.displayUnits
    val current = state.warnings.filter { it.expiresAt == null || it.expiresAt > now }
    val where = if (place.isCurrent) "your location" else shortName(place)
    if (current.isEmpty()) {
        if (state.warningsUnavailable)
            Note(
                "Couldn't check official warnings for $where. There may be some.",
                Modifier.padding(vertical = 8.dp),
                error = true,
            )
        return
    }
    Column(
        Modifier.padding(top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        current.forEach { warning ->
            val title = warning.title.substringBefore(" issued ")
            val (fill, ink) =
                when {
                    title.endsWith("Warning") -> Wx.colors.warningFill to Wx.colors.onWarning
                    title.endsWith("Watch") -> Wx.colors.watchFill to Wx.colors.onWatch
                    else -> Color.Transparent to Wx.colors.advisory
                }
            Column(
                Modifier.fillMaxWidth()
                    .background(fill)
                    .then(
                        if (fill == Color.Transparent) Modifier.border(1.dp, ink) else Modifier
                    )
                    .then(
                        if (onOpen == null) Modifier
                        else
                            Modifier.clickable(
                                onClickLabel = "Read the full text",
                                role = Role.Button,
                                onClick = onOpen,
                            )
                    )
                    .heightIn(min = 48.dp)
                    .testTag("alerts_warning_${warning.id}")
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                WebText(title, 18f, 620, color = ink, lineHeight = 23f)
                val until =
                    warning.expiresAt?.let { end ->
                        val day =
                            if (weatherDate(end, zone) == weatherDate(now, zone)) ""
                            else clock(end, zone, "EEE") + " "
                        ", until $day${units.timeOf(end, zone)}"
                    }
                WebText("For $where${until.orEmpty()}", 14f, weight = 460, color = ink)
            }
        }
    }
}

@Composable
internal fun NotificationStatus(
    state: WxState,
    here: LocationNote,
    store: AlertStatusStore,
    checkedAt: Long,
    save: SaveAlerts,
    onEnableNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val settings = state.settings
    val alerts = settings.alerts
    // The app reloads on return from Android settings, when permission may have changed.
    val blocked =
        remember(state.permissionRevision, settings) {
            !NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    var asked by rememberSaveable { mutableStateOf(false) }
    var requestedAfter by remember { mutableStateOf<Long?>(null) }
    val checking = requestedAfter == checkedAt
    LaunchedEffect(requestedAfter) {
        // Without a connection Android holds the check, so stop promising one.
        if (requestedAfter != null) {
            delay(30_000)
            requestedAfter = null
        }
    }
    SwitchRow(
        "Weather notifications",
        alertOverview(settings, blocked, here.works, System.currentTimeMillis()),
        alerts.enabled,
        {
            if (it) {
                asked = true
                onEnableNotifications()
            } else save { copy(enabled = false) }
        },
        tag = "enable_alerts",
    )
    if (blocked && (alerts.enabled || asked)) {
        Note("Android is blocking notifications from this app.", error = true)
        PillAction("Open notification settings") {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            )
        }
    } else if (alerts.enabled) {
        Note(
            if (checking) "Checking now…"
            else
                remember(checkedAt, settings) {
                    lastCheck(
                        store.summary(),
                        checkedAt,
                        System.currentTimeMillis(),
                        settings.displayUnits,
                    )
                },
            Modifier.testTag("alert_check_status"),
        )
        PillAction(
            "Check now",
            Modifier.testTag("check_alerts_now"),
            enabled = !checking && AlertScheduler.isOptedIn(settings),
        ) {
            AlertScheduler.checkNow(context)
            requestedAfter = checkedAt
        }
    }
}

@Composable
internal fun WhereSection(
    state: WxState,
    model: WxViewModel,
    here: LocationNote,
    moving: LocationNote,
    withoutRadar: Set<String>,
    save: SaveAlerts,
    onEnableBackgroundLocation: () -> Unit,
    onLocate: () -> Unit,
    /** A sheet has this heading already. */
    isHeaded: Boolean = false,
) {
    val context = LocalContext.current
    val settings = state.settings
    val alerts = settings.alerts
    fun fix(what: LocationFix) =
        when (what) {
            LocationFix.USE,
            LocationFix.REFRESH -> onLocate()
            LocationFix.ALWAYS -> onEnableBackgroundLocation()
            LocationFix.APP_SETTINGS -> LocationAccess.openAppSettings(context)
            LocationFix.DEVICE_SETTINGS ->
                context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    Column {
        if (!isHeaded) SectionHeading("Where", rule = true)
        SwitchRow(
            "Your location",
            if (state.locating) "Finding your position…"
            else if ("current" in withoutRadar) "${here.text} $NO_RADAR."
            else here.text,
            alerts.currentLocationEnabled,
            { save { copy(currentLocationEnabled = it) } },
            enabled =
                settings.locationEnabled &&
                    (settings.currentPlace != null || settings.backgroundLocationEnabled),
            tag = "alerts_current_location",
        )
        if (state.locationError != null) LocationProblem(state, onLocate)
        else here.fix?.let { PillAction(it.label, enabled = !state.locating) { fix(it) } }
        SwitchRow(
            "Follow me as I move",
            moving.text,
            settings.backgroundLocationEnabled,
            {
                if (it) onEnableBackgroundLocation()
                else
                    model.updateSettings(
                        model.state.settings.copy(backgroundLocationEnabled = false)
                    )
            },
            tag = "background_location",
        )
        moving.fix?.let { PillAction(it.label) { fix(it) } }
        settings.places.forEach { place ->
            SwitchRow(
                place.name,
                if ("saved:${place.id}" in withoutRadar) NO_RADAR else "",
                place.id in alerts.enabledPlaceIds,
                { checked ->
                    save {
                        copy(
                            enabledPlaceIds =
                                if (checked) enabledPlaceIds + place.id
                                else enabledPlaceIds - place.id
                        )
                    }
                },
                tag = "alerts_place_${place.id}",
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhatSection(state: WxState, save: SaveAlerts) {
    val alerts = state.settings.alerts
    val units = state.settings.displayUnits
    fun choose(type: AlertType, on: Boolean) = save {
        copy(types = if (on) types + type else types - type)
    }
    Column {
        SectionHeading("What", rule = true)

        GroupTitle("Live radar", "Rain or snow heading for a place in the next hour.")
        FlowRow(
            Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                    AlertType.RADAR_RAIN to "Rain",
                    AlertType.RADAR_SNOW to "Snow",
                    AlertType.RADAR_WET_SNOW to "Wet snow",
                    AlertType.RADAR_SLEET to "Sleet",
                    AlertType.RADAR_FREEZING_RAIN to "Freezing rain",
                )
                .forEach { (type, label) ->
                    KindChip(label, type in alerts.types, typeTag(type)) { choose(type, it) }
                }
        }
        if (alerts.types.any { it in RadarRainAlerts.types }) {
            Spacer(Modifier.height(10.dp))
            if (state.rainNowcast?.hasTypedRates == false) {
                ValueSlider(
                    "Radar strength at least",
                    alerts.liveRainMinDbz,
                    remember { (20..45).map { it.toDouble() } },
                    { "${it.roundToInt()} dBZ" },
                ) {
                    save { copy(liveRainMinDbz = it) }
                }
                Note("This server sends radar strength, not rain rates.")
            } else
                SettingsChoiceRow(
                    "How heavy",
                    listOf("LIGHT" to "Light", "MODERATE" to "Moderate", "HEAVY" to "Heavy"),
                    alerts.liveRainIntensity.name,
                    tag = { "live_intensity_${it.lowercase()}" },
                    detail =
                        when (alerts.liveRainIntensity) {
                            RainIntensity.LIGHT -> "Light or heavier"
                            RainIntensity.MODERATE -> "Moderate or heavier"
                            RainIntensity.HEAVY -> "Heavy only"
                        },
                ) {
                    save { copy(liveRainIntensity = RainIntensity.valueOf(it)) }
                }
            ValueSlider(
                "Warn me up to",
                alerts.radarLeadMinutes.toDouble(),
                remember { (5..60 step 5).map { it.toDouble() } },
                { "${it.roundToInt()} minutes before" },
                Modifier.padding(top = 8.dp),
            ) {
                save { copy(radarLeadMinutes = it.roundToInt()) }
            }
            if (alerts.radarLeadMinutes < 25)
                Note(
                    "Background checks run about every 15 min, so alerts can come up to 25 min ahead. Rain watch uses the exact window."
                )
        }

        GroupTitle("Forecast", "From the hourly forecast model. Timing is approximate.")
        ThresholdAlert(
            AlertType.RAIN,
            "Rain",
            "At least",
            alerts,
            alerts.rainThresholdIn,
            remember(units) { ThresholdStops.rain(units) },
            { rainThreshold(it, units) },
            ::choose,
        ) {
            save { copy(rainThresholdIn = it) }
        }
        ThresholdAlert(
            AlertType.SNOW,
            "Snow",
            "At least",
            alerts,
            alerts.snowThresholdIn,
            remember(units) { ThresholdStops.snow(units) },
            { snowThreshold(it, units) },
            ::choose,
        ) {
            save { copy(snowThresholdIn = it) }
        }
        ThresholdAlert(
            AlertType.WIND,
            "Strong wind",
            "Wind or gusts reach",
            alerts,
            alerts.windThresholdMph,
            remember(units) { ThresholdStops.wind(units) },
            { wind(it, units) },
            ::choose,
        ) {
            save { copy(windThresholdMph = it) }
        }
        ThresholdAlert(
            AlertType.HEAT,
            "Heat",
            "Temperature reaches",
            alerts,
            alerts.heatThresholdF,
            remember(units) { ThresholdStops.heat(units) },
            { temperatureThreshold(it, units) },
            ::choose,
        ) {
            save { copy(heatThresholdF = it) }
        }
        ThresholdAlert(
            AlertType.COLD,
            "Cold",
            "Temperature drops to",
            alerts,
            alerts.coldThresholdF,
            remember(units) { ThresholdStops.cold(units) },
            { temperatureThreshold(it, units) },
            ::choose,
        ) {
            save { copy(coldThresholdF = it) }
        }

        GroupTitle(
            "Official warnings",
            "From the National Weather Service, when your place is inside the marked area.",
        )
        SwitchRow(
            "Warnings, watches and advisories",
            "",
            AlertType.OFFICIAL in alerts.types,
            { choose(AlertType.OFFICIAL, it) },
            tag = typeTag(AlertType.OFFICIAL),
        )
        if (alerts.types.any { it !in RadarRainAlerts.types }) {
            GroupTitle(
                "How far ahead",
                "For forecast alerts, and official warnings that haven't started.",
            )
            ValueSlider(
                "Within the next",
                alerts.lookaheadHours.toDouble(),
                remember { (1..24).map { it.toDouble() } },
                { if (it.roundToInt() == 1) "1 hour" else "${it.roundToInt()} hours" },
                Modifier.padding(top = 8.dp),
                description = "How far ahead",
            ) {
                save { copy(lookaheadHours = it.roundToInt()) }
            }
        }
    }
}

internal fun typeTag(type: AlertType) = "alert_type_${type.name.lowercase()}"

@Composable
private fun GroupTitle(title: String, detail: String) {
    Column(Modifier.padding(top = 20.dp)) {
        WebText(title, 17f, 620, Modifier.semantics { heading() })
        Note(detail)
    }
}

/** A forecast alert with its own threshold directly under its switch. */
@Composable
internal fun ThresholdAlert(
    type: AlertType,
    title: String,
    condition: String,
    alerts: AlertSettings,
    value: Double,
    stops: List<Double>,
    format: (Double) -> String,
    onChoose: (AlertType, Boolean) -> Unit,
    onValue: (Double) -> Unit,
) {
    val on = type in alerts.types
    SwitchRow(title, "", on, { onChoose(type, it) }, tag = typeTag(type))
    if (on)
        ValueSlider(
            condition,
            value,
            stops,
            format,
            Modifier.padding(bottom = 6.dp).testTag("threshold_${type.name.lowercase()}"),
            description = "$title: ${condition.lowercase()}",
            onChange = onValue,
        )
}

@Composable
private fun QuietHoursSection(settings: AppSettings, save: SaveAlerts) {
    val alerts = settings.alerts
    val units = settings.displayUnits
    val hours = remember { (0..23).map { it.toDouble() } }
    Column {
        SectionHeading("Quiet hours", rule = true)
        SwitchRow(
            "Keep it quiet",
            if (alerts.quietHoursEnabled) quietRange(alerts, units)
            else "Choose hours when no alerts are sent.",
            alerts.quietHoursEnabled,
            { save { copy(quietHoursEnabled = it) } },
            tag = "quiet_hours",
        )
        if (alerts.quietHoursEnabled) {
            ValueSlider(
                "From",
                alerts.quietStartHour.toDouble(),
                hours,
                { quietHour(it.roundToInt(), units) },
                description = "Quiet from",
            ) {
                save { copy(quietStartHour = it.roundToInt()) }
            }
            ValueSlider(
                "Until",
                alerts.quietEndHour.toDouble(),
                hours,
                { quietHour(it.roundToInt(), units) },
                description = "Quiet until",
            ) {
                save { copy(quietEndHour = it.roundToInt()) }
            }
        }
        Note("Severe and extreme warnings still come through.")
    }
}
