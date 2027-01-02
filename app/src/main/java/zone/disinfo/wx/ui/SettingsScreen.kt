package zone.disinfo.wx.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.WxState
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.Fetched
import zone.disinfo.wx.city.PackItem
import zone.disinfo.wx.city.PackStatus
import zone.disinfo.wx.data.*
import zone.disinfo.wx.dress.Dresses
import zone.disinfo.wx.sheet.Sheets

/** [after] is the settings right after removal, so any later change retires the offer to undo. */
internal data class RemovedPlace(
    val place: Place,
    val index: Int,
    val alertsEnabled: Boolean,
    val after: AppSettings,
)

@Composable
internal fun RemovedRow(removed: RemovedPlace, model: WxViewModel) {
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

/** Saves the place [id] so many places further on; nothing beyond the ends. */
internal fun WxViewModel.movePlace(id: String, delta: Int) {
    val current = state.settings
    val places = current.places.toMutableList()
    val from = places.indexOfFirst { it.id == id }
    if (from >= 0 && from + delta in places.indices) {
        val place = places.removeAt(from)
        places.add(from + delta, place)
        updateSettings(current.copy(places = places))
    }
}

/** The address of the weather server. A new one gets the places of the phone, so it is asked for once more. */
@Composable
internal fun ServerChoice(state: WxState, model: WxViewModel) {
    val settings = state.settings
    var url by rememberSaveable(settings.serverUrl) { mutableStateOf(settings.serverUrl) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingServer by remember { mutableStateOf<String?>(null) }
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

/** Offline trip pack shelf + cache clearance: pre-download or remove cities & regions before travel. */
@Composable
internal fun DownloadedData(state: WxState, model: WxViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cities = remember { Cities.of(context) }
    val sheets = remember { Sheets.of(context) }
    val citiesRev by cities.arrived.collectAsState()
    val sheetsRev by sheets.arrived.collectAsState()
    val cityLoading by cities.downloading.collectAsState()
    val sheetLoading by sheets.downloading.collectAsState()
    var confirmClearCache by remember { mutableStateOf(false) }
    var packMessage by remember { mutableStateOf<String?>(null) }
    var cityItems by remember { mutableStateOf<List<PackItem>>(emptyList()) }
    var sheetItems by remember { mutableStateOf<List<PackItem>>(emptyList()) }
    var diskBytes by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        launch { cities.refreshCatalogue() }
        launch { sheets.refreshCatalogue() }
    }
    LaunchedEffect(citiesRev, sheetsRev, cityLoading, sheetLoading, state.clearingCache) {
        val loaded = withContext(Dispatchers.IO) {
            Triple(cities.shelf(), sheets.shelf(), cities.diskBytes() + sheets.diskBytes() + Dresses.of(context).diskBytes())
        }
        cityItems = loaded.first
        sheetItems = loaded.second
        diskBytes = loaded.third
    }

    val usedLabel = if (diskBytes > 0L) "${formatMb(diskBytes)} in offline packs · up to 96 MB cached" else "Up to 96 MB on this phone"
    Note(
        state.cacheClearStatus ?: packMessage ?: usedLabel,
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

    if (cityItems.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        WebText("City scenes", 16f, weight = 600)
        Note("Download before a trip so painted cities open offline.")
        Spacer(Modifier.height(4.dp))
        for (item in cityItems) {
            PackShelfRow(
                item = item,
                onDownload = {
                    packMessage = null
                    scope.launch {
                        val res = cities.download(item.id)
                        if (res != Fetched.Here) packMessage = packFailure(item.name, res)
                    }
                },
                onRemove = {
                    packMessage = null
                    scope.launch { cities.remove(item.id) }
                },
            )
        }
    }

    if (sheetItems.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        WebText("Regional landscapes", 16f, weight = 600)
        Note("Painted woodblock regions outside city skylines.")
        Spacer(Modifier.height(4.dp))
        for (item in sheetItems) {
            PackShelfRow(
                item = item,
                onDownload = {
                    packMessage = null
                    scope.launch {
                        val res = sheets.download(item.id)
                        if (res != Fetched.Here) packMessage = packFailure(item.name, res)
                    }
                },
                onRemove = {
                    packMessage = null
                    scope.launch { sheets.remove(item.id) }
                },
            )
        }
    }

    if (confirmClearCache)
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("Clear downloaded data?") },
            text = { Text("Saved weather, offline scenes, and map images will need to download again.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearCache = false
                        packMessage = null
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
}

@Composable
private fun PackShelfRow(item: PackItem, onDownload: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            WebText(item.name, 15.5f, weight = 540)
            val detail = when (item.status) {
                PackStatus.BuiltIn -> "${formatMb(item.bytes)} · built in"
                PackStatus.Kept -> "${formatMb(item.bytes)} · on this phone"
                PackStatus.Downloading -> "Downloading ${formatMb(item.bytes)}…"
                PackStatus.Available -> formatMb(item.bytes)
            }
            WebText(detail, 13.5f, color = Wx.colors.inkSoft)
        }
        when (item.status) {
            PackStatus.BuiltIn -> Unit
            PackStatus.Downloading -> PillAction("Saving…", enabled = false) {}
            PackStatus.Kept -> PillAction("Remove", Modifier.testTag("remove_pack_${item.id}"), onClick = onRemove)
            PackStatus.Available -> PillAction("Download", Modifier.testTag("download_pack_${item.id}"), onClick = onDownload)
        }
    }
}

private fun formatMb(bytes: Long): String =
    if (bytes >= 1_000_000L) String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    else "${(bytes / 1_000L).coerceAtLeast(1)} KB"

private fun packFailure(name: String, result: Fetched): String = when (result) {
    Fetched.Offline -> "Offline — couldn't download $name"
    Fetched.NoRoom -> "Not enough free storage for $name"
    Fetched.Metered -> "Metered data limit reached for $name"
    else -> "Couldn't download $name right now"
}

@Composable
internal fun Credits() {
    Note(
        "No account and no analytics. Your places and settings stay on this phone and are left out of Android backup."
    )
    Note(
        "Forecasts send coordinates to your weather server. Maps load from their own providers. Background location and notifications stay off until you turn them on in Alerts."
    )
    Note(
        "Weather: NOAA. Radar: NOAA and LibreWXR. Map: OpenFreeMap and OpenStreetMap. City scenes: OpenStreetMap contributors, ODbL 1.0. Adapted from SREF Viewer. App: MIT. Typeface: Texturina by Omnibus-Type, SIL OFL, with changes; Old Standard by Alexey Kryukov, SIL OFL. MapLibre: BSD."
    )
}

/** Asks for a new name of the place [id], which is called [name] now. */
@Composable
internal fun RenamePlace(model: WxViewModel, id: String, name: String, onClose: () -> Unit) {
    var newName by rememberSaveable(id) { mutableStateOf(name) }
    AlertDialog(
        onDismissRequest = { onClose() },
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
                        onClose()
                    }
                },
                enabled = newName.isNotBlank(),
                modifier = Modifier.testTag("confirm_rename_place"),
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = { onClose() }) { Text("Cancel") } },
    )
}
