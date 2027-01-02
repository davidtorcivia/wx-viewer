package zone.disinfo.wx.dress

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.CityDress
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.Dressing
import zone.disinfo.wx.sheet.SheetCatalogue
import zone.disinfo.wx.sheet.press.Dots
import zone.disinfo.wx.sheet.press.SheetFile
import zone.disinfo.wx.sheet.press.SheetPictures
import zone.disinfo.wx.sheet.press.SheetReader

/**
 * Opens a dress as the app does, with the reader of its press and over the very pack that the app has, and unpacks every part of it. What they refuse is thrown. Only one thing is not done: the pictures over a
 * land are WebP, which no computer here unpacks as a phone does. Of them it is held that they are there, whole, and of the size that is told.
 */
internal class DressProof {
    private var city: Triple<String, CityPack, CityNumbers>? = null
    private var land: Pair<String, SheetFile>? = null
    private val lands by lazy { checkNotNull(SheetCatalogue.read(File("src/main/assets/sheets/catalogue.json").readText())) }

    /** The pack of the app that has this checksum; null if it has none. */
    fun base(sha256: String): DressBase? = PackKit.catalogue.entries.find { it.sha256 == sha256 }?.let { DressBase(DressKind.City, it.city, sha256) } ?: lands.entries.find { it.sha256 == sha256 }?.let { DressBase(DressKind.Land, it.land, sha256) }

    /** The pack of [place] as the app has it today. */
    fun today(kind: DressKind, place: String): String? = if (kind == DressKind.City) PackKit.catalogue[place]?.sha256 else lands[place]?.sha256

    /** What the app says against a dress; null if it would wear it. */
    fun wrong(bytes: ByteArray, over: DressBase): String? = try {
        open(bytes, over)
        null
    } catch (e: PackRefused) {
        "${e.why}: ${e.message}"
    } catch (e: RuntimeException) {
        "$e"
    }

    private fun open(bytes: ByteArray, over: DressBase) {
        if (DressHead.isLand(bytes) != (over.kind == DressKind.Land)) throw PackRefused(Refusal.Head, "it is for the other press")
        if (over.kind == DressKind.City) city(bytes, over) else land(bytes, over)
    }

    private fun city(bytes: ByteArray, over: DressBase) {
        // Those of one place mostly come together, so one pack is kept open.
        val (_, pack, numbers) = city?.takeIf { it.first == over.sha256 } ?: CityPack.open(PackKit.file(over.place), over.sha256).let { Triple(over.sha256, it, CityNumbers.of(it)) }.also { city = it }
        val dressing = Dressing(CityDress.of(CityPack.open(bytes, PackKit.sha(bytes)), pack, numbers), numbers) { throw it }
        dressing.planes.use { shelf ->
            dressing.dress.figures.forEachIndexed { i, f -> shelf.sure(i) ?: throw PackRefused(Refusal.Missing, "nobody has drawn ${f.name}") }
        }
    }

    private fun land(bytes: ByteArray, over: DressBase) {
        val file = land?.takeIf { it.first == over.sha256 }?.second ?: SheetReader.open(File("src/main/assets/sheets/${over.place}.sheets").readBytes(), over.sha256, Whole).also { land = over.sha256 to it }
        val robe = SheetReader.dress(bytes, file)
        for (p in robe.parts) Whole.hold(robe.file.copyOfRange(robe.store + p.at, robe.store + p.at + p.size), p.width to p.height)
    }

    /** Knows no dots, only whether a picture is whole. */
    private object Whole : SheetPictures {
        override fun read(file: ByteArray, part: Int, shrink: Int): Dots? = null

        fun hold(b: ByteArray, told: Pair<Int, Int>) {
            val size = SheetReader.size(b) ?: throw PackRefused(Refusal.Damaged, "a part is no picture")
            if (size != told) throw PackRefused(Refusal.Damaged, "a picture is $size, not $told")
            val isWhole = if (b[0] == 'R'.code.toByte()) ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(4).toLong().let { it + 8 == b.size.toLong() } else String(b, b.size - 8, 4, Charsets.ISO_8859_1) == "IEND"
            if (!isWhole) throw PackRefused(Refusal.Damaged, "a picture ends too early")
        }
    }
}
