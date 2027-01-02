package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit

/** A finished picture comes and goes over the living print, so it must lie where that lies. Held for every city of the kit, on the pages of today's phones. */
class FinishedPlaceTest {
    private val sizes = object : PictureCase {
        override fun read(file: ByteArray) = CityPack.webpSize(file)?.let { (w, h) -> Pixels(w, h, IntArray(w * h)) }
        override fun bitmap(file: ByteArray): Bitmap? = null
        override fun bitmap(picture: Pixels): Bitmap = error("nobody asks for one")
        override fun file(picture: Pixels) = ByteArray(0)
    }

    /** In place of the city a ramp that says how far from the dot [about] one is, across or down. */
    private fun ruled(w: Int, h: Int, down: Boolean, about: Double) = Pixels(w, h, IntArray(w * h) { i -> 255 shl 24 or (128 + ((if (down) i / w else i % w) - about) * STEP).roundToInt().coerceIn(0, 255) })

    @Test
    fun aFinishedPictureLiesWhereThePrintLies() {
        var most = 0.0
        for (entry in PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }) {
            val bytes = PackKit.file(entry.city)
            CityPack.open(bytes, CityStore.sha256(bytes)).use { pack ->
                val numbers = CityNumbers.of(pack)
                val small = checkNotNull(FinishedLooks.of(pack, numbers, sizes)).at(CityLight(numbers).at(numbers.example(), 13.0))!!
                val scene = CameraScene.of(numbers, numbers.example(), Company.Weather)
                for ((w, h) in PAGES) {
                    val placed = PageLayout.place(PressWindow(w, h, 2.0, 172.0, 46.0, h - 120, 1.731, 78.88), scene)
                    val lay = placed.page.lay
                    // Where the land goes with the page its flats have parted, and only the colours are laid.
                    if (CitySource.isApart(numbers, lay.slide.toDouble(), isPrinted = true)) {
                        assertTrue("${entry.city} $w x $h", numbers.city.moves)
                        continue
                    }
                    val master = numbers.city.master
                    val place = FinishedLooks.place(numbers, placed.look)
                    for (down in listOf(false, true)) for (share in listOf(.3, .5, .7)) {
                        // This place on the glass, and the dot of the picture that the print has there.
                        val on = (if (down) h else w) * share
                        val side = if (down) 1 else 0
                        val onSheet = (if (down) lay.y0 else lay.x0) + on / placed.look.scale
                        val about = (onSheet - master[side]) / (master[side + 2] - master[side]) * (if (down) small.height else small.width) - .5
                        // As the source lays it, and as the page then hangs it: as large as the glass, from its lower edge.
                        val out = FirstPicture.fill(ruled(small.width, small.height, down, about), lay.width / (lay.dots / placed.look.scale), lay.height / (lay.dots / placed.look.scale), place)
                        val by = max(w / out.width, h / out.height)
                        val dot = (if (down) out.height - (h - on) / by else out.width / 2.0 + (on - w / 2) / by) - .5
                        fun told(i: Int) = ((if (down) out.dots[i * out.width + out.width / 2] else out.dots[out.height / 2 * out.width + i]) and 255).let { about + (it - 128) / STEP }
                        val told = told(dot.toInt()).let { it + (told(dot.toInt() + 1) - it) * (dot - dot.toInt()) }
                        val off = abs(told - about) * (w / out.width)
                        most = max(most, off)
                        assertTrue("${entry.city} $w x $h, ${if (down) "down" else "across"} at $share: $off dp off", off <= ROUNDED)
                    }
                }
            }
        }
        println("a finished picture lies at most $most dp off")
    }

    /** Over a print a picture whose near and far land lie otherwise than in the print would seem to go down and up. Before there is a print it is better than none. */
    @Test
    fun aLandThatHasPartedIsNotLaidOverAPrint() {
        for (entry in PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }) {
            val bytes = PackKit.file(entry.city)
            val numbers = CityPack.open(bytes, CityStore.sha256(bytes)).use(CityNumbers::of)
            for (slide in numbers.city.slides) {
                // What is nearest lies right; how far off is what lies farthest from it?
                val near = numbers.flats.maxByOrNull { abs(it.slide[1]) }!!.slide[1]
                val off = numbers.flats.maxOf { abs(it.slide[1] - near) } * abs(1 - slide)
                assertTrue("${entry.city} at $slide: $off units off", CitySource.isApart(numbers, slide, isPrinted = true) == off > .5)
            }
        }
    }

    private companion object {
        /** Dp: less than a dot of any phone's glass. The small ones have whole dots of 3 dp and more; .24 was measured at most, and 2.72 while nobody reckoned with how large the page hangs them. */
        const val ROUNDED = .3
        /** Levels of grey from one dot to the next. */
        const val STEP = 20.0
        val PAGES = listOf(360.0 to 640.0, 412.0 to 725.0, 412.0 to 892.0, 430.0 to 932.0)
    }
}
