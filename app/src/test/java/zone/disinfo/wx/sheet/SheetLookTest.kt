package zone.disinfo.wx.sheet

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assume.assumeTrue
import org.junit.Test
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.MoonNight
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.sheet.press.Dots
import zone.disinfo.wx.sheet.press.SheetPictures
import zone.disinfo.wx.sheet.press.SheetReader

/**
 * For the eye: finished pictures and the strip of hours of the lands, as raw dots. With SHEET_LOOK=<folder> only; scripts/sheets/look.py unpacks the pictures of the packs there (nothing here can read WebP), and makes
 * PNG of what is written. The hour, the lie on the glass and the strip are those of the page.
 */
class SheetLookTest {
    private class Unpacked(private val folder: File, private val sizes: (Int) -> Pair<Int, Int>) : SheetPictures {
        override fun read(file: ByteArray, part: Int, shrink: Int): Dots {
            val (w, h) = sizes(part)
            val all = File(folder, "$part.rgba").readBytes()
            val sw = w / shrink
            val sh = h / shrink
            val out = ByteBuffer.allocateDirect(sw * sh * 4).order(ByteOrder.nativeOrder())
            if (shrink == 1) out.put(all) else for (y in 0 until sh) for (x in 0 until sw) out.put(all, (y * shrink * w + x * shrink) * 4, 4)
            out.flip()
            return Dots(sw, sh, out)
        }
    }

    private fun open(folder: File, land: String): SheetPack {
        val file = File("src/main/assets/sheets/$land.sheets").readBytes()
        val length = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
        val parts = org.json.JSONObject(String(file, 16, length)).getJSONArray("parts")
        return SheetReader.open(file, land, Unpacked(File(folder, land)) { i -> parts.getJSONObject(i).let { it.getInt("w") to it.getInt("h") } })
    }

    private fun write(p: Pixels, to: File) {
        val b = ByteBuffer.allocate(8 + p.dots.size * 4)
        b.putInt(p.width).putInt(p.height)
        p.dots.forEach(b::putInt)
        to.writeBytes(b.array())
    }

    @Test
    fun look() {
        val folder = System.getenv("SHEET_LOOK")?.let(::File) ?: return assumeTrue(false)
        for (land in checkNotNull(folder.list { f, n -> File(f, n).isDirectory }).sorted()) {
            val pack = open(folder, land)
            pack.warm()
            for ((name, hours) in DAYS) {
                val told = SheetHours(hours, 40.0)
                for ((glass, w) in GLASSES) {
                    val seat = SheetCamera.place(w, pack)
                    val scene = SheetScene(pack, CityForecast(hours), told, seat, emptyList()) { SheetSkyline.of(land) }
                    if (glass == "412") write(scene.strip.paint(0, 1100, 2f), File(folder, "$land-$name-strip.raw"))
                    for (h in if (glass == "412") listOf(0f, 7f, 9.5f, 9.8f, 10f, 11f, 13.4f, 15f, 18f) else listOf(7f)) {
                        val begun = System.nanoTime()
                        write(pack.still(told.state(h), seat.place, w.width.toInt(), w.height.toInt()), File(folder, "$land-$name-$glass-$h.raw"))
                        val inks = scene.inks(h, null)
                        println("$land $name $glass $h: ${(System.nanoTime() - begun) / 1_000_000} ms, words ${Integer.toHexString(inks.words)} number ${Integer.toHexString(inks.number)} at ${seat.number?.top} high ${seat.number?.height}, ${told.state(h)}")
                    }
                }
            }
            pack.close()
        }
    }

    companion object {
        /** From five in the morning: two days with something of everything. */
        internal val DAYS = mapOf(
            "july" to Hours.of(5.0, sky(4 to HourSky(Weather.Clear, .05, 6.0), 4 to HourSky(Weather.Few, .45, 9.0), 2 to HourSky(Weather.Overcast, .8, 14.0), 3 to HourSky(Weather.Thunder, .8, 24.0), 3 to HourSky(Weather.Few, .4, 9.0), 12 to HourSky(Weather.Clear, 0.0, 4.0),
                8 to HourSky(Weather.Rain, .6, 12.0), 4 to HourSky(Weather.Drizzle, .5, 6.0), 8 to HourSky(Weather.Fog, .7, 2.0)), listOf(DayLight(5.9, 20.6)), listOf(MoonNight(.45, 19.0, 29.0)), day = 200),
            "january" to Hours.of(5.0, sky(5 to HourSky(Weather.Overcast, .6, 9.0), 6 to HourSky(Weather.Snow, .6, 12.0), 5 to HourSky(Weather.Overcast, .7, 9.0), 20 to HourSky(Weather.Snowy, .3, 6.0), 12 to HourSky(Weather.Clear, .1, 6.0)), listOf(DayLight(7.3, 16.9)), listOf(MoonNight(.5, 17.0, 31.0)), day = 15),
        )

        private fun sky(vararg of: Pair<Int, HourSky>) = of.flatMap { (n, sky) -> List(n) { sky.let { HourSky(it.weather, it.amount, it.wind, if (it.weather == Weather.Snow || it.weather == Weather.Snowy) 25.0 else 60.0) } } }

        /** 412 x 892, 360 x 640 and a phone on its side, as the page measures them. */
        internal val GLASSES = mapOf(
            "412" to PressWindow(412.0, 892.0, 2.0, 208.0, 52.0, 752.0, 1.612, 85.9), "360" to PressWindow(360.0, 640.0, 2.0, 170.0, 44.0, 518.0, 1.612, 85.9),
            "side" to PressWindow(503.0, 412.0, 2.0, 0.0, 0.0, 412.0, 1.612, 0.0),
        )
    }
}
