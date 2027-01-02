package zone.disinfo.wx.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * When the weather of the place shown is asked for: at once at every opening of the app, soon again after a request that failed, otherwise every five
 * minutes. It knows of no screen and no server. [clock] has to run on while the phone sleeps, and is not the one on the wall, which can be set.
 */
internal class RefreshPace(private val clock: () -> Long) {
    private var leftAt: Long? = null
    private var askedAt: Long? = null
    private var endedAt: Long? = null
    private var isWorthSoon = true

    /** What is there is only the beginning of an answer, and nobody waited for the rest. */
    private var isCut = false

    /** A request is on its way, or none may go out. */
    var isBusy = false
        private set

    /** Goes on with all that is told here, so that whoever waits for the next request reckons anew. */
    private val turns = MutableStateFlow(0)

    /** How many requests in a row brought nothing. */
    private var failures = 0
    val hasFailed
        get() = failures > 0

    /** The app is out of sight. Not for a turn of the phone: there only the glass is exchanged. */
    fun leave() {
        leftAt = clock()
    }

    /** How long nobody saw the app, if this is an opening; null at the first start, which asks by itself, and after a turn of the phone. */
    fun comeBack(): Long? = leftAt?.let { clock() - it }.also { leftAt = null }

    /** A request goes out. */
    fun ask() {
        askedAt = clock()
        isBusy = true
        isCut = false
        turns.update { it + 1 }
    }

    fun answer() {
        end()
        failures = 0
    }

    /** [isWorthSoon]: false if nobody tries again after seconds. Without any network the phone tells when there is one, and a server that has too much to do is not asked again at once. */
    fun fail(isWorthSoon: Boolean = true) {
        end()
        this.isWorthSoon = isWorthSoon
        failures++
    }

    /** The server was still making the rest of the forecast when the app was left: whoever comes back asks anew, however soon. */
    fun cutShort() {
        isCut = true
        turns.update { it + 1 }
    }

    /**
     * Whether forecast, warnings and air are asked for one by one after the whole bundle has failed with this [status] of HTTP; null: with no answer at all, or none that can be read. Some server may have no
     * bundle that works, so it is tried, but not after each of the short pauses: that would be twenty requests a minute to a server that is in trouble. One that says it has too much to do is left alone.
     */
    fun mayAskSingly(status: Int?): Boolean = status != BUSY && (failures == 0 || failures > SOON_MILLIS.size)

    private fun end() {
        endedAt = clock()
        isBusy = false
        turns.update { it + 1 }
    }

    /** What is saved is being cleared, and nothing is due until [forget]. */
    fun hold() {
        isBusy = true
        turns.update { it + 1 }
    }

    /** Somebody or something new wants the weather, so the short pauses begin from the first one again. */
    fun startAfresh() {
        failures = 0
    }

    /** What was there is gone, and is asked for as if nobody had asked before. */
    fun forget() {
        askedAt = null
        endedAt = null
        failures = 0
        isBusy = false
        isCut = false
        turns.update { it + 1 }
    }

    /** Returns when the next request is due, however often that changes meanwhile. */
    suspend fun awaitDue() {
        while (true) {
            val turn = turns.value
            val wait = waitMillis()
            if (wait == 0L) return
            withTimeoutOrNull(wait) { turns.first { it != turn } }
        }
    }

    /** Milliseconds until the next request is due; without end while one is on its way. */
    fun waitMillis(): Long {
        if (isBusy) return Long.MAX_VALUE
        if (isCut) return 0
        val since = endedAt ?: return 0
        val pause = if (failures == 0 || !isWorthSoon) EVERY_MILLIS else SOON_MILLIS.getOrElse(failures - 1) { EVERY_MILLIS }
        return (since + pause - clock()).coerceIn(0, pause)
    }

    /**
     * Whether an opening needs no request of its own, because one has just been made: the start of the app, a tap on its widget and the page each want the
     * same. One that is on its way for longer may hang on a line that died while the phone slept.
     */
    fun isJustAsked(): Boolean {
        if (isCut) return false
        val age = clock() - (askedAt ?: return false)
        return if (isBusy) age < HANGS_MILLIS else !hasFailed && age < SAME_OPENING_MILLIS
    }

    companion object {
        const val EVERY_MILLIS = 5 * 60_000L

        /** A network that is still waking is there after seconds. A server that is down is not, and gets no more than these. */
        val SOON_MILLIS = listOf(5_000L, 15_000L, 45_000L)
        const val SAME_OPENING_MILLIS = 5_000L
        const val HANGS_MILLIS = 15_000L

        /** "Too many requests", as HTTP says it. */
        const val BUSY = 429

        /**
         * Whether the weather is asked for again because the network is now [next]. [before]: what it was said to be last. [failedOn]: what the last
         * request found, if it failed. Until Android has looked at a network that has just come, it is unknown, and a request may fail on it. Only a better one than that is a reason: poor Wi-Fi goes to
         * and fro between the two, and would else begin the short pauses again each time.
         */
        fun isWorthAsking(before: NetworkAvailability, next: NetworkAvailability, failedOn: NetworkAvailability?): Boolean =
            if (next == NetworkAvailability.OFFLINE) before != NetworkAvailability.OFFLINE
            else before == NetworkAvailability.OFFLINE || failedOn != null && next.worth > failedOn.worth

        private val NetworkAvailability.worth
            get() = when (this) {
                NetworkAvailability.OFFLINE -> 0
                NetworkAvailability.UNKNOWN -> 1
                NetworkAvailability.ONLINE -> 2
            }
    }
}
