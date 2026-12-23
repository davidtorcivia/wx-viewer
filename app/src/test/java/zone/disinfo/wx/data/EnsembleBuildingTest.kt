package zone.disinfo.wx.data

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnsembleBuildingTest {
    private val current = EnsembleCycle.latest("refs")
    private val building = """{"building": true}"""
    private fun plume(cycle: EnsembleCycle) = """{"Mean":[{"x":${cycle.epoch},"y":40}]}"""

    @Test
    fun aRunBeingCutShowsThePreviousOneAndThenArrives() = runBlocking {
        val waits = AtomicInteger()
        val asked = AtomicInteger()
        FakeHttps.answer = { url ->
            if ("date=${current.date}" in url && "/${current.run}/" in url)
                if (asked.incrementAndGet() == 1) building else plume(current)
            else plume(current.previous())
        }
        val shown =
            EnsembleRepository.observe("https://building.invalid", "KNYC", "refs", current,
                "3hrly-TMP", allowPreviousCycle = true, onBuilding = { waits.incrementAndGet() })
                .toList()
        assertEquals(listOf(current.previous(), current), shown.map { it.cycle })
        assertEquals(1, waits.get())
        assertEquals(2, asked.get())
    }

    @Test
    fun anEarlierRunBeingCutIsNotPolledAndSaysWhy() = runBlocking {
        FakeHttps.asked.clear()
        FakeHttps.answer = { building }
        val error = runCatching {
            EnsembleRepository.load("https://prior.invalid", "KNYC", "refs", current.previous(),
                "3hrly-TMP")
        }.exceptionOrNull()
        assertTrue(error is EnsembleBuildingException)
        assertEquals(1, FakeHttps.asked.count { "prior.invalid" in it })
    }

    @Test
    fun precipitationTypesWaitForTheSameRun() = runBlocking {
        val asked = AtomicInteger()
        FakeHttps.answer = {
            if (asked.incrementAndGet() == 1) building else """[{"x":${current.epoch},"rain":0.8}]"""
        }
        assertEquals(
            listOf("rain"),
            EnsembleRepository.precipitationTypes("https://types.invalid", "KNYC", current)
                .map { it.kind },
        )
    }

    @Test
    fun pollingGivesUpAfterItsAllowance() = runBlocking {
        var calls = 0
        val error = runCatching {
            retryWhileBuilding<Unit>(pollMillis = 20, waitMillis = 90) {
                calls++
                throw EnsembleBuildingException()
            }
        }.exceptionOrNull()
        assertTrue(error is EnsembleBuildingException)
        assertTrue("$calls calls", calls in 2..5)
    }

    @Test
    fun onlyAnExplicitBuildingReplyCountsAsBuilding() {
        assertTrue(runCatching { requireBuilt(building) }.isFailure)
        requireBuilt("""{"building": false}""")
        requireBuilt("[]")
        requireBuilt(plume(current))
    }
}
