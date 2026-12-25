package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import java.io.File
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/**
 * Every city that the press of the kit prints, from its pack to the last call of the chip: that the app takes it, reads all of it, has room for it, finds a place for the number on
 * every page, and prints hours of its own days and chosen weathers. Nothing in here knows a city by its name, so a new one is held as soon as it is in the catalogue.
 *
 * With PLACE_PACK=<pack> this one is held instead, before it is in the app, and what is in it and what is wrong or missing is written to PLACE_PROOF=<folder>, with the calls of the
 * prints, which scripts/cities/proof.js turns into pictures. scripts/places/add does all of this. With PLACE_NAMES=h16_5,rain-19,thunder-22+46 other moments are printed, with
 * PLACE_SIZE=412x1100 on another page; how the picture lies on it is told in page.json, so that scripts/cities/kit_golden.js can ask the web press for the same prints.
 */
class KitCitiesTest {
    private val proof = System.getenv("PLACE_PROOF")?.let(::File)
    private val trial = System.getenv("PLACE_PACK")?.let(::File)

    /** What the script has made of the app's pictures; without it any bytes, for only their number counts. */
    private val stock = object : PressStock {
        private fun picture(name: String, w: Int, h: Int) = Grey(w, h, proof?.let { File(it, "stock/$name.grey") }?.takeIf(File::exists)?.readBytes() ?: ByteArray(w * h))
        override fun grain() = PressStock.reckoned() + mapOf("tB" to picture("arcs", 512, 512), "tD" to picture("breaks", 1024, 1024), "tG" to picture("pricks", 512, 512))
        override fun clouds() = mapOf("cu" to picture("clouds", 1236, 1680), "dk" to picture("cover", 1236, 1680))
        override fun hairs(seed: Int) = picture("hairs", 824, 1784)
    }

    /** [wrong] keeps a city out of the app. [missing]: the app goes on without it, and people see that it is not there. */
    private class Found(val facts: JSONObject = JSONObject()) {
        val wrong = ArrayList<String>()
        val missing = ArrayList<String>()

        private fun plain(why: Refusal) = when (why) {
            Refusal.Newer, Refusal.Engine, Refusal.Version -> "made for a later press than this app has, and refused"
            Refusal.Table, Refusal.Missing -> "a word or number is not as this app needs it, and the pack is refused"
            Refusal.Licence -> "it does not say whose work is in it, and is refused"
            Refusal.Big -> "too large for a phone, and refused"
            else -> "not a whole, sound pack, and refused"
        }

        /** Whatever the app would refuse or fall over is told in its own words, and the next thing is looked at. */
        fun <T : Any> trying(what: String, work: () -> T?): T? = try {
            work()
        } catch (e: PackRefused) {
            null.also { wrong += "$what: ${plain(e.why)}. ${e.message}" }
        } catch (e: Exception) {
            null.also { wrong += "$what: $e" }
        }
    }

    private fun window(width: Double, height: Double, facts: CityFacts) = PressWindow(width, height, 2.0, 172.0, 46.0, height - 120, 1.612, PageLayout.numberHeight(facts, width, height))

    /** Four hours of the first day, a little after sunrise, at one, just before sunset and in the night, and four weathers that somebody chooses. */
    private fun names(city: CityFacts): List<String> = listOf(city.sunrise + .5, 13.0, city.sunset - .5, 22.5).map { clock ->
        val hour = Math.round(((clock - city.start) % 24 + 24) % 24 * 4) / 4.0
        "h" + (if (hour % 1 == 0.0) "%02d".format(hour.toInt()) else hour.toString().replace('.', '_'))
    } + listOf("rain-13", "thunder-22", "snow-12", "fog-8")

    /** `+46` behind a moment: step 46 of all that moves. */
    private fun moment(name: String): PressMoment = moment(name.substringBefore('+'), name.substringAfter('+', "").toDoubleOrNull())

