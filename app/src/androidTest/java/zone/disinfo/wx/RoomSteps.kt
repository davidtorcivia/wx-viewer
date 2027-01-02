package zone.disinfo.wx

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.LinkAnnotation

/** Taps the word of a sentence that holds [part], as a finger does that opens its choices. */
internal fun SemanticsNodeInteraction.tapWord(part: String) = performScrollTo().performFirstLinkClick {
    (it.item as? LinkAnnotation.Clickable)?.tag?.replace('\u00a0', ' ')?.contains(part) == true
}

/** The kinds of alerts lie in a row that is pulled, or, where the phone is tall enough, whole in a list that has nothing to pull. Either way it must be seen. */
internal fun SemanticsNodeInteraction.broughtIntoView(): SemanticsNodeInteraction {
    val isPulled = generateSequence(fetchSemanticsNode().parent) { it.parent }.any { SemanticsActions.ScrollBy in it.config }
    return (if (isPulled) performScrollTo() else this).assertIsDisplayed()
}

/**
 * The plain radar with its layers, hours and legend lies behind the painted map, which is what the sign of the radar opens: its © shows the other maps, and the one that is chosen there
 * comes. [layer] as RadarScreen names it.
 */
internal fun ComposeTestRule.openPlainRadar(layer: String = "radar") {
    openPaintedMap()
    onNodeWithTag("map_mark").performClick()
    // The sheet is a window of its own, which a slow phone puts up a moment after the tap.
    awaitTag("map_sheet")
    onNodeWithTag("map_layer_$layer").performScrollTo().performClick()
    awaitTag("radar_field")
}

/** From any page; it is also where the sign of the radar leads from the plain radar. */
internal fun ComposeTestRule.openPaintedMap() {
    onNodeWithTag("tab_radar").performClick()
    awaitTag("map_mark")
    onNodeWithTag("tab_radar").assertIsSelected()
    onNodeWithTag("radar_field").assertDoesNotExist()
}

internal fun ComposeTestRule.awaitTag(tag: String, millis: Long = 20_000) =
    waitUntil(millis) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
