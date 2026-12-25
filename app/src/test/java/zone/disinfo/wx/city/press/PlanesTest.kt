package zone.disinfo.wx.city.press

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/** The unpacked planes in the cache folder: quicker than the pack, never something else than the pack. */
class PlanesTest {
    @get:Rule val folder = TemporaryFolder()

    /** Of any bytes the coder makes some plane, so noise is a sheet too. */
    private fun sheets(id: String, seed: Int, late: Boolean, vararg names: Triple<String, Int, Int>) = PackKit.Piece("sheets/$id", "sheets", java.util.Random(seed.toLong()).let { r -> ByteArray(6000).also(r::nextBytes) }) {
        if (late) put("must", 0).put("late", 1)
        put("sheets", JSONArray(names.map { (n, w, h) ->
            fun plane() = JSONObject().put("v", JSONArray(listOf(0, 40, 90, 255))).put("t", 0).put("k", 0)
            JSONObject().put("n", n).put("w", w).put("h", h).put("p", JSONArray().put(plane()).put(if (n.endsWith("A")) plane() else JSONObject.NULL).put(JSONObject.NULL))
        }))
    }

    private fun numbers() = JSONObject(Golden.sample.text).apply {
        val flat = getJSONArray("flats").getJSONObject(0).toString()
        put("flats", JSONArray(listOf("back" to 40, "front" to 50).map { (n, w) -> JSONObject(flat).put("name", n).put("w", w).put("h", 30) }))
        val figure = getJSONArray("figs").getJSONObject(0).toString()
        put("figs", JSONArray(listOf("anna", "ben", "sledge").map { JSONObject(figure).put("name", it).put("w", 3).put("h", 9).put("poses", 8).put("cols", 8).put("rows", 1) }))
    }.toString()

    private fun pack(version: Int = 1, seed: Int = 5, change: (Array<PackKit.Piece>) -> Unit = {}): ByteArray = PackKit.pack(
        *arrayOf(
            PackKit.words("numbers", numbers()),
            sheets("place1", seed, false, Triple("place.back/A", 40, 30), Triple("place.back/I", 40, 30), Triple("place.front/A", 50, 30)),
            sheets("people1", seed + 1, false, Triple("people.anna/A", 24, 9), Triple("people.anna/I", 24, 9), Triple("people.ben/A", 24, 9)),
            sheets("weather1", seed + 2, true, Triple("people.sledge/A", 24, 9)),
        ).also(change), version = version,
    ) { put("kind", "kit") }

    private fun open(b: ByteArray, root: File? = folder.root, limit: Long = PlaneShelf.MAX_BYTES) = CityPack.open(b, PackKit.sha(b)).let { PlaneShelf(it, CityNumbers.of(it), root, limit) { Long.MAX_VALUE / 4 } }

    /** The block as the whole sheet, so that the cuts are judged too. */
    private fun whole(b: PressBlock): Map<String, List<Byte>> = PlaneName.entries.mapNotNull { n ->
        b[n]?.let { p ->
            val all = ByteArray(b.width * b.height)
            for (y in 0 until p.height) for (x in 0 until p.width) all[(p.y + y) * b.width + p.x + x] = p.bytes[y * p.width + x]
            n.name to all.toList()
        }
    }.toMap()

    /** What the reader of packs says itself. */
    private fun truth(b: ByteArray): Map<String, Map<String, List<Byte>>> = HashMap<String, HashMap<String, List<Byte>>>().also { all ->
        val pack = CityPack.open(b)
        pack.sheets(pack.parts.filter { it.kind == CityPack.Kind.Sheets }.map { it.id }, Long.MAX_VALUE) { s ->
            val (block, letter) = s.name.split('/')
            val planes = all.getOrPut(block, ::HashMap)
            s.planes.forEachIndexed { i, p -> if (p != null && p.any { it != 0.toByte() }) planes["$letter$i"] = p.toList() }
        }
        check(all.values.count { it.isNotEmpty() } >= 3) { "The noise is too quiet" }
    }

