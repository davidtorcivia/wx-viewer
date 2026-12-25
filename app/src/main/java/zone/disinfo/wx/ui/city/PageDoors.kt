package zone.disinfo.wx.ui.city

import zone.disinfo.wx.data.Place

/** What the page opens that is not its own. */
internal data class PageDoors(
    val places: List<Place>,
    val here: Place,
    val onPlace: (Place) -> Unit,
    val onSearch: () -> Unit,
    val onSettings: () -> Unit,
    /** One of [PAGES]. */
    val onPage: (String) -> Unit,
    val notice: PageNotice? = null,
    /** Asks for a newer forecast, and for the position of the phone. */
    val onRefresh: (() -> Unit)? = null,
    val onLocate: (() -> Unit)? = null,
) {
    companion object {
        val PAGES = listOf("Radar", "Plumes", "Alerts")
    }
}

/** One short line when something is wrong or on its way, and the one thing that can be done about it. */
internal class PageNotice(val says: String, val act: Pair<String, () -> Unit>? = null)
