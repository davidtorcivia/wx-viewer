package zone.disinfo.wx.ui.city

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The place of Details: the facts of [stop] on a sheet of paper over the foot of the page. */
@Composable
internal fun BoxWithConstraintsScope.DetailsSheet(lie: PageLie, stop: PageStop, onClose: () -> Unit) {
    val density = LocalDensity.current
    Column(
        Modifier.align(Alignment.BottomStart).width(lie.room.dp).heightIn(max = (lie.height * .8f).dp).background(PAPER).verticalScroll(rememberScrollState())
            .padding(start = lie.left.dp, end = lie.left.dp, top = 20.dp, bottom = (lie.bottom + 12).dp),
    ) {
        SheetHead(lie, stop.title, onClose)
        for (fact in stop.facts) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween) {
            BasicText(fact.name, style = lie.style(density, 15.5f * lie.letters, 460, 20 * lie.letters).copy(SUMI))
            BasicText(fact.says, style = lie.style(density, 15.5f * lie.letters, 600, 20 * lie.letters).copy(SUMI))
        }
    }
}

/** The title of a sheet, and Close. */
@Composable
internal fun SheetHead(lie: PageLie, title: String, onClose: () -> Unit) {
    val density = LocalDensity.current
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        BasicText(title, Modifier.weight(1f).semantics { heading() }, lie.style(density, 24 * lie.letters, 580, 30 * lie.letters, -.01f).copy(SUMI))
        Box(Modifier.heightIn(min = 48.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClose), Alignment.Center) {
            BasicText("Close", style = lie.tabStyle(density, true).copy(SUMI))
        }
    }
}
