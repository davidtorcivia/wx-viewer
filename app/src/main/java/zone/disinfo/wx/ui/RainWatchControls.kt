package zone.disinfo.wx.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity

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
