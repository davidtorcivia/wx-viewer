package zone.disinfo.wx.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import zone.disinfo.wx.alerts.RadarRainAlerts
import zone.disinfo.wx.alerts.RainWatchController
import zone.disinfo.wx.data.AppSettings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RainWatchControls(settings: AppSettings) {
    val context = LocalContext.current
    val state by RainWatchController.state.collectAsStateWithLifecycle()
    // A blocker reported by the last attempt may be fixed by the next settings change.
    var error by remember(settings) { mutableStateOf<String?>(null) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    val noLiveTypes = settings.alerts.types.none { it in RadarRainAlerts.types }
    Column(Modifier.fillMaxWidth().testTag("rain_watch_controls")) {
        SectionHeading("Rain watch", rule = true)
        Note(
            "Checks radar every 2 to 5 minutes for the next hour, screen on or off, then stops.",
            Modifier.padding(top = 4.dp, bottom = 6.dp),
        )
        val status = compactWatchSummary(state.summary)
        if (status != "Off")
            WebText(
                if (state.active)
                    "$status. Ends at ${settings.displayUnits.timeOf(state.expiresAt)}."
                else status,
                weight = 600,
                modifier = Modifier.padding(vertical = 4.dp).testTag("rain_watch_status"),
            )
        error
            ?.takeUnless { it == state.summary }
            ?.let { Note(it, Modifier.padding(vertical = 4.dp), error = true) }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.active)
                PillAction("Stop rain watch", Modifier.testTag("stop_rain_watch")) {
                    RainWatchController.stop(context)
                    error = null
                }
            else
                Button(
                    onClick = {
                        val activity = context.findActivity()
                        error =
                            if (activity == null) "Open the app to start rain watch"
                            else RainWatchController.start(activity)
                    },
                    enabled = settings.alerts.enabled && !noLiveTypes,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            disabledContainerColor = Wx.colors.sunk,
                            disabledContentColor = Wx.colors.inkSoft,
                        ),
                    modifier = Modifier.testTag("start_rain_watch"),
                ) {
                    WebText("Start rain watch", weight = 600, color = LocalContentColor.current)
                }
            TextButton(
                onClick = { showInfo = !showInfo },
                modifier = Modifier.testTag("rain_watch_info"),
            ) {
                WebText(if (showInfo) "Hide info" else "Info", weight = 600)
            }
        }
        if (!state.active && (!settings.alerts.enabled || noLiveTypes))
            Note(
                if (!settings.alerts.enabled) "Turn on weather notifications first."
                else "Choose at least one kind under Live radar first."
            )
        if (showInfo)
            Column(
                Modifier.padding(top = 4.dp).testTag("rain_watch_details"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Note(
                    "Watches for the kinds chosen under Live radar: about every 2 minutes when rain or snow is near or radar is missing, every 5 when the next two hours look dry. It keeps checking with the screen off, which uses some battery. A lost network connection can still delay checks."
                )
                Note(
                    "Uses the places chosen under Where and sends their coordinates to your weather server. It never asks for a new position. Your last one counts for 6 hours, or 30 minutes if alerts follow you."
                )
                Note(
                    "Ends early if you press Stop here or in its notification, change alert settings, or quiet hours begin. It keeps going if you swipe the app away. If Android closes the app itself, the watch ends and does not restart."
                )
            }
    }
}

/** Remove routine counts, while keeping failed, stale and skipped-target details visible. */
internal fun compactWatchSummary(summary: String): String {
    when (summary) {
        "Rain watch is off" -> return "Off"
        "Rain watch stopped" -> return "Stopped"
        "Starting rain watch…" -> return "Starting…"
        "Rain watch finished after one hour" -> return "Finished after one hour"
    }
    val headline = summary.substringBefore(". ")
    val short =
        when {
            headline.startsWith("Dry two-hour outlook;") -> "Watching. Dry for now"
            headline.startsWith("Watching live precipitation") -> "Watching for rain and snow"
            headline.startsWith("Live data unavailable;") -> "Radar is missing. Trying again"
            else -> return summary
        }
    val details =
        summary.substringAfter(". ", "").split(". ").mapNotNull {
            when {
                it.isBlank() -> null
                it.startsWith("Checked ") ->
                    it.substringAfter("; ", "").takeIf { count ->
                        count.isNotBlank() && !count.startsWith("0 ")
                    }
                else -> it
            }
        }
    return (listOf(short) + details).joinToString(". ")
}

internal fun Context.findActivity(): ComponentActivity? =
    when (this) {
        is ComponentActivity -> this
        is ContextWrapper -> if (baseContext !== this) baseContext.findActivity() else null
        else -> null
    }
