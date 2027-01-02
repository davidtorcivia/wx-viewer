package zone.disinfo.wx.city.press

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit

/**
 * The cities whose packs ask for more than the first engine, moment by moment: every number of the last pass, the whole palette, who is there and the ink of the words, against the web press.
 * A weather at a clock is held twice: chosen by hand, and as an hour of a forecast, which is what the page shows.
 * `values-<city>.json.gz` is made from the pack in the app by scripts/cities/kit_golden.js, so a new pack needs a new one.
 */
class CityValuesTest {
    @Test
    fun everyNumberOfTheNewCitiesIsThatOfTheWebPress() {
        val web = WebValues()
        val asks = PackKit.catalogue.entries.filter { it.engine > 1 }.map { it.city }
        assertTrue("$asks", asks.isNotEmpty())
        for (city in asks) {
            val bytes = PackKit.file(city)
            web.hold(city, bytes, CityNumbers.of(CityPack.open(bytes, CityStore.sha256(bytes))), web.told(city))
        }
        assertTrue("no downpour was seen, ${web.poured}", web.poured.isNotEmpty())
        assertTrue("${web.wrong.size} are wrong:\n${web.wrong.take(60).joinToString("\n")}", web.wrong.isEmpty())
    }

    /** What a pack says about the words in a weather at a clock holds for a forecast as for a weather chosen by hand, at every hour. */
    @Test
    fun theWordsOfAForecastHaveTheInkOfTheirWeather() {
        for (city in PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }.map { it.city }) {
            val numbers = CityNumbers.of(PackKit.file(city).let { CityPack.open(it, CityStore.sha256(it)) })
            for (weather in Weather.entries) {
                val mind = WebValues().forecast(numbers, weather)
                fun ink(m: PressMoment) = mind.pen(mind.light(m)).let { it.ink to it.number }
                for (h in 0..47) assertEquals("$city $weather at hour $h", ink(PressMoment(0.0, wish = Wish(weather, h % 24.0, .7))), ink(PressMoment(h.toDouble())))
            }
        }
    }

    /**
     * The press knows a dark number only by how much light it asks for behind it, .1645 or more, and opens the sky for it. A pale one must never ask for so much, not even in the minute
     * in which its ink turns: for some minutes of Augusta's evening it stood on a cream sky, where nobody could read it.
     */
    @Test
    fun onlyADarkNumberAsksForALightGround() {
        val page = PressPage(PressLay(824, 1784, 0f, 0f, 2f, 1f), floatArrayOf(-60f, -60f, 472f, 172f), floatArrayOf(193f, 188f, 392f, 316f), null, floatArrayOf(34f, 76f), 412.0)
        var turning = 0
        for (city in PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }.map { it.city }) {
            val numbers = CityNumbers.of(PackKit.file(city).let { CityPack.open(it, CityStore.sha256(it)) })
            for (weather in listOf(Weather.Clear, Weather.Rain)) {
                val mind = WebValues().forecast(numbers, weather)
                for (step in 0 until 24 * 20) {
                    val moment = PressMoment(step / 20.0)
                    val pen = mind.pen(mind.light(moment))
                    val asks = mind.frame(moment, page).qb3[2]
                    assertEquals("$city $weather at ${step / 20.0}: ${pen.number} asks for $asks", pen.number == WordInk.Dark, asks > .1645f)
                    if (pen.number == WordInk.Pale && pen.numberSure < 1) turning++
                }
            }
        }
        assertTrue("no ink turned", turning > 0)
    }
}
