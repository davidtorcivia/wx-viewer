package zone.disinfo.wx.city.press

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore

/**
 * Boston from its pack to the last call of the chip, all of it the app's own but the chip: that is of paper, and counts. With PRESS_PROOF=<folder> it also writes
 * the calls there, and scripts/cities/proof.js prints them and holds the prints against those of the web press; PRESS_PACK=<pack> and PRESS_CITY=sample take
 * the other city. How: the first lines of that script.
 */
class PressProofTest {
    private val proof = System.getenv("PRESS_PROOF")?.let(::File)

    /** What the script has made of the app's pictures; without it any bytes, for only their number counts. */
    private val stock = object : PressStock {
        private fun picture(name: String, w: Int, h: Int) = Grey(w, h, proof?.let { File(it, "stock/$name.grey").readBytes() } ?: ByteArray(w * h))
        override fun grain() = PressStock.reckoned() + mapOf("tB" to picture("arcs", 512, 512), "tD" to picture("breaks", 1024, 1024), "tG" to picture("pricks", 512, 512))
        override fun clouds() = mapOf("cu" to picture("clouds", 1236, 1680), "dk" to picture("cover", 1236, 1680))
        override fun hairs(seed: Int) = picture("hairs", 824, 1784)
    }

    private val city = if (proof != null && System.getenv("PRESS_CITY") == "sample") Golden.sample else Golden.door
    private val pack = File(System.getenv("PRESS_PACK")?.takeIf { proof != null } ?: "src/debug/assets/cities/door.pack").readBytes()

    /** Prints [names] one after another as the loop does; each is whole before its name is said. */
    private fun print(paper: PaperChip, page: PressPage, names: List<String>): PressHand {
        val opened = CityPack.open(pack, CityStore.sha256(pack))
        val planes = PlaneShelf(opened, CityNumbers.of(opened), null)
        val mind = city.mind()
        val workers = PlaneShelf.workers()
        val bell = Semaphore(0)
        try {
            val hand = PressHand(mind, planes, stock, { _, _ -> page }, workers) { bell.release() }
            hand.open()
            for (name in names) {
                val moment = moment(name)
                do {
                    val whole = hand.print(moment, page) && mind.needs(moment).now.all(hand::shows)
                    if (!whole) assertTrue("nobody works for $name", bell.tryAcquire(60, TimeUnit.SECONDS))
                    hand.work()
                } while (!whole)
                hand.print(moment, page)
                paper.name(name)
            }
            return hand
        } finally {
            workers.shutdownNow()
        }
    }

    /** `h5_5` is an hour of the city's example, `rain-13` a weather at a clock; `+46` behind it is step 46 of all that moves. */
    private fun moment(name: String): PressMoment {
        val (what, step) = name.split('+').let { it[0] to it.getOrNull(1)?.toDouble() }
        val wish = if (Regex("h[0-9_]+").matches(what)) null else what.split('-').let { (weather, clock) -> Wish(Weather.entries.first { it.name.lowercase() == weather }, clock.toDouble(), .7) }
        return PressMoment(if (wish == null) what.drop(1).replace('_', '.').toDouble() else 0.0, step ?: 0.0, step != null, wish)
    }

    private fun page(width: Int, height: Int): PressPage {
        val page = city.page(city.sizes[0]).page
        val lay = page.lay
        return PressPage(PressLay(width, height, lay.x0, lay.y0, lay.dots * width / lay.width, lay.slide), page.wordsBox, page.numberBox, page.foot, page.band)
    }

    @Test
    fun bostonPrintsAndTakesNoMoreRoomThanItMay() {
        val names = proof?.let { File(it, "names.txt").readLines().filter(String::isNotBlank) } ?: listOf("h00", "h20", "rain-13", "snow-21", "wind-13")
        PaperChip(proof).use { paper ->
            print(paper, city.page(city.sizes[0]).page, names)
            println("824 x 1450: ${paper.mostDrawn} bytes of textures at the fullest draw, ${paper.most} at most, ${paper.bytes} in the end")
            assertTrue("${paper.most}", paper.most < 70_000_000)
        }
    }

    @Test
    fun theLargestWindowsStayUnderTheLimit() {
        for ((w, h) in listOf(824 to 1784, 1080 to 2400)) PaperChip().use { paper ->
            print(paper, page(w, h), listOf("h00", "h20", "wind-13"))
            println("$w x $h: ${paper.mostDrawn} bytes of textures at the fullest draw, ${paper.most} at most, ${paper.bytes} in the end")
            assertTrue("$w x $h: ${paper.most}", paper.most < if (w < 1000) 70_000_000 else 100_000_000)
        }
    }
}