    private fun moment(name: String, step: Double?): PressMoment =
        if (name[0] == 'h' && '-' !in name) PressMoment(name.drop(1).replace('_', '.').toDouble(), step ?: 0.0, step != null)
        else wish(Weather.entries.first { it.name.lowercase() == name.substringBefore('-') }, name.substringAfter('-').toDouble(), step)

    private fun wish(weather: Weather, clock: Double, step: Double? = null) = PressMoment(0.0, step ?: 0.0, step != null, Wish(weather, clock, .7))

    /** The page as the web press wants to be told it. */
    private fun told(placed: Placed): JSONObject = placed.page.run {
        fun box(b: FloatArray?) = b?.let { JSONArray(it.map(Float::toDouble)) } ?: JSONObject.NULL
        val cam = JSONObject().put("x0", lay.x0.toDouble()).put("y0", lay.y0.toDouble()).put("s", lay.dots / 2.0).put("w", lay.width / 2.0).put("slide", lay.slide.toDouble()).put("band", box(band) )
        if (wordsBox != null) cam.put("quiet", JSONArray(listOf(box(wordsBox), box(numberBox))))
        if (foot != null) cam.put("foot", box(foot))
        JSONObject().put("width", lay.width).put("height", lay.height).put("cam", cam)
    }

    private fun look(bytes: ByteArray): Found = Found().apply {
        val pack = trying("the file") { CityPack.open(bytes, CityStore.sha256(bytes)) } ?: return@apply
        facts.put("city", pack.city).put("name", pack.name).put("kind", pack.kind).put("version", pack.version).put("engine", pack.engine).put("format", CityPack.FORMAT)
            .put("licences", JSONArray(pack.licences.map { JSONObject().put("what", it.what).put("licence", it.licence) }))
        if (pack.version < 1) wrong += "the version is ${pack.version}: a catalogue takes 1 and higher"
        if (pack.kind != CityNumbers.KIND) return@apply Unit.also { wrong += "it is made for the press \"${pack.kind}\"; a page has only a city of the kind \"${CityNumbers.KIND}\"" }
        val numbers = trying("the numbers") { CityNumbers.of(pack) } ?: return@apply
        read(pack)
        if (trying("the strip of hours") { StripLand.of(pack) ?: Unit } == Unit) missing += "a land for the strip of hours: without one the strip has sky and weather only"
        if (numbers.city.air == null) missing += "\"air\", the box in which strokes fall over the first picture: the app takes ${numbers.air.map { Math.round(it) }}, what floor, beam and posts leave free"
        looks(pack, numbers)
        trying("the pages") { pages(numbers) }
        trying("the prints") { prints(pack, numbers) }
    }

    /** All that is in it, and that each piece of it needs no more memory than a phone has. */
    private fun Found.read(pack: CityPack) {
        for (part in pack.parts) trying("the part ${part.id}") {
            when (part.kind) {
                CityPack.Kind.Text -> pack.text(part.id)
                CityPack.Kind.Sheets -> {
                    val need = pack.roomFor(listOf(part.id))
                    if (need >= if (part.late) 110_000_000 else 90_000_000) wrong += "the part ${part.id} needs ${need / 1_000_000} MB of memory to be read"
                    pack.sheets(listOf(part.id), Long.MAX_VALUE) {}
                }
                CityPack.Kind.First -> pack.first()
                CityPack.Kind.Moods -> pack.moods()
                CityPack.Kind.Soft -> pack.pictures(part.id) { _, _ -> }
                CityPack.Kind.Unknown -> wrong += "the part ${part.id} is of a kind that this app does not know"
            }
        }
    }

    /** The finished pictures, one of which is there before the press is. A name or a size that the app does not take is passed over in silence, so it is counted here. */
    private fun Found.looks(pack: CityPack, numbers: CityNumbers) {
        var told = 0
        var taken = 0
        val case = object : PictureCase {
            override fun read(file: ByteArray) = CityPack.webpSize(file)?.let { (w, h) -> Pixels(w, h, IntArray(w * h)) }.also { taken++ }
            override fun bitmap(file: ByteArray): Bitmap? = null
            override fun bitmap(picture: Pixels): Bitmap = error("nobody asks for one")
            override fun file(picture: Pixels) = ByteArray(0)
        }
        val part = pack.parts.find { it.id == "looks" } ?: return Unit.also { wrong += "no finished pictures (the part \"looks\"): nothing would be there until the press prints" }
        pack.pictures(part.id) { _, _ -> told++ }
        if (trying("the finished pictures") { FinishedLooks.of(pack, numbers, case) } == null || taken != told) wrong += "of $told finished pictures the app takes $taken"
    }

