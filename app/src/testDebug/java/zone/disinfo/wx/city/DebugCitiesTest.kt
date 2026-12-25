package zone.disinfo.wx.city

import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.data.Place

/** Boston lies in the debug app alone: its catalogue is that of the app and one entry more. */
class DebugCitiesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val ours = File("src/main/assets/cities")
    private val more = File("src/debug/assets/cities")

    private fun entries(folder: File) = JSONObject(File(folder, CityCatalogue.FILE).readText()).getJSONArray("cities").let { a -> List(a.length()) { a.getJSONObject(it).toString() } }

    @Test
    fun theCatalogueIsThatOfTheAppAndBoston() {
        assertEquals(entries(ours), entries(more).filterNot { JSONObject(it).getString("city") == "door" })
        assertEquals(entries(ours).size + 1, entries(more).size)
        assertFalse(File(ours, "door.pack").exists())
        assertEquals("only what is said here", setOf("door.pack", CityCatalogue.FILE), more.list()!!.toSet())
    }

    /** As the debug app's files lie over those of the app. */
    private fun cities(vararg folders: File) = Cities(
        { name -> folders.map { File(it, name) }.firstOrNull { it.exists() }?.inputStream() ?: throw FileNotFoundException(name) },
        CityStore(temporary.newFolder(), free = { 1_000_000_000L }), null, CoroutineScope(Job()),
    )

    @Test
    fun bostonIsFoundAndSoundInTheDebugAppAndNowhereElse() = runBlocking {
        val boston = Place("b", "Boston", 42.355, -71.07)
        val pack = cities(more, ours).open(boston)
        assertNotNull(pack)
        assertEquals("Boston", pack!!.name)
        assertEquals("kit", pack.kind)
        pack.close()
        assertNull(cities(ours).open(boston))
        assertEquals("kit", cities(more, ours).kind(boston))
        assertEquals("made for the older press", "city", cities(more, ours).kind(Place("n", "New York", 40.71, -74.0)))
        assertNull(cities(ours).kind(boston))
        assertEquals("four metres on it is still Boston", "kit", cities(more, ours).kind(Place("gps:42.35504,-71.07", "Here", 42.35504, -71.07)))
        // Worcester is 63 km away.
        assertNull(cities(more, ours).open(Place("w", "Worcester", 42.263, -71.802)))
    }
}
