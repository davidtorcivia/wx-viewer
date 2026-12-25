package zone.disinfo.wx

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.Assert.assertTrue
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.ui.city.pageName

/**
 * The app has two weather pages. Every place has a picture, so the switch for the painted pages alone decides which one it gets (AppSettings.paintedMap). A test of what every page must hold says on
 * which one it stands, and [assertShows] is red on the other one.
 */
internal enum class WeatherPage {
    /** The painted one: of a place in the circle of a city it has the picture of the city, of any other that of its land. */
    City,
    /** Of every place where the painted pages are switched off. */
    Plain,
}

/** Two that have the picture of a city, and two that are far from every city of the catalogue and have that of their land. CitiesTest and SheetsTest hold them to the catalogues in the app. */
internal const val BOSTON_LAT = 42.3601
internal const val BOSTON_LON = -71.0589
internal const val LOS_ANGELES_LAT = 34.0522
internal const val LOS_ANGELES_LON = -118.2437
internal const val DENVER_LAT = 39.7392
internal const val DENVER_LON = -104.9903
internal const val PUEBLO_LAT = 38.2544
internal const val PUEBLO_LON = -104.6091

/** For whoever tests with one place and wants no city. */
internal val PUEBLO = Place("pueblo", "Pueblo, CO", PUEBLO_LAT, PUEBLO_LON)

/** The city page shows once that its hours can be turned. Here nobody turns them. */
internal fun cityPageHasNodded(context: Context) {
    assertTrue(context.getSharedPreferences("city_page", Context.MODE_PRIVATE).edit().putBoolean("nodded", true).commit())
}

private val plainPage = hasTestTag("weather_overview")

/** The hours of the city page are one thing with a value. What it says of now is what the page has printed, number included. */
private fun cityPage(place: Place) =
    hasContentDescription(pageName(place)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

private fun saysNow(degrees: Int) = SemanticsMatcher("says that it is $degrees degrees now") {
    it.config.getOrNull(SemanticsProperties.StateDescription)?.startsWith("Now, $degrees degrees.") == true
}

/** Whether [place] stands on its [page], on no other one, with [degrees] as the temperature of now. */
internal fun ComposeTestRule.shows(page: WeatherPage, place: Place, degrees: Int): Boolean {
    fun count(what: SemanticsMatcher) = onAllNodes(what).fetchSemanticsNodes().size
    return when (page) {
        WeatherPage.City -> count(plainPage) == 0 && count(cityPage(place)) == 1 && count(cityPage(place) and saysNow(degrees)) == 1
        WeatherPage.Plain -> count(cityPage(place)) == 0 && count(plainPage) == 1 && count(hasTestTag("hero_temperature") and hasText("$degrees°")) == 1
    }
}

/** The plain page shows a new forecast with its next picture. The city page writes its words aside and then takes them over, so it is waited for. */
internal fun ComposeTestRule.assertShows(page: WeatherPage, place: Place, degrees: Int) {
    if (page == WeatherPage.City) waitUntil(5_000) { shows(page, place, degrees) }
    waitForIdle()
    assertTrue("${place.name} does not show $degrees degrees on its page, $page", shows(page, place, degrees))
}