    /** Every hour of the two days and every weather by day and by night, on the pages of today's phones: the mind of the press has numbers for all of them, and the number its place. */
    private fun Found.pages(numbers: CityNumbers) {
        val hours = numbers.example()
        val scene = CameraScene.of(numbers, hours, Company.Story)
        val mind = CityMind(numbers, hours, Company.Story)
        for ((w, h) in PAGES) {
            val placed = PageLayout.place(window(w, h, numbers.city), scene)
            if (placed.numberHeight == null) wrong += "no room for the number on a page of ${w.toInt()} x ${h.toInt()}"
            for (hour in 0..47) mind.frame(PressMoment(hour.toDouble()), placed.page)
            for (weather in Weather.entries) for (clock in listOf(9.0, 13.0, 22.0)) mind.frame(wish(weather, clock), placed.page)
        }
    }

    private fun Found.prints(pack: CityPack, numbers: CityNumbers) {
        val hours = numbers.example()
        val (width, height) = System.getenv("PLACE_SIZE")?.takeIf { proof != null }?.split('x')?.map(String::toDouble) ?: listOf(412.0, 892.0)
        val placed = PageLayout.place(window(width, height, numbers.city), CameraScene.of(numbers, hours, Company.Story))
        val page = placed.page
        val planes = PlaneShelf(pack, numbers, null)
        val workers = PlaneShelf.workers()
        val bell = Semaphore(0)
        val names = System.getenv("PLACE_NAMES")?.takeIf { proof != null }?.split(',') ?: names(numbers.city)
        proof?.let { File(it, "names.txt").writeText(names.joinToString("") { n -> "$n\n" }) }
        proof?.let { File(it, "page.json").writeText(told(placed).toString()) }
        try {
            PaperChip(proof).use { paper ->
                val hand = PressHand(CityMind(numbers, hours, Company.Story, planes.weights), planes, stock, { _, _ -> page }, workers) { bell.release() }
                hand.open()
                for (name in names) {
                    val moment = moment(name)
                    do {
                        val whole = hand.print(moment, page) && hand.isWhole && !hand.hurries
                        if (hand.hurries) Thread.sleep(40) else if (!whole) check(bell.tryAcquire(60, TimeUnit.SECONDS)) { "nobody works for $name" }
                        hand.work()
                    } while (!whole)
                    hand.print(moment, page)
                    paper.name(name)
                }
                facts.put("chip", paper.most)
                if (paper.most >= CHIP) wrong += "it takes ${paper.most / 1_000_000} MB on the graphics chip at ${page.lay.width} x ${page.lay.height} dots; at most ${CHIP / 1_000_000} are allowed"
            }
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun everyCityOfTheKitIsReadWholeAndPrinted() {
        val packs = trial?.let(::listOf) ?: PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }.map { File(PackKit.assets, "${it.city}.pack") }
        for (file in packs) {
            val found = look(file.readBytes())
            println("${file.name}: ${found.facts} missing ${found.missing}")
            if (trial != null) proof?.let { File(it, "place.json").writeText(found.facts.put("wrong", JSONArray(found.wrong)).put("missing", JSONArray(found.missing)).toString()) }
            assertEquals(file.name, emptyList<String>(), found.wrong)
        }
    }

    private companion object {
        val PAGES = listOf(360.0 to 640.0, 412.0 to 725.0, 412.0 to 892.0, 430.0 to 932.0)
        /** The limit that PressProofTest has for Boston on a page of this size. */
        const val CHIP = 70_000_000L
    }
}
