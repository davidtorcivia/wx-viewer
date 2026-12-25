package zone.disinfo.wx

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.LinkAnnotation

/** Taps the word of a sentence that holds [part], as a finger does that opens its choices. */
internal fun SemanticsNodeInteraction.tapWord(part: String) = performScrollTo().performFirstLinkClick {
    (it.item as? LinkAnnotation.Clickable)?.tag?.replace('\u00a0', ' ')?.contains(part) == true
}
