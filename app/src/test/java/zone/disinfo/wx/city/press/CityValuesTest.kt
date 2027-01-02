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
}
