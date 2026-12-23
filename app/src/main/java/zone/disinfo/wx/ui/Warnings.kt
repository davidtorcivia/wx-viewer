package zone.disinfo.wx.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.data.*

private class WarningLook(val fill: Color, val text: Color, val outline: Color?)

/** Filled red, filled amber, or outlined. The title always says which it is in words. */
@Composable
@ReadOnlyComposable
private fun warningLook(warning: OfficialAlert): WarningLook {
    val c = Wx.colors
    return when (warning.severity.lowercase()) {
        "extreme",
        "severe" -> WarningLook(c.warningFill, c.onWarning, null)
        "moderate" -> WarningLook(c.watchFill, c.onWatch, null)
        else -> WarningLook(c.paper, c.ink, c.advisory)
    }
}

internal fun severityRank(warning: OfficialAlert): Int =
    when (warning.severity.lowercase()) {
        "extreme" -> 0
        "severe" -> 1
        "moderate" -> 2
        "minor" -> 3
        else -> 4
    }

private fun OfficialAlert.headline() = title.substringBefore(" issued ")

private fun until(end: Long, zone: String, units: DisplayUnits, now: Long): String =
    if (weatherDate(end, zone) == weatherDate(now, zone)) "until ${units.timeOf(end, zone)} today"
    else "until ${clock(end, zone, "EEE")} ${units.timeOf(end, zone)}"

/** One line above everything else, for the most serious warning in force. */
@Composable
internal fun WarningRibbon(
    warnings: List<OfficialAlert>,
    zone: String,
    units: DisplayUnits,
    now: Long,
    onOpen: () -> Unit,
) {
    val worst = warnings.minBy(::severityRank)
    val look = warningLook(worst)
    val more = warnings.size - 1
    Row(
        Modifier.fillMaxWidth()
            .background(look.fill)
            .then(look.outline?.let { Modifier.border(1.dp, it) } ?: Modifier)
            .clickable(role = Role.Button, onClickLabel = "Read the warning", onClick = onOpen)
            .testTag("hero_warning")
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(22.dp), tint = look.text)
        Column(Modifier.weight(1f)) {
            WebText(worst.headline(), 18f, 72f, 760, color = look.text, lineHeight = 22f)
            worst.expiresAt?.let {
                val phrase = until(it, zone, units, now).replaceFirstChar { c -> c.uppercase() }
                WebText(phrase, 13f, 96f, 500, color = look.text, lineHeight = 17f)
            }
        }
        if (more > 0) WebText("+$more more", 14f, 80f, 700, color = look.text)
    }
}

private val leadIn = Regex("^\\s*(?:\\*\\s*)?([A-Z][A-Z ]*?)\\.\\.\\.([\\s\\S]*)$")
private val boilerplate = Regex("^The National Weather Service .* has issued an?$")

/** Splits the bulletin into its own labelled parts: WHAT, WHERE, WHEN, IMPACTS. */
internal fun warningParts(description: String): List<Pair<String, String>> =
    description.split(Regex("\\n\\s*\\n")).mapNotNull { chunk ->
        val match = leadIn.find(chunk)
        val text =
            (match?.groupValues?.get(2) ?: chunk)
                .replace(Regex("^\\s*\\*\\s*"), "")
                .replace(Regex("\\s*\\n\\s*"), " ")
                .trim()
        if (text.isBlank() || boilerplate.matches(text)) null
        else match?.groupValues?.get(1).orEmpty() to text
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WarningCard(warning: OfficialAlert, zone: String, units: DisplayUnits, now: Long) {
    var expanded by rememberSaveable(warning.id) { mutableStateOf(false) }
    val look = warningLook(warning)
    val shape = RoundedCornerShape(12.dp)
    val parts = remember(warning.description) { warningParts(warning.description) }
    val lead = parts.firstOrNull { it.first == "WHAT" } ?: parts.firstOrNull()
    val rest = parts.filter { it !== lead }
    val action =
        if (rest.isEmpty()) Modifier
        else
            Modifier.clickable(role = Role.Button) { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
    Column(
        Modifier.fillMaxWidth()
            .background(look.fill, shape)
            .then(look.outline?.let { Modifier.border(1.5.dp, it, shape) } ?: Modifier)
            .then(action)
            .testTag("warning_${warning.id}")
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WebText(warning.headline(), 22f, 70f, 800, Modifier.alignByBaseline(), look.text)
                warning.expiresAt?.let {
                    WebText(
                        until(it, zone, units, now),
                        14f,
                        weight = 500,
                        modifier = Modifier.alignByBaseline(),
                        color = look.text,
                    )
                }
            }
            if (rest.isNotEmpty())
                CardExpansionHint(
                    expanded,
                    look.text,
                    Modifier.padding(start = 8.dp, top = 6.dp).testTag("warning_hint_${warning.id}"),
                )
        }
        lead?.let {
            WebText(it.second, 15f, modifier = Modifier.padding(top = 8.dp), color = look.text, lineHeight = 21f)
        }
        val easing = CubicBezierEasing(.2f, .8f, .2f, 1f)
        AnimatedVisibility(
            expanded && rest.isNotEmpty(),
            enter = expandVertically(tween(350, easing = easing)),
            exit = shrinkVertically(tween(350, easing = easing)),
        ) {
            Column(Modifier.testTag("warning_detail_${warning.id}")) {
                rest.forEach { (label, text) ->
                    if (label.isNotBlank())
                        WebText(
                            label.lowercase().replaceFirstChar { it.uppercase() },
                            13f,
                            96f,
                            720,
                            Modifier.padding(top = 12.dp),
                            look.text,
                        )
                    WebText(
                        text,
                        14f,
                        modifier = Modifier.padding(top = if (label.isBlank()) 10.dp else 1.dp),
                        color = look.text,
                        lineHeight = 20.3f,
                    )
                }
            }
        }
    }
}
