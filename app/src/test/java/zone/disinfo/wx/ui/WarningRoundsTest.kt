package zone.disinfo.wx.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class WarningRoundsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var asked = 0
    private var pause = CompletableDeferred<Unit>()
    private val rounds = WarningRounds(scope, { pause.await() }) { asked++ }

    /** Two minutes of a phone that is awake. */
    private fun goOn() = pause.also { pause = CompletableDeferred() }.complete(Unit)

    @After
    fun end() = scope.cancel()

    @Test
    fun eachReturnAsksAtOnceAndNotAfterTheRestOfAnOldWait() {
        rounds.begin()
        assertEquals("the map is there", 1, asked)
        goOn()
        assertEquals(2, asked)
        rounds.rest()
        goOn()
        assertEquals("nobody looks at it", 2, asked)
        rounds.begin()
        assertEquals("before any wait", 3, asked)
        goOn()
        assertEquals("one round, not two", 4, asked)
    }

    @Test
    fun aNewLandUnderTheMapBeginsTheRoundAnew() {
        rounds.begin()
        rounds.begin()
        assertEquals(2, asked)
        goOn()
        assertEquals(3, asked)
    }

    @Test
    fun thePaintedMapAsksBeforeItWaitsToo() {
        val round = scope.launch { askInRounds({ pause.await() }) { asked++ } }
        assertEquals("the map comes to the front", 1, asked)
        goOn()
        assertEquals(2, asked)
        round.cancel()
        goOn()
        assertEquals("it has gone", 2, asked)
    }
}