    private fun PlaneShelf.all() = mapOf("place.back" to whole(flat(1)), "place.front" to whole(flat(2)), "people.anna" to whole(figure(0)!!), "people.ben" to whole(figure(1)!!), "people.sledge" to whole(figure(2)!!))

    private fun files() = folder.root.walk().filter { it.isFile }.toList()

    @Test
    fun `the second time everything comes from the cache and is the same`() {
        val b = pack()
        val want = truth(b)
        assertEquals(5, want.size)
        open(b).use { s ->
            assertEquals(want, s.all())
            assertEquals(5, s.fromPack.get())
        }
        assertEquals(5, files().size)
        open(b).use { s ->
            assertEquals(want, s.all())
            assertEquals(0, s.fromPack.get())
            assertEquals(5, s.fromCache.get())
        }
    }

    @Test
    fun `a broken or foreign cache is thrown away and the pack is read`() {
        val b = pack()
        val want = truth(b)
        open(b).use { it.fill { true } }
        val files = files().sortedBy { it.name }
        val good = files.associateWith { it.readBytes() }
        assertEquals(5, files.size)
        val spoils = listOf<Pair<String, (ByteArray) -> ByteArray>>(
            "empty" to { ByteArray(0) }, "cut in the head" to { it.copyOf(20) }, "cut by one byte" to { it.copyOf(it.size - 1) }, "cut in the middle" to { it.copyOf(it.size / 2) }, "one byte more" to { it + 0 },
            "a bit turned" to { x -> x.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 4).toByte() } }, "another edition" to { x -> x.copyOf().also { it[11] = 9 } },
            "of another pack" to { x -> x.copyOf().also { it[12] = (it[12].toInt() xor 1).toByte() } }, "zeros" to { ByteArray(it.size) }, "the block of somebody else" to { x -> good.values.first { !it.contentEquals(x) } },
        )
        for ((what, spoil) in spoils) {
            for (f in files) f.writeBytes(spoil(good.getValue(f)))
            open(b).use { s ->
                assertEquals(what, want, s.all())
                assertTrue(what, s.fromPack.get() > 0)
            }
            for (f in files) assertArrayEquals("$what: written anew", good.getValue(f), f.readBytes())
        }
    }

    /** Much of what is broken can still be unpacked, into other dots: only the checksum knows. */
    @Test
    fun `no byte of a kept plane may be another`() {
        val b = pack()
        val sha = PackKit.sha(b)
        val bytes = open(b).use { PlaneBytes.write(it.flat(1), sha) }
        for (at in bytes.indices) for (bit in listOf(1, 128)) {
            val x = bytes.copyOf().also { it[at] = (it[at].toInt() xor bit).toByte() }
            assertNull("byte $at", PlaneBytes.read(x, sha, "place.back"))
        }
    }

    /** Memory that nobody needs any more looks taken until it is collected: that alone is no reason to refuse a picture. */
    @Test
    fun `a block is refused for want of room only after tidying up`() {
        val b = pack()
        val need = CityPack.open(b, PackKit.sha(b)).run { roomFor(listOf(parts.first { it.sheets.isNotEmpty() }.id)) }
        for (after in listOf(need, need - 1)) {
            var room = need - 1
            var tidied = 0
            val opened = CityPack.open(b, PackKit.sha(b))
            PlaneShelf(opened, CityNumbers.of(opened), null, PlaneShelf.MAX_BYTES, { tidied++; room = after }) { room }.use { shelf ->
                if (after == need) shelf.flat(1) else refused(Refusal.Big) { shelf.flat(1) }
                assertEquals(1, tidied)
            }
        }
    }

    /** Two at once, and room for one: the second waits, and then has the room that the first has given back. */
    @Test
    fun `who waited for room is not refused for what the other one held`() {
        val free = AtomicLong(31)
        val looks = AtomicInteger()
        val tidied = AtomicInteger()
        val room = UnpackRoom({ free.get().also { looks.incrementAndGet() } }, { tidied.incrementAndGet() })
        val begun = CountDownLatch(1)
        val end = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val one = pool.submit(Callable { room.take(18) { all -> free.addAndGet(-18); begun.countDown(); end.await(); free.addAndGet(18); all } })
            assertTrue(begun.await(9, TimeUnit.SECONDS))
            val two = pool.submit(Callable { room.take(30) { it } })
            // The second has looked while the first holds its 18, and can only wait.
            while (looks.get() < 2) Thread.sleep(1)
            assertEquals(false, two.isDone)
            end.countDown()
            assertEquals(31L, one.get(9, TimeUnit.SECONDS))
            assertEquals(31L, two.get(9, TimeUnit.SECONDS))
            assertEquals("nothing was short", 0, tidied.get())
            // Two that fit go side by side.
            assertEquals(31L, room.take(18) { pool.submit(Callable { room.take(13) { it } }).get(9, TimeUnit.SECONDS) })
        } finally {
            end.countDown()
            pool.shutdownNow()
        }
    }

    /** With a right checksum, but nonsense behind it: nothing is believed. */
    @Test
    fun `numbers in the cache are measured before room is made`() {
        val b = pack()
        val sha = PackKit.sha(b)
        val bytes = open(b).use { PlaneBytes.write(it.flat(1), sha) }
        assertNotNull(PlaneBytes.read(bytes, sha, "place.back"))
        val head = java.nio.ByteBuffer.wrap(bytes)
        val body = 52
        val name = head.getInt(body)
        for (at in listOf(body, body + 4 + name, body + 8 + name) + (0..5).map { body + 12 + name + it * 4 }) for (v in listOf(-1, 0, 99, 5000, Int.MAX_VALUE, Int.MIN_VALUE)) {
            val x = bytes.copyOf()
            java.nio.ByteBuffer.wrap(x).putInt(at, v).putInt(48, PackKit.crc(x, body).toInt())
            java.nio.ByteBuffer.wrap(x).putInt(48, PackKit.crc(x, body).toInt())
            // A right length in the wrong place is found by the shelf, which knows the sheet; here nothing may lie outside of it.
            PlaneBytes.read(x, sha, "place.back")?.let { b ->
                assertTrue("$v at $at", b.width in 1..4096 && b.height in 1..4096)
                for (p in PlaneName.entries.mapNotNull { b[it] }) assertTrue("$v at $at", p.x >= 0 && p.y >= 0 && p.x + p.width <= b.width && p.y + p.height <= b.height && p.bytes.size == p.width * p.height)
            }
        }
    }

    @Test
    fun `another pack of the city throws the old planes away`() {
        val old = pack()
        open(old).use { it.fill { true } }
        val before = files().map { it.parentFile!!.name }.toSet()
        val new = pack(version = 2, seed = 9)
        open(new).use { assertEquals(truth(new), it.all()) }
        val after = files().map { it.parentFile!!.name }.toSet()
        assertEquals(listOf("toy.${PackKit.sha(new)}"), after.toList())
        assertTrue(before != after)
    }

    @Test
    fun `the longest unused cities go when all together are too much`() {
        for ((i, city) in listOf("a", "b", "c").withIndex()) File(folder.root, "$city.${"0".repeat(64)}").run { mkdirs(); File(this, "x").writeBytes(ByteArray(1000)); setLastModified(1_000_000L * (i + 1)) }
        File(folder.root, "keep.txt").writeText("not ours")
        open(pack(), limit = 2500).close()
        assertEquals(setOf("b.${"0".repeat(64)}", "c.${"0".repeat(64)}", "keep.txt", "toy.${PackKit.sha(pack())}"), folder.root.list()!!.toSet())
    }

    @Test
    fun `without a disk everything is read from the pack once and then from memory`() {
        val b = pack()
        val file = File(folder.root, "file").apply { writeText("no folder") }
        for (root in listOf(null, file)) open(b, root).use { s ->
            assertEquals(truth(b), s.all())
            assertEquals(truth(b), s.all())
            assertEquals(5, s.fromPack.get())
        }
    }

    @Test
    fun `three threads get the same as one and no part is read twice`() {
        val b = pack()
        val want = truth(b)
        val pool = Executors.newFixedThreadPool(3)
        try {
            for (round in 0 until 20) {
                folder.root.listFiles()!!.forEach { it.deleteRecursively() }
                val s = open(b, if (round % 2 == 0) folder.root else null)
                val got = pool.invokeAll(List(30) { i -> Callable { when (i % 5) { 0 -> "place.back" to s.flat(1); 1 -> "place.front" to s.flat(2); else -> listOf("people.anna", "people.ben", "people.sledge")[i % 5 - 2] to s.figure(i % 5 - 2)!! } } }).map { it.get() }
                for ((name, block) in got) assertEquals(want[name], whole(block))
                assertEquals(5, s.fromPack.get())
                s.close()
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /** One byte of a part is another: its checksum tells. */
    private fun spoilt(b: ByteArray, id: String): ByteArray {
        val part = CityPack.open(b).parts.first { it.id == id }
        val at = b.size - CityPack.open(b).parts.sumOf { it.size } + part.at + 100
        return b.copyOf().also { it[at] = (it[at] + 1).toByte() }
    }

    private fun refused(why: Refusal, work: () -> Unit) = try {
        work()
        fail("taken")
    } catch (e: PackRefused) {
        assertEquals(e.message, why, e.why)
    }

    @Test
    fun `a broken part ends the city only if the city needs it`() {
        open(spoilt(pack(), "sheets/weather1")).use { s ->
            assertNull(s.figure(2))
            assertNotNull(s.figure(0))
            assertNotNull(s.flat(1))
        }
        open(spoilt(pack(), "sheets/place1")).use { s -> refused(Refusal.Damaged) { s.flat(1) } }
        open(spoilt(pack(), "sheets/people1")).use { s -> refused(Refusal.Damaged) { s.figure(0) } }
        open(pack()).let { s ->
            s.close()
            refused(Refusal.Closed) { s.flat(1) }
            refused(Refusal.Closed) { s.figure(2) }
        }
        refused(Refusal.Length) { open(pack().let { it.copyOf(it.size - 1) }) }
        refused(Refusal.Short) { open(pack().copyOf(20)) }
    }

    @Test
    fun `a pack whose sheets do not fit its numbers is refused`() {
        refused(Refusal.Missing) { open(pack { it[1] = sheets("place1", 1, false, Triple("place.back/A", 40, 30)) }) }
        refused(Refusal.Table) { open(pack { it[1] = sheets("place1", 1, false, Triple("place.back/A", 40, 30), Triple("place.front/A", 51, 30)) }) }
        refused(Refusal.Table) { open(pack { it[1] = sheets("place1", 1, false, Triple("place.back/A", 40, 30), Triple("place.back/I", 41, 30), Triple("place.front/A", 50, 30)) }) }
        refused(Refusal.Table) { open(pack { it[2] = sheets("people1", 1, false, Triple("people.anna/A", 25, 9)) }) }
        // Somebody without a sheet does not come.
        open(pack { it[2] = sheets("people1", 1, false, Triple("people.anna/A", 24, 9)) }).use { assertNull(it.figure(1)) }
    }

    @Test
    fun `a cut plane has a rim of nought where its sheet goes on`() {
        fun plane(w: Int, h: Int, vararg dots: Pair<Int, Int>) = ByteArray(w * h).also { for ((x, y) in dots) it[y * w + x] = 7 }
        assertNull(PlaneShelf.cut(ByteArray(12), 4, 3))
        fun cut(w: Int, h: Int, vararg dots: Pair<Int, Int>) = PlaneShelf.cut(plane(w, h, *dots), w, h)!!.let { listOf(it.x, it.y, it.width, it.height) }
        assertEquals(listOf(3, 2, 3, 3), cut(10, 8, 4 to 3))
        assertEquals(listOf(2, 1, 6, 5), cut(10, 8, 3 to 4, 6 to 2))
        assertEquals(listOf(0, 0, 2, 2), cut(10, 8, 0 to 0))
        assertEquals(listOf(8, 6, 2, 2), cut(10, 8, 9 to 7))
        assertEquals(listOf(0, 0, 10, 8), cut(10, 8, 0 to 0, 9 to 7))
        assertEquals(listOf(0, 0, 1, 1), cut(1, 1, 0 to 0))
    }
}
