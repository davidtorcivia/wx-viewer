package zone.disinfo.wx.ui.city

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.min

/** The place of Details: the facts of an hour or a day on a sheet of paper. [PageView] lays it over the foot and pulls it up; it is as high as its facts need. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailsSheet(lie: PageLie, of: () -> PageStop, fibres: Brush?, onClose: () -> Unit) {
    val stop = of()
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth().semantics { paneTitle = stop.title }.drawBehind { paper(CARD, fibres); drawRect(SUMI, size = size.copy(height = this.density)) }
            // A sheet that is wholly seen is pulled by a finger like the page.
            .verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(start = lie.left.dp, end = lie.left.dp, top = 20.dp, bottom = 12.dp),
    ) {
        SheetHead(lie, stop.title, onClose)
        // What does not fit beside its name goes under it.
        for (fact in stop.facts) FlowRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween) {
            BasicText(PageLie.glued(fact.name), Modifier.padding(end = 16.dp), lie.style(density, Face.FACT, 20 * lie.letters).copy(SUMI))
            BasicText(PageLie.glued(fact.says), style = lie.style(density, Face.VALUE, 20 * lie.letters).copy(SUMI))
        }
    }
}

/** The title of a sheet, and Close. */
@Composable
internal fun SheetHead(lie: PageLie, title: String, onClose: () -> Unit) {
    val density = LocalDensity.current
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        // Large, but no word of it is ever broken.
        val size = min(Face.HEAD.size * lie.letters, (lie.width - lie.panel) * .085f)
        BasicText(PageLie.glued(title), Modifier.weight(1f).padding(end = 12.dp).semantics { heading() }, lie.style(density, Face.HEAD, size * 1.17f, size).copy(SUMI))
        Box(Modifier.heightIn(min = 48.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClose), Alignment.Center) {
            BasicText("Close", style = lie.style(density, Face.LINK, 20 * lie.letters).copy(SUMI))
        }
    }
}
