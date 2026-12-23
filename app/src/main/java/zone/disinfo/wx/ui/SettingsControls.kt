package zone.disinfo.wx.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import zone.disinfo.wx.WxState

/** Page title with one text action, flush with both margins. */
@Composable
internal fun PageTitle(title: String, action: String, modifier: Modifier, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WebText(
            title,
            size = 34f,
            width = 56f,
            weight = 800,
            modifier = Modifier.weight(1f),
            lineHeight = 40f,
        )
        // The offset lines the label, not its touch padding, up with the margin.
        TextButton(onClick = onAction, modifier = Modifier.offset(x = 12.dp).then(modifier)) {
            WebText(action, 15f, weight = 650)
        }
    }
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    WebText(
        text,
        13f,
        modifier = modifier,
        color = if (error) MaterialTheme.colorScheme.error else Wx.colors.inkSoft,
        lineHeight = 18.5f,
    )
}

/** Outlined pill for the action that fixes or refreshes the row above it. */
@Composable
internal fun PillAction(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.padding(top = 4.dp).then(modifier),
        enabled = enabled,
        border = BorderStroke(1.dp, if (enabled) Wx.colors.edge else Wx.colors.rule),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
    ) {
        WebText(
            text,
            weight = 600,
            color = if (enabled) Wx.colors.ink else Wx.colors.inkSoft,
        )
    }
}

@Composable
fun SwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    enabled: Boolean = true,
    tag: String = "",
) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChecked,
            )
            .testTag(tag)
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            WebText(
                title,
                size = 15.5f,
                weight = 600,
                color = if (enabled) Wx.colors.ink else Wx.colors.inkSoft,
            )
            if (detail.isNotBlank()) Note(detail)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors =
                SwitchDefaults.colors(
                    uncheckedThumbColor = Wx.colors.edge,
                    uncheckedBorderColor = Wx.colors.edge,
                    uncheckedTrackColor = Wx.colors.paper,
                ),
        )
    }
}

/** One choice out of a few, with its label beside it or, when space runs out, above it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsChoiceRow(
    label: String,
    choices: List<Pair<String, String>>,
    selectedValue: String,
    tag: (String) -> String,
    detail: String = "",
    onSelect: (String) -> Unit,
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (label.isNotBlank())
            Column(Modifier.padding(end = 12.dp)) {
                WebText(label, 15.5f, weight = 600)
                if (detail.isNotBlank()) Note(detail)
            }
        FlowRow(
            Modifier.selectableGroup()
                .border(1.dp, Wx.colors.edge, RoundedCornerShape(27.dp))
                .padding(3.dp),
        ) {
            choices.forEach { (value, text) ->
                val selected = value == selectedValue
                Box(
                    Modifier.sizeIn(minWidth = 52.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .background(if (selected) Wx.colors.ink else Color.Transparent)
                        .selectable(selected, role = Role.RadioButton) { onSelect(value) }
                        .testTag(tag(value))
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    WebText(
                        text,
                        weight = 600,
                        color = if (selected) Wx.colors.paper else Wx.colors.inkSoft,
                    )
                }
            }
        }
    }
}

/** One of several kinds that can be on together. The check mark tells it from a single choice. */
@Composable
internal fun KindChip(
    label: String,
    checked: Boolean,
    tag: String,
    onChecked: (Boolean) -> Unit,
) {
    val color = if (checked) Wx.colors.paper else Wx.colors.ink
    Row(
        Modifier.heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (checked) Wx.colors.ink else Color.Transparent)
            .border(1.dp, if (checked) Wx.colors.ink else Wx.colors.edge, CircleShape)
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChecked)
            .testTag(tag)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (checked) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = color)
        WebText(label, weight = 600, color = color)
    }
}

/**
 * Moves between [stops], showing the value under the thumb while it is dragged and saving on
 * release. A stored value between stops is shown as it is until the thumb moves.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ValueSlider(
    title: String,
    value: Double,
    stops: List<Double>,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    /** Spoken name, for a title that relies on the switch above it. */
    description: String = title,
    onChange: (Double) -> Unit,
) {
    var dragged by remember(value, stops) { mutableStateOf<Int?>(null) }
    val position = dragged ?: ThresholdStops.nearest(stops, value)
    val shown = format(dragged?.let(stops::get) ?: value)
    val ink = Wx.colors.ink
    val edge = Wx.colors.edge
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    Column(modifier.fillMaxWidth()) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            WebText(
                title,
                modifier = Modifier.padding(end = 12.dp),
                color = Wx.colors.inkSoft,
            )
            WebText(shown, 18f, 66f, 720)
        }
        Slider(
            value = position.toFloat(),
            onValueChange = { dragged = it.roundToInt().coerceIn(stops.indices) },
            onValueChangeFinished = { dragged?.let { onChange(stops[it]) } },
            valueRange = 0f..stops.lastIndex.toFloat(),
            steps = stops.size - 2,
            modifier =
                Modifier.fillMaxWidth().semantics {
                    contentDescription = description
                    stateDescription = shown
                },
            interactionSource = interactions,
            thumb = {
                // The thumb sets the height of the whole touch target.
                Box(Modifier.size(22.dp, 48.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(22.dp)
                            .background(ink, CircleShape)
                            .then(
                                if (focused) Modifier.border(3.dp, Wx.colors.watchFill, CircleShape)
                                else Modifier
                            )
                    )
                }
            },
            track = { state ->
                SliderDefaults.Track(
                    state,
                    Modifier.height(3.dp),
                    colors =
                        SliderDefaults.colors(activeTrackColor = ink, inactiveTrackColor = edge),
                    drawStopIndicator = null,
                    drawTick = { _, _ -> },
                    thumbTrackGapSize = 0.dp,
                )
            },
        )
    }
}

/** Why the last attempt to find the phone failed, with the step that fixes it. */
@Composable
internal fun LocationProblem(state: WxState, onLocate: () -> Unit) {
    val message = state.locationError ?: return
    val context = LocalContext.current
    Column(
        Modifier.padding(bottom = 6.dp).testTag("location_problem"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Note(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, error = true)
        if (state.locationNeedsSettings)
            PillAction(LocationFix.APP_SETTINGS.label) { context.openAppSettings() }
        else PillAction("Try again", enabled = !state.locating, onClick = onLocate)
    }
}

internal fun Context.openAppSettings() =
    startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
    )
