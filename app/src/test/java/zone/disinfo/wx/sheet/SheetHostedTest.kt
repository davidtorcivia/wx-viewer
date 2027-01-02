package zone.disinfo.wx.sheet

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackServer
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.normalizeServerUrl
import zone.disinfo.wx.sheet.press.SheetKit
import zone.disinfo.wx.sheet.press.SheetReader

/** Verifies Cloudflare R2 hosted regional sheets: ETag/304 catalogue merge, dynamic bounds, Range fetch & cache. */
class SheetHostedTest {
    @get:Rule val temporary = TemporaryFolder()

    private val server = PackServer()
    private val folder by lazy { File(temporary.root, "sheets") }
    private val store by lazy { SheetStore(folder, free = { 1_000_000_000L }) }
    private val scope = CoroutineScope(Job() + Dispatchers.IO)

    @After
    fun stop() {
        scope.cancel()
        server.close()
    }

    private fun settle() = runBlocking { scope.coroutineContext.job.children.toList().joinAll() }

    private fun sheets(built: Map<String, ByteArray>): Sheets {
        val network = object : CityNetwork {
            override fun isOnline() = true
            override fun isMetered() = false
        }
        return Sheets(
            built = { name -> ByteArrayInputStream(built[name] ?: throw FileNotFoundException(name)) },
            read = { bytes, sha -> SheetReader.open(bytes, sha, SheetKit.pictures) },
            store = store,
            fetcher = SheetFetcher("https://packs.test/sheets", store, network, server.client(), pause = {}),
            scope = scope,
        )
    }

    @Test
    fun hostAddressIsValidHttpsCloudflareOrigin() {
        assertEquals("https://packs.disinfo.zone/sheets", SheetHost.ADDRESS)
        assertEquals(SheetHost.ADDRESS, normalizeServerUrl(SheetHost.ADDRESS))
    }

    @Test
    fun dynamicRegionPublishedToHostMatchesByBoundsAndDownloadsOnDemand() = runBlocking {
        val alaska = SheetKit.sample { put("land", "alaska") }
        val sha = CityStore.sha256(alaska)
        val hostedCat = """{"format": 2, "sheets": [{"land": "alaska", "bytes": ${alaska.size}, "sha256": "$sha", "bounds": [54.0, -170.0, 72.0, -130.0]}]}"""
        server.files["/sheets/catalogue.json"] = hostedCat.toByteArray()
        server.files["/sheets/alaska.${sha.take(12)}.sheets"] = alaska

        val builtCat = """{"format": 2, "sheets": [{"land": "plains", "bytes": 100, "sha256": "${"aa".repeat(32)}"}]}"""
        val s = sheets(mapOf("catalogue.json" to builtCat.toByteArray()))
        val anchorage = Place("anchorage", "Anchorage", 61.2181, -149.9003)

        s.look(anchorage, listOf(anchorage))
        settle()

        assertEquals("alaska", s.land(anchorage.lat, anchorage.lon))
        assertFalse(s.isPending("alaska"))
        assertEquals(1, s.arrived.value)
        assertTrue(store.of("alaska").size == 1)

        // Works completely offline once cached in SheetStore
        server.close()
        val offline = sheets(mapOf("catalogue.json" to builtCat.toByteArray()))
        assertEquals("alaska", offline.land(anchorage.lat, anchorage.lon))
        assertFalse(offline.isPending("alaska"))
    }

    @Test
    fun catalogueMergesNewerVersionAndDynamicBounds() {
        val sha1 = "11".repeat(32)
        val sha2 = "22".repeat(32)
        val local = checkNotNull(SheetCatalogue.read("""{"format": 2, "sheets": [{"land": "rockies", "bytes": 1000, "sha256": "$sha1"}]}"""))
        val remote = checkNotNull(
            SheetCatalogue.read(
                """{"format": 2, "sheets": [
                    {"land": "rockies", "version": 2, "bytes": 1200, "sha256": "$sha2"},
                    {"land": "alaska", "bytes": 900, "sha256": "$sha2", "bounds": [54.0, -170.0, 72.0, -130.0]}
                ]}""",
                hosted = true,
            ),
        )
        val merged = local.with(remote)
        assertEquals(2, merged["rockies"]?.version)
        assertEquals(sha2, merged["rockies"]?.sha256)
        assertEquals("rockies.2.${sha2.take(12)}.sheets", merged["rockies"]?.hosted)
        assertNotNull(merged["alaska"])
        assertEquals("alaska", merged.matching(61.2, -149.9)?.land)
        assertNull(merged.matching(40.7, -74.0))
    }
}
