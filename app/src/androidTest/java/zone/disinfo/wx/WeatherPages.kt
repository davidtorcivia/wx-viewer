package zone.disinfo.wx

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.Assert.assertTrue
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.ui.city.pageName

/** Two that have the picture of a city, and two that are far from every city of the catalogue and have that of their land. CitiesTest and SheetsTest hold them to the catalogues in the app. */
internal const val BOSTON_LAT = 42.3601
internal const val BOSTON_LON = -71.0589
internal const val LOS_ANGELES_LAT = 34.0522
internal const val LOS_ANGELES_LON = -118.2437
internal const val BOZEMAN_LAT = 45.6770
internal const val BOZEMAN_LON = -111.0429
internal const val PUEBLO_LAT = 38.2544
internal const val PUEBLO_LON = -104.6091

/** For whoever tests with one place and wants no city. */
internal val PUEBLO = Place("pueblo", "Pueblo, CO", PUEBLO_LAT, PUEBLO_LON)

/** The city page shows once that its hours can be turned. Here nobody turns them. */
internal fun cityPageHasNodded(context: Context) {
    assertTrue(context.getSharedPreferences("city_page", Context.MODE_PRIVATE).edit().putBoolean("nodded", true).commit())
}

/** The hours of the page are one thing with a value. What it says of now is what the page has printed, number included. */
private fun cityPage(place: Place) =
    hasContentDescription(pageName(place)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

private fun saysNow(degrees: Int) = SemanticsMatcher("says that it is $degrees degrees now") {
    it.config.getOrNull(SemanticsProperties.StateDescription)?.startsWith("Now, $degrees degrees.") == true
}

/** Whether the page of [place] is the one that is open, with [degrees] as the temperature of now. */
internal fun ComposeTestRule.shows(place: Place, degrees: Int): Boolean {
    fun count(what: SemanticsMatcher) = onAllNodes(what).fetchSemanticsNodes().size
    return count(cityPage(place)) == 1 && count(cityPage(place) and saysNow(degrees)) == 1
}

/** The page writes its words aside and then takes them over, so it is waited for. */
internal fun ComposeTestRule.assertShows(place: Place, degrees: Int, millis: Long = 5_000) {
    runCatching { waitUntil(millis) { shows(place, degrees) } }
    waitForIdle()
    assertTrue("${place.name} does not show $degrees degrees on its page, but: ${weatherOf(place)}", shows(place, degrees))
}

/** What the page of [place] says of the hour or day it stands on; null while it is not the one that is open. */
internal fun ComposeTestRule.weatherOf(place: Place): String? =
    onAllNodes(cityPage(place)).fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)

/** The hours of [place] as the one thing that a finger turns. */
internal fun ComposeTestRule.hoursOf(place: Place) = onNode(cityPage(place))
