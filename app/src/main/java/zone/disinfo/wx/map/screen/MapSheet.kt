package zone.disinfo.wx.map.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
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

/** Behind the ©: where all of it comes from, what the colours mean, the other maps, the speed, and the places. */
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
    val hand = Survey.now
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = hand.paper,
        contentColor = hand.ink,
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
            Head("Sources")
            Text(credits, style = webTextStyle(14f, BODY_WEIGHT, 20f).copy(color = hand.soft))
            Head("Colors")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((name, color) in if (hand.night) coloursByNight else colours)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(18.dp, 13.dp).background(color).border(.7.dp, hand.soft))
                        WebText(name, 14f, color = hand.soft)
                    }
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
            WebText("These also show the numbers, the scales of color, and the next 36 hours and 3½ days.", 14f, color = hand.soft)
            Head("Speed of the rain")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                listOf("Full", "Half", "Quarter").forEachIndexed { i, name ->
                    Door(name, chosen = i == speed, onClick = { onSpeed(i) })
                }
            }
            Head("Places")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (p in doors.places)
                    Door(
                        if (p.isCurrent) "Here" else p.name.substringBefore(','),
                        chosen = p.id == place.id,
                        onClick = leave { doors.onPlace(p) },
                    )
            }
            Door("Use my location", Modifier.testTag("map_locate"), onClick = leave(doors.onLocate))
        }
    }
}

@Composable
private fun Head(text: String) =
    WebText(text, 20f, 600, Modifier.padding(top = 16.dp).semantics { heading() }, Survey.now.ink)

@Composable
private fun Door(text: String, modifier: Modifier = Modifier, chosen: Boolean? = null, onClick: () -> Unit) {
    val tap =
        if (chosen == null) Modifier.clickable(role = Role.Button, onClick = onClick)
        else Modifier.selectable(chosen, role = Role.RadioButton, onClick = onClick)
    Box(modifier.then(tap).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            text,
            style = webTextStyle(17f, if (chosen == true) 640 else BODY_WEIGHT).copy(
                color = Survey.now.ink,
                textDecoration = if (chosen == true) TextDecoration.Underline else null,
            ),
        )
    }
}

/** What the brush makes of each step on a wide even field, measured on the painted sheet. */
private val colours =
    listOf(
        "Light rain" to Color(0xffdce1cc),
        "Rain" to Color(0xffb6cdb2),
        "Heavy rain" to Color(0xff97b083),
        "Very heavy rain" to Color(0xffc35657),
        "Snow" to Color(0xff9fb7ca),
        "Very heavy snow" to Color(0xff5f86b6),
        "Ice" to Color(0xffbc9eb3),
    )

/** The same steps in the print of the night. */
private val coloursByNight =
    listOf(
        "Light rain" to Color(0xff305165),
        "Rain" to Color(0xff3e6b6b),
        "Heavy rain" to Color(0xff51866d),
        "Very heavy rain" to Color(0xffa92e2a),
        "Snow" to Color(0xff7c9eb8),
        "Very heavy snow" to Color(0xffa7b6c2),
        "Ice" to Color(0xff87789f),
    )

private val credits: AnnotatedString = buildAnnotatedString {
    fun link(text: String, url: String) =
        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)))) { append(text) }
    append("Rain and snow: NOAA MRMS and NEXRAD. Up to the newest scan the map shows what the radar saw, filled in between scans. ")
    append("The dotted hour after it is a forecast from the movement of the rain. Ruled ground has no radar; it may be wet there.\n")
    append("Warnings: National Weather Service. Air near freezing, for the word on sleet: NOAA RTMA.\n")
    append("Wind and temperature: NOAA RTMA until now, RRFS for the dotted hour.\n")
    append("Land: ")
    link("© OpenStreetMap contributors", "https://www.openstreetmap.org/copyright")
    append(", ")
    link("© OpenMapTiles", "https://openmaptiles.org")
    append(", ")
    link("OpenFreeMap", "https://openfreemap.org")
    append(". Drawn by MapLibre.\n")
    append("Letters: Old Standard by Alexey Kryukov, SIL OFL.")
}
