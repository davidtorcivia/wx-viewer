package zone.disinfo.wx.ui.city

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.city.press.CityFacts

/** The names of the places, and the signs for search and settings. */
@Composable
internal fun PlacesRow(lie: PageLie, doors: PageDoors, ink: Color) {
    val density = LocalDensity.current
    Row(
        Modifier.offset(y = lie.names.dp).width(lie.room.dp).requiredHeight((22 * lie.letters).dp).padding(start = lie.left.dp, end = lie.left.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy((.06f * lie.room).dp)) {
            for (place in doors.places) {
                val chosen = place.id == doors.here.id
                BasicText(
                    pageName(place), Modifier.selectable(chosen, remember { MutableInteractionSource() }, null, role = Role.Tab) { doors.onPlace(place) },
                    lie.nameStyle(density, chosen).copy(ink), softWrap = false,
                )
            }
        }
        Sign("Find a place", ink, (.053f * lie.room), doors.onSearch) {
            drawCircle(ink, 6.3f, Offset(9.5f, 9.5f), style = Stroke(1.6f))
            stroke(ink, 14.3f, 14.3f, 19.5f, 19.5f)
        }
        Sign("Settings", ink, (.053f * lie.room), doors.onSettings) {
            stroke(ink, 2f, 7f, 12.6f, 7f)
            stroke(ink, 18.6f, 7f, 20f, 7f)
            drawCircle(ink, 2.8f, Offset(15.6f, 7f), style = Stroke(1.6f))
            stroke(ink, 2f, 15f, 3.4f, 15f)
            stroke(ink, 9.4f, 15f, 20f, 15f)
            drawCircle(ink, 2.8f, Offset(6.4f, 15f), style = Stroke(1.6f))
        }
    }
}

private fun DrawScope.stroke(ink: Color, x: Float, y: Float, toX: Float, toY: Float) = drawLine(ink, Offset(x, y), Offset(toX, toY), 1.6f, StrokeCap.Round)

/** A drawn sign of 22 dp; [draw] draws on a sheet of 22 x 22. */
@Composable
private fun Sign(name: String, ink: Color, before: Float, onClick: () -> Unit, draw: DrawScope.() -> Unit) {
    Box(
        Modifier.padding(start = before.dp).size(22.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name },
    ) {
        Canvas(Modifier.size(22.dp)) { scale(density, density, Offset.Zero, draw) }
    }
}

/** Date or warning, headline and small line. They say nothing to screen readers: the page says it all as one sentence. */
@Composable
internal fun Words(lie: PageLie, city: CityFacts?, stop: PageStop, warning: PageWarning?, ink: Color, onWarning: () -> Unit) {
    val density = LocalDensity.current
    val wide = Modifier.width((lie.room - 2 * lie.left).dp)
    if (warning != null) BasicText(
        warning.says, Modifier.offset(lie.left.dp, lie.date(city).dp).then(wide).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Read the warning", onClick = onWarning),
        lie.dateStyle(density).copy(ink), maxLines = 1,
    )
    else stop.date?.let { BasicText(it, Modifier.offset(lie.left.dp, lie.date(city).dp).clearAndSetSemantics {}, lie.dateStyle(density).copy(ink)) }
    BasicText(stop.headline.joinToString("\n"), Modifier.offset(lie.left.dp, lie.lead(city).dp).then(wide).clearAndSetSemantics {}, lie.leadStyle(density).copy(ink))
    val line = stop.line
    if (!lie.low && line != null) BasicText(
        line, Modifier.offset(lie.left.dp, (lie.lead(city) + 2 * lie.leadLine + lie.lineAir).dp).then(wide).clearAndSetSemantics {}, lie.lineStyle(density).copy(ink),
    )
}

/** One line over the strip, and behind it what can be done. */
@Composable
internal fun Notice(lie: PageLie, notice: PageNotice, ink: Color) {
    val density = LocalDensity.current
    Row(Modifier.offset(lie.left.dp, (lie.foot - 48).dp).requiredHeight(48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        BasicText(notice.says, style = lie.lineStyle(density).copy(ink))
        for ((name, act) in notice.actions) BasicText(name, Modifier.clickable(role = Role.Button, onClick = act), lie.dateStyle(density).copy(ink))
    }
}
