package zone.disinfo.wx.ui

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.PrecipKind

class SkySceneTest {
    private fun luminance(c: Color): Double {
        fun f(v: Float) = if (v <= .04045f) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
        return .2126 * f(c.red) + .7152 * f(c.green) + .0722 * f(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
    }

    /** Every sun angle, cloud amount, precipitation kind and theme keeps the hero readable. */
    @Test
    fun textIsLegibleOnEverySky() {
        var worst = 99.0
        var worstSoft = 99.0
        var where = ""
        val kinds = listOf(null) + PrecipKind.entries
        for (dark in listOf(false, true)) for (altitude in listOf(-60, -18, -9, -4, -3, -2, 5, 40, 80)) for (temp in
            listOf(null) + (-40..120 step 4).map { it.toDouble() }) for (cloud in
            listOf(null, 0.0, 20.0, 50.0, 80.0, 100.0)) for (kind in kinds) for (rate in
            if (kind == null) listOf(0.0) else listOf(.01, .15, 1.0)) {
            val sky =
                SkyConditions(altitude.toDouble(), temp, cloud, kind, rateInPerHour = rate)
            val palette = skyPalette(sky, dark)
            // What the GPU paints between two stops is an sRGB blend of them.
            val painted =
                palette.stops +
                    palette.stops.zipWithNext { a, b ->
                        Color((a.red + b.red) / 2, (a.green + b.green) / 2, (a.blue + b.blue) / 2)
                    } +
                    listOf(palette.cloud, palette.cloudEdge, palette.sun, palette.glow)
            for (c in painted) {
                val strong = contrast(palette.ink, c)
                val soft = contrast(palette.inkSoft, c)
                if (soft < worstSoft) where = "$sky dark=$dark $c"
                worst = minOf(worst, strong)
                worstSoft = minOf(worstSoft, soft)
            }
        }
        assertTrue("ink $worst, soft ink $worstSoft at $where", worst >= 4.5 && worstSoft >= 4.5)
    }

    @Test
    fun groundKeepsItsTextLegible() {
        for (tenth in -400..1200 step 5) {
            val temp = tenth / 10.0
            assertTrue("day $temp", contrast(Color(0xff141312), groundColor(temp, false)) >= 4.5)
            assertTrue("night $temp", contrast(Color(0xfff7f3ea), groundColor(temp, true)) >= 4.5)
        }
    }

    /** The land has to stand out from the sky behind it at the same temperature. */
    @Test
    fun landIsDarkerThanADaySkyAndLighterThanANightSky() {
        for (temp in -20..110 step 5) {
            val day = skyPalette(SkyConditions(30.0, temp.toDouble()), false)
            val night = skyPalette(SkyConditions(-40.0, temp.toDouble()), true)
            assertTrue(day.horizon.okLightness - groundColor(temp.toDouble(), false).okLightness > .08f)
            assertTrue(groundColor(temp.toDouble(), true).okLightness - night.horizon.okLightness > .05f)
        }
    }

    @Test
    fun unknownCloudPaintsClearSkyWithoutStars() {
        val unknown = skyPalette(SkyConditions(-40.0), false)
        assertTrue(unknown.starsVisible == 0f)
        assertTrue(skyPalette(SkyConditions(-40.0, cloud = 0.0), false).starsVisible > .9f)
    }

    @Test
    fun themeTextClearsItsSurface() {
        for (dark in listOf(false, true)) {
            val c = wxColors(dark)
            for (text in listOf(c.ink, c.inkSoft, c.rainText, c.snowText, c.iceText, c.advisory))
                for (surface in listOf(c.paper, c.sunk))
                    assertTrue("$dark $text on $surface", contrast(text, surface) >= 4.5)
            assertTrue(contrast(c.onWarning, c.warningFill) >= 4.5)
            assertTrue(contrast(c.onWatch, c.watchFill) >= 4.5)
            for (mark in listOf(c.edge, c.rain, c.snow, c.ice, c.wind))
                assertTrue("$dark $mark", contrast(mark, c.paper) >= 3.0)
        }
    }
}
