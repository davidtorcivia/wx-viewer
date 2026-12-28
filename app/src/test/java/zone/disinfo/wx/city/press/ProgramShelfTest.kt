package zone.disinfo.wx.city.press

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProgramShelfTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val bytes = ByteArray(500) { it.toByte() }
    private val place get() = File(folder.root, "programs")
    private fun shelf() = ProgramShelf(place, "app 1")

    @Test
    fun whatIsKeptIsThereAtTheNextStart() {
        val key = shelf().key("chip", "v", "f")
        assertNull(shelf().take(key))
        shelf().keep(key, ProgramShelf.Kept(7, bytes))
        val kept = checkNotNull(shelf().take(key))
        assertEquals(7, kept.format)
        assertArrayEquals(bytes, kept.bytes)
        shelf().drop(key)
        assertNull(shelf().take(key))
    }

    @Test
    fun anotherChipTextOrAppHasProgramsOfItsOwn() {
        val key = shelf().key("chip", "v", "f")
        assertEquals(key, shelf().key("chip", "v", "f"))
        for (other in listOf(shelf().key("chip 2", "v", "f"), shelf().key("chip", "v2", "f"), shelf().key("chip", "v", "f2"), ProgramShelf(place, "app 2").key("chip", "v", "f"))) assertNotEquals(key, other)
    }

    @Test
    fun aDamagedOneIsThrownAway() {
        for (harm in listOf<(ByteArray) -> ByteArray>({ it.copyOf(it.size - 1) }, { it.copyOf(5) }, { ByteArray(0) }, { b -> b.copyOf().also { it[100] = (it[100] + 1).toByte() } })) {
            shelf().keep("a", ProgramShelf.Kept(7, bytes))
            val file = File(place, "a")
            file.writeBytes(harm(file.readBytes()))
            assertNull(shelf().take("a"))
            assertEquals(false, file.exists())
        }
    }

    @Test
    fun afterThreeStartsWithoutAPictureNothingIsTakenAnyMore() {
        shelf().keep("a", ProgramShelf.Kept(7, bytes))
        repeat(2) { assertNotNull(shelf().take("a")) }
        shelf().run {
            assertNotNull(take("a"))
            stands()
        }
        repeat(3) { shelf().run { repeat(8) { assertNotNull("one start counts once", take("a")) } } }
        assertNull(shelf().take("a"))
    }

    @Test
    fun theOldestGo() {
        val shelf = shelf()
        repeat(40) {
            shelf.keep("p$it", ProgramShelf.Kept(1, bytes))
            File(place, "p$it").setLastModified(1_000_000L * (it + 1))
        }
        assertNull(shelf.take("p0"))
        assertNotNull(shelf.take("p39"))
        assertEquals(true, place.list().orEmpty().size <= 34)
    }
}
