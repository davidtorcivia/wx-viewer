package zone.disinfo.wx.ui.city

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** The place of Ten days: all days on one wall; one of them, touched, is travelled to. */
@Composable
internal fun TenDays(lie: PageLie, story: PageStory, onClose: () -> Unit, onDay: (PageDay) -> Unit) {
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize().background(PAPER).verticalScroll(rememberScrollState()).padding(start = lie.left.dp, end = lie.left.dp, top = lie.names.dp, bottom = (lie.bottom + 12).dp)) {
        SheetHead(lie, "Ten days", onClose)
        for (day in story.days) Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onDay(day) }.padding(vertical = 14.dp), Arrangement.SpaceBetween) {
            BasicText(listOfNotNull(day.name, day.says).joinToString(": "), style = lie.style(density, 15.5f * lie.letters, 460, 20 * lie.letters).copy(SUMI))
            BasicText(listOfNotNull(day.high, day.low).joinToString(" ") { "$it°" }, style = lie.style(density, 15.5f * lie.letters, 600, 20 * lie.letters).copy(SUMI))
        }
    }
}
