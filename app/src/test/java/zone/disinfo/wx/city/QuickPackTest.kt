package zone.disinfo.wx.city

import java.io.File
import java.util.zip.Deflater
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.PlaneBytes
import zone.disinfo.wx.city.press.PlaneName
import zone.disinfo.wx.city.press.PlaneShelf
import zone.disinfo.wx.city.press.PressBlock

/**
 * The built-in packs laid open: `<city>.quick` beside `<city>.pack` holds what is in the pack, dot for dot.
 *
 * With PLACE_QUICK=<city> this one is written first; scripts/places/add does that. `all` writes every one.
 */
class QuickPackTest {
    companion object {
        private val kit = PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }

        private fun file(city: String) = File(PackKit.assets, city + QuickPack.ENDING)

        /** The lists of single dots serve only to unpack the planes. */
        private fun CityPack.texts() = parts.filter { it.kind == CityPack.Kind.Text && !it.id.startsWith("dots/") }.associate { it.id to text(it.id) }

        private fun CityPack.blocks(take: (PressBlock) -> Unit) = PlaneShelf(this, CityNumbers.of(this), null).all(take)

        private fun laidOpen(city: String): ByteArray {
            val bytes = PackKit.file(city)
            val sha = PackKit.sha(bytes)
            return CityPack.open(bytes, sha).use { pack ->
                val blocks = ArrayList<Pair<String, ByteArray>>()
                pack.blocks { blocks += it.name to PlaneBytes.write(it, sha, Deflater.BEST_COMPRESSION) }
                QuickPack.write(sha, CityPack.tableOf(bytes), pack.texts(), blocks)
            }
        }

        /** Before any test, for no order of them is promised: one that ran earlier would find the file of the pack before. */
        @BeforeClass
        @JvmStatic
        fun write() {
            val asked = System.getenv("PLACE_QUICK") ?: return
            kit.filter { asked == "all" || it.city == asked }.parallelStream().forEach { file(it.city).writeBytes(laidOpen(it.city)) }
        }
    }

    @Test
    fun `every city of the kit lies open beside its pack, and is the same`() {
        assertEquals("Run scripts/places/add", kit.map { it.city + QuickPack.ENDING }.toSet(), PackKit.assets.list()!!.filter { it.endsWith(QuickPack.ENDING) }.toSet())
        for (city in kit.map { it.city }) {
            val bytes = PackKit.file(city)
            val sha = PackKit.sha(bytes)
            val quick = checkNotNull(QuickPack.of(sha) { file(city).inputStream() }) { "$city.quick is not of this pack: run scripts/places/add" }
            assertEquals(city, CityPack.tableOf(bytes), quick.table())
            // docs/app-size.md. The gate sees these files only in an app that has them built in; every phone fetches them.
            assertTrue("$city: ${file(city).length()} bytes", file(city).length() <= 2_500_000)
            CityPack.open(bytes, sha).use { pack ->
                for ((id, text) in pack.texts()) assertEquals("$city $id", text, quick.text(id))
                pack.blocks { told ->
                    val ours = checkNotNull(quick.block(told.name)?.let { PlaneBytes.read(it, sha, told.name) }) { "$city ${told.name}" }
                    assertEquals(told.width to told.height, ours.width to ours.height)
                    for (name in PlaneName.entries) {
                        val a = told[name]
                        val b = ours[name]
                        assertEquals("$city ${told.name} $name", a == null, b == null)
                        if (a == null || b == null) continue
                        assertEquals(listOf(a.x, a.y, a.width, a.height), listOf(b.x, b.y, b.width, b.height))
                        assertArrayEquals("$city ${told.name} $name", a.bytes, b.bytes)
                    }
                }
            }
        }
    }

    /** What stands on the page until the press has printed. */
    @Test
    fun `every city of the kit has its first pictures beside its pack, sharp, and for every page`() {
        assertEquals("Run scripts/places/add", kit.map { it.city + QuickPack.LOOKS }.toSet(), PackKit.assets.list()!!.filter { it.endsWith(QuickPack.LOOKS) }.toSet())
        for (city in kit.map { it.city }) {
            val bytes = PackKit.file(city)
            val sha = PackKit.sha(bytes)
            val file = File(PackKit.assets, city + QuickPack.LOOKS)
            val looks = checkNotNull(QuickPack.of(sha) { file.inputStream() }) { "$city.looks is not of this pack: run scripts/places/looks.js" }
            val pack = CityPack.open(bytes, sha, looks = looks)
            val numbers = CityNumbers.of(pack)
            val small = ArrayList<String>()
            pack.pictures("looks") { about, _ -> small += about.name }
            val slides = numbers.city.slides
            assertEquals(city, (small + if (0.0 in slides) small.map { "$it~0" } else emptyList()).toSet(), looks.looks.toSet())
            val sizes = looks.looks.map { name -> checkNotNull(CityPack.webpSize(checkNotNull(looks.look(name)) { "$city $name" })) }.toSet()
            assertEquals("$city: all of one size", 1, sizes.size)
            val (w, h) = sizes.first()
            val (left, top, right, bottom) = numbers.city.master
            assertEquals(city, (bottom - top) / (right - left), h / w.toDouble(), .01)
            assertTrue("$city: $w dots for ${right - left} units", w / (right - left) >= 1.2)
            assertTrue("$city: ${file.length()} bytes", file.length() < 3_000_000)
        }
    }

    @Test
    fun `an open city is read without its pack being unpacked`() {
        val city = kit.first().city
        val bytes = PackKit.file(city)
        val sha = PackKit.sha(bytes)
        // Whatever comes after the first lines is spoilt: unpacking any of it would be found out.
        bytes.fill(0, 32 + java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(12))
        val pack = CityPack.open(bytes, sha, QuickPack.of(sha) { file(city).inputStream() })
        PlaneShelf(pack, CityNumbers.of(pack), null).use { shelf ->
            for (flat in CityNumbers.of(pack).flats.indices) assertTrue(shelf.flat(flat + 1).width > 0)
            assertEquals(0, shelf.fromPack.get())
        }
        // One that was let go says nothing any more.
        assertEquals(Refusal.Closed, org.junit.Assert.assertThrows(PackRefused::class.java) { pack.text("numbers") }.why)
    }

    @Test
    fun `whatever is wrong with it, the pack is read instead`() {
        val city = kit.minBy { it.bytes }.city
        val bytes = PackKit.file(city)
        val sha = PackKit.sha(bytes)
        val good = file(city).readBytes()
        fun of(b: ByteArray, sum: String = sha) = QuickPack.of(sum) { b.inputStream() }
        assertNotNull(of(good))
        assertNull("of another pack", of(good, PackKit.sha(good)))
        assertNull(of(ByteArray(0)))
        assertNull(of(good.copyOf(40)))
        for (at in listOf(0, 9, 20, 45, 49, 60)) assertNull("byte $at", of(good.copyOf().also { it[at] = (it[at] + 1).toByte() }))
        assertNull(QuickPack.of(sha) { throw java.io.FileNotFoundException() })
        // Its first half is whole, the rest is missing or damaged.
        for (b in listOf(good.copyOf(good.size / 2), good.copyOf().also { it.fill(7, good.size / 2) })) {
            val pack = CityPack.open(bytes, sha, checkNotNull(of(b)))
            val numbers = CityNumbers.of(pack)
            PlaneShelf(pack, numbers, null).use { shelf ->
                val name = numbers.figures.indices.last { shelf.figure(it) != null }
                assertNotNull(shelf.figure(name))
                assertTrue(shelf.fromPack.get() > 0)
            }
        }
    }
}
