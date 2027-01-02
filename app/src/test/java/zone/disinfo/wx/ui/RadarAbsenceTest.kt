package zone.disinfo.wx.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarAbsence.Said

class RadarAbsenceTest {
    private val told = mutableListOf<Said>()
    private val absence = RadarAbsence { told += it }

    @Test
    fun `an empty map whose picture fails does not pass for a dry day`() {
        absence.missed(bare = true)
        assertEquals(listOf(Said.ALL), told)
        absence.painted(holes = false)
        assertEquals(listOf(Said.ALL, Said.NOTHING), told)
    }

    @Test
    fun `one lost picture of a film is nothing to speak of, two in a row are`() {
        absence.missed(bare = false)
        absence.painted(holes = false)
        absence.missed(bare = false)
        assertEquals(emptyList<Said>(), told)
        absence.missed(bare = false)
        assertEquals(listOf(Said.ALL), told)
    }

    @Test
    fun `holes are told until they are closed, and a new picture with the same holes does not blink`() {
        absence.holes(true)
        absence.painted(holes = true)
        assertEquals(listOf(Said.PART), told)
        absence.holes(false)
        absence.holes(false)
        assertEquals(listOf(Said.PART, Said.NOTHING), told)
    }

    @Test
    fun `only a tile that lies on the glass now makes a hole`() {
        // New York lies in 7/37/48.
        fun seen(tile: String, cover: Int? = 7) = radarTileInView(tile, cover, -74.5, 40.4, -73.5, 41.0)
        assertTrue(seen("7/37/48/0/7"))
        assertFalse(seen("7/36/48/0/7"))
        assertFalse(seen("7/37/49/0/7"))
        assertFalse(seen("7/37/48/1/7"))
        // The map has been zoomed since then, or nobody knows how it is covered.
        assertFalse(seen("6/18/24/0/6"))
        assertFalse(seen("7/37/48/0/7", null))
        assertFalse(seen("nonsense"))
    }

    @Test
    fun `the graver of the two stays`() {
        absence.missed(bare = true)
        absence.holes(true)
        absence.holes(false)
        assertEquals(Said.ALL, absence.said)
    }

    @Test
    fun `after Retry it is said again, and another layer begins without it`() {
        absence.missed(bare = true)
        absence.missed(bare = true)
        assertEquals(listOf(Said.ALL, Said.ALL), told)
        absence.begin()
        absence.begin()
        assertEquals(listOf(Said.ALL, Said.ALL, Said.NOTHING), told)
        absence.missed(bare = false)
        assertEquals(Said.NOTHING, absence.said)
    }
}
