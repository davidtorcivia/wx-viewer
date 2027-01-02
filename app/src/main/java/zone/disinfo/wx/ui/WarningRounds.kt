package zone.disinfo.wx.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * When the warnings on a map are asked for: at once whenever the map comes to the front, and then every two minutes as long as it stays there. A wait that went on out of sight would stand still while the phone
 * sleeps, and in the morning the map would show the warnings of the evening for minutes.
 */
internal class WarningRounds(private val scope: CoroutineScope, private val pause: suspend () -> Unit = { delay(EVERY_MILLIS) }, private val ask: () -> Unit) {
    private var round: Job? = null

    /** The map is in front, or has just got its land. */
    fun begin() {
        round?.cancel()
        round = scope.launch { askInRounds(pause, ask) }
    }

    fun rest() {
        round?.cancel()
        round = null
    }
}

private const val EVERY_MILLIS = 120_000L

/** First asks, then waits. For a map whose rounds end and begin with its being in front anyway. */
internal suspend fun askInRounds(pause: suspend () -> Unit = { delay(EVERY_MILLIS) }, ask: () -> Unit) {
    while (true) {
        ask()
        pause()
    }
}
