package zone.disinfo.wx.city.press

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who lies on the chip, who comes next and who goes first. */
class PressBenchTest {
    private val gone = ArrayList<Int>()
    private val bench = PressBench(6, 100) { gone += it }

    private fun fetchAll(weight: Int = 30) {
        while (true) bench.arrived(bench.next() ?: return, weight)
    }

    /** Everybody of these lies here, or cannot be had. */
    private fun whole(vararg now: Int) = now.all { bench.isHere(it) || bench.isMissing(it) }

    private fun here() = (0..5).filter(bench::isHere)

    @Test
    fun whoeverIsInThePictureComesFirstThenTheNearest() {
        bench.turnTo(PressNeeds(listOf(4, 1), listOf(3, 0)))
        assertEquals(listOf(4, 1, 3, 0, null), List(5) { bench.next() })
        assertFalse(whole(4, 1))
        assertTrue(bench.arrived(1, 30))
        assertFalse(whole(4, 1))
        assertTrue(bench.arrived(4, 30))
        assertTrue(whole(4, 1))
    }

    @Test
    fun whoIsNotWantedAnyMoreGoesAtOnceAndMayComeAgain() {
        bench.turnTo(PressNeeds(listOf(0), listOf(1, 2)))
        fetchAll()
        bench.turnTo(PressNeeds(listOf(2), listOf(1)))
        assertEquals(listOf(0), gone)
        bench.turnTo(PressNeeds(listOf(0), emptyList()))
        assertEquals(listOf(0, 1, 2), gone)
        assertEquals(0, bench.next())
    }

    @Test
    fun whoComesTooLateIsNotTaken() {
        bench.turnTo(PressNeeds(listOf(0), emptyList()))
        assertEquals(0, bench.next())
        bench.turnTo(PressNeeds(listOf(1), emptyList()))
        assertFalse(bench.arrived(0, 30))
        assertFalse(bench.isHere(0))
    }

    @Test
    fun theFarthestMakesRoomForTheNearer() {
        bench.turnTo(PressNeeds(listOf(0), listOf(1, 2, 3)))
        fetchAll()
        // 120 do not fit into 100.
        assertEquals(listOf(0, 1, 2), here())
        // Another comes into the picture: the farthest goes, and is not fetched again while it has no room.
        bench.turnTo(PressNeeds(listOf(0, 4), listOf(1, 2)))
        assertEquals(4, bench.next())
        assertTrue(bench.arrived(4, 30))
        assertEquals(listOf(2), gone)
        assertNull(bench.next())
    }

    @Test
    fun aPictureIsWholeHoweverHeavyItIs() {
        bench.turnTo(PressNeeds(listOf(0, 1, 2), listOf(3)))
        fetchAll(90)
        assertEquals(listOf(0, 1, 2), here())
        assertTrue(whole(0, 1, 2))
    }

    @Test
    fun whomThePackHasNotGotIsNeverAskedForAgain() {
        bench.turnTo(PressNeeds(listOf(0), listOf(1)))
        assertFalse(bench.arrived(bench.next()!!, null))
        assertTrue(bench.isMissing(0))
        assertTrue("the picture goes on without", whole(0))
        fetchAll()
        bench.turnTo(PressNeeds(listOf(1), emptyList()))
        bench.turnTo(PressNeeds(listOf(0, 1), emptyList()))
        assertNull(bench.next())
    }

    @Test
    fun whenMemoryIsShortOnlyThePictureStays() {
        bench.turnTo(PressNeeds(listOf(0), listOf(1, 2)))
        fetchAll()
        bench.spare()
        assertEquals(listOf(1, 2), gone)
        assertNull(bench.next())
        bench.turnTo(PressNeeds(listOf(1), listOf(0)))
        assertEquals(listOf(1, 2, 0), gone)
        fetchAll()
        assertEquals(listOf(1), here())
    }
}
