package zone.disinfo.wx.map.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.ui.BODY_WEIGHT
import zone.disinfo.wx.ui.WebText
import zone.disinfo.wx.ui.radarOverlays
import zone.disinfo.wx.ui.webTextStyle

/** Behind the one mark: the ways out of the map, the other maps, and where all of it comes from. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MapSheet(
    place: Place,
    doors: MapDoors,
    onLayer: (String) -> Unit,
    speed: Int,
    onSpeed: (Int) -> Unit,
    onAgain: (() -> Unit)?,
    onClose: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Survey.paper,
        contentColor = Survey.ink,
        tonalElevation = 0.dp,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 22.dp, end = 22.dp, bottom = 22.dp)
                .testTag("map_sheet"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            fun leave(to: () -> Unit) = {
                onClose()
                to()
            }
            if (onAgain != null) Door("Try again", onClick = leave(onAgain))
            Head("Places")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (p in doors.places)
                    Door(
                        if (p.isCurrent) "Here" else p.name.substringBefore(','),
                        chosen = p.id == place.id,
                        onClick = leave { doors.onPlace(p) },
                    )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Door("Find a place", Modifier.testTag("map_search"), onClick = leave(doors.onSearch))
                Door("Use my location", Modifier.testTag("map_locate"), onClick = leave(doors.onLocate))
                Door("Settings", Modifier.testTag("map_settings"), onClick = leave(doors.onSettings))
            }
            Head("Other maps")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for ((id, name) in radarOverlays)
                    Door(
                        if (id == "radar") "Radar in colors" else name,
                        Modifier.testTag("map_layer_$id"),
                        onClick = leave { onLayer(id) },
                    )
            }
            WebText("These also show the numbers, the scales of color, and the next 36 hours and 3½ days.", 14f, color = Survey.soft)
            Head("Speed of the rain")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                listOf("Full", "Half", "Quarter").forEachIndexed { i, name ->
                    Door(name, chosen = i == speed, onClick = { onSpeed(i) })
                }
            }
            Head("Sources")
            Text(credits, style = webTextStyle(14f, BODY_WEIGHT, 20f).copy(color = Survey.soft))
        }
    }
}

@Composable
private fun Head(text: String) =
    WebText(text, 20f, 600, Modifier.padding(top = 16.dp).semantics { heading() }, Survey.ink)

@Composable
private fun Door(text: String, modifier: Modifier = Modifier, chosen: Boolean? = null, onClick: () -> Unit) {
    val tap =
        if (chosen == null) Modifier.clickable(role = Role.Button, onClick = onClick)
        else Modifier.selectable(chosen, role = Role.RadioButton, onClick = onClick)
    Box(modifier.then(tap).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            text,
            style = webTextStyle(17f, if (chosen == true) 640 else BODY_WEIGHT).copy(
                color = Survey.ink,
                textDecoration = if (chosen == true) TextDecoration.Underline else null,
            ),
        )
    }
}

private val credits: AnnotatedString = buildAnnotatedString {
    fun link(text: String, url: String) =
        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)))) { append(text) }
    append("Rain and snow: NOAA MRMS and NEXRAD. Up to the newest scan the map shows what the radar saw, filled in between scans. ")
    append("The dotted hour after it is a forecast from the movement of the rain. Ruled ground has no radar; it may be wet there.\n")
    append("Warnings: National Weather Service. Weather at a spot: NOAA RTMA.\n")
    append("Land: ")
    link("© OpenStreetMap contributors", "https://www.openstreetmap.org/copyright")
    append(", ")
    link("© OpenMapTiles", "https://openmaptiles.org")
    append(", ")
    link("OpenFreeMap", "https://openfreemap.org")
    append(". Drawn by MapLibre.\n")
    append("Letters: Old Standard by Alexey Kryukov, SIL OFL.")
}
