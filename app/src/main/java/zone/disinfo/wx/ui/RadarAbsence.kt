package zone.disinfo.wx.ui

/**
 * What to tell a person while the pictures of the weather fail. Ground without rain looks like a dry day, and a clock that stands still like a broken app; neither is
 * true when only the server does not answer. One picture that is lost on the way is nothing to speak of while another one stands.
 */
internal class RadarAbsence(private val say: (Said) -> Unit) {
    enum class Said {
        NOTHING,
        /** The picture is there, with holes. */
        PART,
        /** The pictures that are asked for do not come. */
        ALL,
    }

    var said = Said.NOTHING
        private set
    private var lost = 0

    /** A picture could not be had in its time. [bare]: there is no older one on the map either. */
    fun missed(bare: Boolean) {
        lost++
        if (bare || lost > 1) tell(Said.ALL)
    }

    /** Whether tiles are missing in the picture that stands. */
    fun holes(open: Boolean) {
        if (open && said == Said.NOTHING) tell(Said.PART)
        if (!open && said == Said.PART) tell(Said.NOTHING)
    }

    /** A new picture stands on the map, with holes or whole. */
    fun painted(holes: Boolean) {
        lost = 0
        if (said != Said.NOTHING && !(holes && said == Said.PART)) tell(Said.NOTHING)
    }

    /** Another layer, another server or another map: nothing is known of it yet. */
    fun begin() {
        lost = 0
        tell(Said.NOTHING)
    }

    private fun tell(next: Said) {
        // Said again each time: the person may have put the line away with Retry.
        if (next == Said.NOTHING && said == next) return
        said = next
        say(next)
    }
}
