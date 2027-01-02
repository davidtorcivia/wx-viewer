package zone.disinfo.wx.data

import zone.disinfo.wx.location.isSamePlace

/** The weather of [place] from [server]. */
internal class Wanted(val server: String, val place: Place) {
    /** A new fix a few metres on asks for the same weather. */
    fun isSame(other: Wanted) = server == other.server && place.id == other.place.id && isSamePlace(place, other.place)
}

/**
 * What an opening of the app asks for: the weather of the place shown, and the temperatures of all others. It remembers what was asked, what is still owed and whether anybody sees the app, and knows of no screen
 * and no server; whoever has those does what is said here. For one thread. [clock] as in [RefreshPace].
 */
internal class Openings(private val clock: () -> Long) {
    /** When the place shown is asked for. */
    val pace = RefreshPace(clock)

    /** Nobody sees the app after [leave]. */
    var isInFront = true
        private set

    private var wanted: Wanted? = null

    /** Places that have not given their temperature since the app was opened, and when others were last asked in vain. */
    private val owed = HashSet<String>()
    private val failedAt = HashMap<String, Long>()

    /** The app is in sight, with these [places]. Gives how long nobody saw it, if this is an opening: see [RefreshPace.comeBack]. All of them owe their temperature then. */
    fun comeBack(places: List<Place>): Long? {
        isInFront = true
        return pace.comeBack()?.also { owe(places) }
    }

    /** All [places] are to be asked, however young their last answer is. */
    fun owe(places: List<Place>) {
        owed.clear()
        failedAt.clear()
        places.mapTo(owed) { it.id }
    }

    /** [isBuilding]: the server is still making the rest of the forecast shown, and nobody waits for it any longer. */
    fun leave(isBuilding: Boolean) {
        isInFront = false
        pace.leave()
        if (isBuilding) pace.cutShort()
    }

    /** An answer has come of which the server is still making the rest. Whether to wait for that: not if the app was left meanwhile, and then the next opening asks anew. */
    fun waitsForRest(): Boolean {
        if (!isInFront) pace.cutShort()
        return isInFront
    }

    /** [wanted] is asked for now; null: there is no place. */
    fun ask(wanted: Wanted?) {
        this.wanted = wanted
        if (wanted == null) pace.forget() else pace.ask()
    }

    fun isAsked(wanted: Wanted) = this.wanted?.isSame(wanted) == true

    /** Whether an opening has to send a request for [wanted], or one that was just made is as good. */
    fun needsRequest(wanted: Wanted?) = wanted == null || !isAsked(wanted) || !pace.isJustAsked()

    /** The temperature of this place is there. */
    fun told(id: String) {
        owed -= id
        failedAt -= id
    }

    /** It could not be had. It is asked for again with a later round, and not with every turn to another place. */
    fun failed(id: String) {
        owed -= id
        failedAt[id] = clock()
    }

    /** The network or the server is there again, so whoever was asked in vain is asked at once. */
    fun forgive() {
        owed += failedAt.keys
        failedAt.clear()
    }

    /** Whether any of [places] but the one shown still owes its temperature. */
    fun isOwed(places: List<Place>, shownId: String?) = places.any { it.id != shownId && it.id in owed }

    /** Which of [places] are to be asked now. Not the one shown, which has a request of its own. [age]: of what is saved of a place, in milliseconds; null if nothing is. */
    fun due(places: List<Place>, shownId: String?, age: (Place) -> Long?): List<Place> =
        places.filter { it.id != shownId && (it.id in owed || (age(it) ?: Long.MAX_VALUE) >= RefreshPace.EVERY_MILLIS && !isJustFailed(it.id)) }

    /** The rounds are five minutes apart, a little more or less. */
    private fun isJustFailed(id: String) = failedAt[id]?.let { clock() - it < RefreshPace.EVERY_MILLIS / 2 } == true
}
