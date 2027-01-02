package zone.disinfo.wx.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.delay
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.alerts.AlertScheduler
import zone.disinfo.wx.alerts.AlertStatusStore
import zone.disinfo.wx.data.*
import zone.disinfo.wx.location.LocationAccess

private const val NO_RADAR = "No live radar here"

internal typealias SaveAlerts = (AlertSettings.() -> AlertSettings) -> Unit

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

internal fun typeTag(type: AlertType) = "alert_type_${type.name.lowercase()}"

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
