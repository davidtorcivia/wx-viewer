package zone.disinfo.wx.ui.city

import zone.disinfo.wx.data.Place

/** What the page opens that is not its own. */
internal data class PageDoors(
    val places: List<Place>,
    val here: Place,
    val onPlace: (Place) -> Unit,
    val onSearch: () -> Unit,
    val onSettings: () -> Unit,
    /** One of [ROW]. */
    val onPage: (String) -> Unit,
    val notice: PageNotice? = null,
    /** Nobody knows whether a warning is in force. It stands where a warning would. */
    val unwarned: PageNotice? = null,
    /** Asks for a newer forecast, and for the position of the phone. */
    val onRefresh: (() -> Unit)? = null,
    val onLocate: (() -> Unit)? = null,
    /** Ten days is to be opened on the page of the weather, which says [onDays] when it has done so. */
    val wantsDays: Boolean = false,
    val onDays: () -> Unit = {},
) {
    companion object {
        val PAGES = listOf("Radar", "Plumes", "Alerts")

        /** The words in the foot of every page. */
        val ROW = listOf(PageLie.WEATHER, PageLie.TEN_DAYS) + PAGES
    }
}

/** One short line when something is wrong or on its way, and the one thing that can be done about it. [matters]: also beside a warning it is said. */
internal data class PageNotice(val says: String, val act: Pair<String, () -> Unit>? = null, val matters: Boolean = act != null)

/** What is said at Now beside the hour itself. In place of the date stands the warning in force, or that nobody knows of any ([isFirst]); [second], what is wrong with the forecast, has the place of the small line then, else that of the date. */
internal class PageLines(val warning: PageWarning?, doors: PageDoors) {
    val unwarned = doors.unwarned.takeIf { warning == null }
    val isFirst = warning != null || unwarned != null
    val second = doors.notice?.takeIf { !isFirst || it.matters }
    val isBoth = isFirst && second != null
}
