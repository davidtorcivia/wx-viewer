package zone.disinfo.wx.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.data.*

/** [after] is the settings right after removal, so any later change retires the offer to undo. */
private data class RemovedPlace(
    val place: Place,
    val index: Int,
    val alertsEnabled: Boolean,
    val after: AppSettings,
)

@Composable
fun SettingsScreen(
    state: WxState,
    model: WxViewModel,
    onClose: () -> Unit,
    onLocate: () -> Unit,
    /** The painted map was tried since the app started and this phone could not draw it. */
    cannotPaint: Boolean = false,
    /** The switch was used: try it again. */
    onPaint: () -> Unit = {},
) {
    val settings = state.settings
    val units = settings.displayUnits.asPreferences()
    var url by rememberSaveable(settings.serverUrl) { mutableStateOf(settings.serverUrl) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingServer by remember { mutableStateOf<String?>(null) }
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var newName by rememberSaveable { mutableStateOf("") }
    var info by rememberSaveable { mutableStateOf(false) }
    var removed by remember { mutableStateOf<RemovedPlace?>(null) }
    var confirmClearCache by remember { mutableStateOf(false) }
    fun saveUnits(value: UnitPreferences) =
        model.updateSettings(
            model.state.settings.copy(
                unitPreferences = value,
                units =
                    if (value.temperatureUnit == TemperatureUnit.C) Units.METRIC
                    else Units.IMPERIAL,
            )
        )
    fun movePlace(id: String, delta: Int) {
        val current = model.state.settings
        val places = current.places.toMutableList()
        val from = places.indexOfFirst { it.id == id }
        if (from >= 0 && from + delta in places.indices) {
            val place = places.removeAt(from)
            places.add(from + delta, place)
            model.updateSettings(current.copy(places = places))
        }
    }
    fun removePlace(place: Place, index: Int) {
        val alertsEnabled = place.id in settings.alerts.enabledPlaceIds
        model.removePlace(place.id)
        removed = RemovedPlace(place, index, alertsEnabled, model.state.settings)
    }
    Box(
        Modifier.fillMaxSize().testTag("settings_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Column {
                PageTitle(
                    "Settings",
                    "Done",
                    Modifier.semantics { contentDescription = "Back" },
                    onClose,
                )
                Spacer(Modifier.height(16.dp))
                SectionHeading("Places", rule = true)
                SwitchRow(
                    "My location",
                    when {
                        state.locating -> "Finding your position…"
                        !settings.locationEnabled -> "Adds the weather where you are."
                        settings.currentPlace == null -> "No position yet."
                        else ->
                            "${settings.currentPlace.name}, at ${units.timeOf(settings.currentPlace.updatedAt)}"
                    },
                    settings.locationEnabled,
                    { if (it) onLocate() else model.disableLocation() },
                    tag = "my_location",
                )
                if (state.locationError != null) LocationProblem(state, onLocate)
                else if (settings.locationEnabled)
                    PillAction(LocationFix.REFRESH.label, enabled = !state.locating, onClick = onLocate)
                val undo = removed?.takeIf { it.after == settings }
                settings.places.forEachIndexed { index, place ->
                    if (undo?.index == index) RemovedRow(undo, model)
                    key(place.id) {
                        PlaceRow(
                            place,
                            onMoveUp = { movePlace(place.id, -1) }.takeIf { index > 0 },
                            onMoveDown =
                                { movePlace(place.id, 1) }
                                    .takeIf { index < settings.places.lastIndex },
                            onRename = {
                                renamingId = place.id
                                newName = place.name
                            },
                            onRemove = { removePlace(place, index) },
                        )
                    }
                }
                if (undo != null && undo.index >= settings.places.size) RemovedRow(undo, model)
                if (settings.places.isEmpty())
                    Note(
                        "No saved places. Use search at the top to add one.",
                        Modifier.padding(vertical = 8.dp),
                    )
            }
            Column {
                SectionHeading("Units", rule = true)
                Spacer(Modifier.height(4.dp))
                SettingsChoiceRow(
                    "Temperature",
                    listOf("F" to "°F", "C" to "°C"),
                    units.temperatureUnit.code,
                    tag = { if (it == "C") "units_metric" else "units_imperial" },
                    detail = "Shown as ${degrees(68.0, units)}",
                ) {
                    saveUnits(
                        units.copy(
                            temperatureUnit =
                                if (it == "C") TemperatureUnit.C else TemperatureUnit.F
                        )
                    )
                }
                SettingsChoiceRow(
                    "Wind",
                    listOf("mph" to "mph", "kmh" to "km/h", "kts" to "knots"),
                    units.windUnit.code,
                    tag = { "units_wind_$it" },
                    detail = "Shown as ${wind(12.0, units)}",
                ) { value ->
                    saveUnits(units.copy(windUnit = WindUnit.entries.first { it.code == value }))
                }
                SettingsChoiceRow(
                    "Rain and snow",
                    listOf("in" to "inches", "mm" to "mm"),
                    units.precipitationUnit.code,
                    tag = { "units_precip_$it" },
                    detail =
                        "Shown as ${rain(0.25, units)} rain, ${rain(3.0, units, snow = true)} snow",
                ) {
                    saveUnits(
                        units.copy(
                            precipitationUnit =
                                if (it == "mm") PrecipitationUnit.MM else PrecipitationUnit.IN
                        )
                    )
                }
                SettingsChoiceRow(
                    "Time",
                    listOf("12" to "12-hour", "24" to "24-hour"),
                    units.clockFormat.code,
                    tag = { "units_clock_$it" },
                    detail = "Shown as ${units.timeOf(System.currentTimeMillis())}",
                ) {
                    saveUnits(
                        units.copy(
                            clockFormat = if (it == "24") ClockFormat.H24 else ClockFormat.H12
                        )
                    )
                }
            }
            Column {
                SectionHeading("Theme", rule = true)
                Spacer(Modifier.height(6.dp))
                SettingsChoiceRow(
                    "",
                    listOf(
                        "SYSTEM" to "System",
                        "LIGHT" to "Light",
                        "DARK" to "Dark",
                        "SKY" to "Sky",
                    ),
                    settings.themeMode.name,
                    tag = { "theme_${it.lowercase()}" },
                ) {
                    model.updateSettings(
                        model.state.settings.copy(themeMode = ThemeMode.valueOf(it))
                    )
                }
                Note("Sky: light while the sun is up at your place, dark after it sets.")
            }
            Column {
                SectionHeading("Pages", rule = true)
                SwitchRow(
                    "Painted pages",
                    "Radar as one map, with the rain in wet paint; its other maps are behind the © sign. Weather as a living picture, for places that have one.",
                    paintedMapWanted(settings),
                    {
                        onPaint()
                        model.updateSettings(model.state.settings.copy(paintedMap = it))
                    },
                    tag = "painted_map_switch",
                )
                if (cannotPaint && paintedMapWanted(settings))
                    Note("This phone could not draw it, so the Radar page shows the plain radar. Switch it off and on to try again.")
            }
            Column {
                SectionHeading("Advanced", rule = true)
                OutlinedTextField(
                    url,
                    {
                        url = it
                        error = null
                    },
                    label = { Text("Weather server") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = {
                        val problem = error
                        if (problem != null) Note(problem, error = true)
                        else Note("Gets your saved places to look up their weather. Must use HTTPS.")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("server_url"),
                )
                PillAction(
                    "Save server",
                    Modifier.testTag("save_server"),
                    enabled = url != settings.serverUrl,
                ) {
                    try {
                        val normalized = normalizeServerUrl(url)
                        if (normalized != settings.serverUrl) pendingServer = normalized
                        else url = normalized
                    } catch (e: IllegalArgumentException) {
                        error = e.message
                    }
                }
                Spacer(Modifier.height(20.dp))
                WebText("Downloaded data", 16f, weight = 600)
                Note(
                    state.cacheClearStatus ?: "Up to 96 MB on this phone",
                    Modifier.testTag("downloaded_data_status"),
                )
                PillAction(
                    if (state.clearingCache) "Clearing downloaded data…"
                    else "Clear downloaded data",
                    Modifier.testTag("clear_downloaded_data"),
                    enabled = !state.clearingCache,
                ) {
                    confirmClearCache = true
                }
                Spacer(Modifier.height(12.dp))
                TextButton(
                    onClick = { info = !info },
                    modifier = Modifier.offset(x = (-12).dp).testTag("settings_info"),
                ) {
                    WebText(if (info) "Hide privacy and credits" else "Privacy and credits", weight = 600)
                }
                if (info)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Note(
                            "No account and no analytics. Your places and settings stay on this phone and are left out of Android backup."
                        )
                        Note(
                            "Forecasts send coordinates to your weather server. Maps load from their own providers. Background location and notifications stay off until you turn them on in Alerts."
                        )
                        Note(
                            "Weather: NOAA. Radar: NOAA and LibreWXR. Map: OpenFreeMap and OpenStreetMap. Adapted from SREF Viewer. App: MIT. Typeface: Texturina by Omnibus-Type, SIL OFL, with changes; Old Standard by Alexey Kryukov, SIL OFL. MapLibre: BSD."
                        )
                    }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    if (confirmClearCache)
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("Clear downloaded data?") },
            text = { Text("Saved weather and map images will need to download again.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearCache = false
                        model.clearDownloadedData()
                    },
                    modifier = Modifier.testTag("confirm_clear_downloaded_data"),
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) { Text("Cancel") }
            },
        )
    renamingId?.let { id ->
        AlertDialog(
            onDismissRequest = { renamingId = null },
            title = { Text("Name this place") },
            text = {
                OutlinedTextField(
                    newName,
                    { newName = it.take(60) },
                    singleLine = true,
                    modifier = Modifier.testTag("rename_place_name"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = newName.trim()
                        if (name.isNotEmpty()) {
                            val current = model.state.settings
                            model.updateSettings(
                                current.copy(
                                    places =
                                        current.places.map {
                                            if (it.id == id) it.copy(name = name.take(60)) else it
                                        }
                                )
                            )
                            renamingId = null
                        }
                    },
                    enabled = newName.isNotBlank(),
                    modifier = Modifier.testTag("confirm_rename_place"),
                ) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { renamingId = null }) { Text("Cancel") } },
        )
    }
    pendingServer?.let { newServer ->
        AlertDialog(
            onDismissRequest = { pendingServer = null },
            title = { Text("Use this weather server?") },
            text = {
                Text(
                    "Saved places and any enabled current position will be sent to $newServer for forecasts, search and alerts. This changes the recipient of your location data."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.updateSettings(model.state.settings.copy(serverUrl = newServer))
                        pendingServer = null
                        error = null
                    }
                ) {
                    Text("Use server")
                }
            },
            dismissButton = { TextButton(onClick = { pendingServer = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RemovedRow(removed: RemovedPlace, model: WxViewModel) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("removed_place"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WebText(
            "Removed ${shortName(removed.place)}",
            16f,
            modifier =
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = Wx.colors.inkSoft,
        )
        PillAction("Undo", Modifier.testTag("undo_remove_place")) {
            model.restorePlace(removed.place, removed.index, removed.alertsEnabled)
        }
    }
}

/** A null move means the place is already at that end. */
@Composable
private fun PlaceRow(
    place: Place,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onRename: () -> Unit,
    onRemove: () -> Unit,
) {
    val name: @Composable (Modifier) -> Unit = {
        WebText(
            place.name,
            16f,
            weight = 600,
            modifier = it.testTag("place_name_${place.id}"),
        )
    }
    val actions: @Composable () -> Unit = {
        PlaceAction(Icons.Outlined.ArrowUpward, "Move up ${place.name}", "move_up_${place.id}", onMoveUp)
        PlaceAction(Icons.Outlined.ArrowDownward, "Move down ${place.name}", "move_down_${place.id}", onMoveDown)
        PlaceAction(Icons.Outlined.Edit, "Rename ${place.name}", "rename_${place.id}", onRename)
        PlaceAction(Icons.Outlined.DeleteOutline, "Remove ${place.name}", "remove_${place.id}", onRemove)
    }
    // Four 48dp buttons leave too little width for a name in very large text.
    if (LocalDensity.current.fontScale > 1.3f)
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            name(Modifier)
            Row(Modifier.offset(x = (-13).dp)) { actions() }
        }
    else
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            name(Modifier.weight(1f).padding(end = 8.dp))
            Row(Modifier.offset(x = 13.dp)) { actions() }
        }
}

@Composable
private fun PlaceAction(icon: ImageVector, label: String, tag: String, onClick: (() -> Unit)?) {
    IconButton(
        onClick = onClick ?: {},
        enabled = onClick != null,
        modifier = Modifier.size(48.dp).testTag(tag),
        colors =
            IconButtonDefaults.iconButtonColors(
                contentColor = Wx.colors.ink,
                disabledContentColor = Wx.colors.rule,
            ),
    ) {
        Icon(icon, label, Modifier.size(22.dp))
    }
}
