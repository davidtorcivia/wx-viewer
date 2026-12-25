package zone.disinfo.wx.sheet.press

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.sheet.MoonAt

/** The picture without a chip. That it is the picture of the press, scripts/sheets/proof.js says. */
class SheetStillTest {
    private val pack = SheetKit.open(SheetKit.sample())

    private fun print(h: SheetHour, w: Int = 206, height: Int = 376) = pack.still(h, SheetKit.PLACE, w, height)
    private fun Pixels.at(x: Int, y: Int, unit: Float = width / 412f) = dots[(y * unit).toInt() * width + (x * unit).toInt()]
    private fun assertNear(want: Int, got: Int, by: Int = 2) = assertTrue("${SheetKit.colour(got)}, not ${SheetKit.colour(want)}", SheetKit.near(want, got, by))

    @Test
    fun lightsAreMixedByTheHour() {
        val p = print(hour(sun = 21.5))
        assertEquals(206 * 376, p.dots.size)
        assertTrue(p.dots.all { it ushr 24 == 255 })
        // Half the noon and half the low light.
        assertNear(0xd0b48e, p.at(20, 560))
        // The woman in the light of the hour: half way to a tint of 1, .8, .6.
        assertNear(0x405666, p.at(220, 530))
    }

    @Test
    fun atNightInkLiesOnAll() {
        val p = print(hour(sun = -30.0, clock = 23.0))
        // Only what is night itself: its plate, and no ink again, for it has one of its own.
        assertNear(0x707070, p.at(20, 560))
    }

    @Test
    fun aWashTakesTheColourOutOfAPlate() {
        val file = SheetKit.sample { getJSONArray("lights").getJSONObject(0).put("wash", JSONArray(listOf(1, 1, 1, .5))) }
        // Half of 0xe0d8bc, half of its grey.
        assertNear(0xdcd8ca, SheetKit.open(file).still(hour(), SheetKit.PLACE, 206, 376).at(20, 560))
    }

    /** The rockies have such a light: its wash makes the lightest dots a little lighter than white, and then night falls on them. */
    @Test
    fun aWashMayMakeWhiterThanWhiteAlsoAtNight() {
        val file = SheetKit.sample(pictures = { picture(140, 252, 0xffffffff.toInt()) }) { getJSONArray("lights").getJSONObject(3).put("plate", 13).put("wash", JSONArray(listOf(1.3, 1.3, 1.3, 1))) }
        assertNear(0xffffff, SheetKit.open(file).still(hour(sun = 35.0, cloud = 1.0), SheetKit.PLACE, 206, 376).at(20, 560))
        SheetKit.open(file).still(hour(sun = -30.0, clock = 23.0, cloud = 1.0), SheetKit.PLACE, 206, 376)
    }

    @Test
    fun noTreeShowsBeforeItsTimeOrAfterIt() {
        val p = SheetKit.open(SheetKit.twoTrees())
        fun at(white: Double, x: Int) = p.still(hour(white = white), SheetKit.PLACE, 206, 376).at(x, 560)
        // Before the turn: the old land, and behind the edge the new one without its tree. After it: the new land; before the edge nothing more is said of the old tree, for it did not stand here.
        assertNear(0xc0c0f0, at(.44, 20))
        assertNear(0xe0d8bc, at(.44, 400))
        assertNear(0xf0f0f0, at(.47, 20))
        assertNear(0xf0f0f0, at(.47, 400))
    }

    @Test
    fun shadowsFollowWhoeverCastsThem() {
        assertNear(0xb3ada9, print(hour()).at(140, 620), 3)
        // With her goes her shadow.
        assertNear(0xe0d8bc, print(hour(clock = 20.0)).at(140, 620))
    }

    @Test
    fun theMoonStandsWhereItsWaySaysAndNeverBehindLetters() {
        val night = hour(sun = -30.0, clock = 23.0, moon = MoonAt(.5f, 1f))
        // Highest at y 250: inside the number, so it is not there.
        assertNear(0x707070, print(night).at(210, 250))
        assertNear(0xe6e6e6, print(night.copy(moon = MoonAt(1f, 1f))).at(400, 300), 20)
    }

    @Test
    fun theStormHasCutsOnItsOwnSideOnly() {
        val before = print(hour(storm = .02))
        val after = print(hour(storm = 1.0))
        assertNear(0x505860, after.at(20, 560), 4)
        assertTrue(before.at(120, 330) != after.at(120, 330))
        // The board hangs there in its black, whatever the wind does to it.
        assertTrue(SheetKit.colour(after.at(120, 320)), (after.at(120, 320) and 255) < 0x50)
        // A leaf, and none of it far away.
        assertTrue(after.at(200, 300) != after.at(200, 340))
    }

    @Test
    fun aSmallPictureOfTheWallIsTheSame() {
        val small = print(hour(sun = 21.5), 52, 94)
        assertNear(0xd0b48e, small.at(20, 560))
    }
}
