package zone.disinfo.wx

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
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
