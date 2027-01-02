package zone.disinfo.wx.map

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two ways into MapLibre at once make the app stand still; the hang itself is tried on a device, by the saved radar in a fresh process. */
class MapLibraryTest {
    private val code = listOf("src/main/java", "src/androidTest/java").flatMap { File(it).walkTopDown().filter { f -> f.extension == "kt" } }

    @Test
    fun mapLibreIsOpenedByOneDoorOnly() {
        assertTrue(code.size > 100)
        val others = code.filter { it.name != "MapLibrary.kt" && Regex("""\b(MapLibre\.getInstance|LibraryLoader\.load)\(""").containsMatchIn(it.readText()) }
        assertEquals(emptyList<File>(), others)
    }

    @Test
    fun whoeverTouchesItsStoreOrItsSnapshotsLoadsTheLibraryFirst() {
        for (word in listOf("OfflineManager.getInstance(", "MapSnapshotter(")) {
            val users = code.filter { word in it.readText() }
            assertTrue(word, users.isNotEmpty())
            for (f in users) {
                val text = f.readText()
                val door = Regex("""MapLibrary\.(load|open)\(""").find(text)?.range?.first ?: Int.MAX_VALUE
                assertTrue("${f.name}: $word", door < text.indexOf(word))
            }
        }
    }

    @Test
    fun theStartLoadsTheLibraryAndLeavesTheStoreToTheMap() {
        val start = File("src/main/java/zone/disinfo/wx/WxApplication.kt").readText()
        assertTrue("MapLibrary.load()" in start)
        assertTrue("RadarMapCache" !in start)
    }
}
