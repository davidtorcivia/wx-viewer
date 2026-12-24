package zone.disinfo.wx.print

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.Weather

/** The debug screen says word for word what the web page of Boston says. */
class CityWordsTest {
    private val numbers = CityPack.open(File("src/debug/assets/cities/door.pack").readBytes()).use(CityNumbers::of)
    private val words = CityWords(numbers, numbers.example())

    /** The page is measured once for all: whoever can be chosen must have been measured, or "Snow on the ground" gets a line that nobody left room for. */
    @Test
    fun aPageHasRoomForEveryWeatherThatCanBeChosen() {
        val all = words.all().map { it.headline to it.line }.toSet()
        for (h in 0 until CityWords.COUNT) assertTrue(words.at(h).run { headline to line } in all)
        for (weather in Weather.entries) for (clock in 0..23) assertTrue("$weather at $clock", words.chosen(weather, clock.toDouble()).run { headline to line } in all)
    }

    @Test
    fun theTwoDays() {
        val here = List(CityWords.COUNT) { words.at(it).run { "${words.date(it)}|${headline.joinToString(" ")}|$line|${words.temperature(it)}" } }
        val page = listOf(
            "Sunday, 2 PM|Some cloud, rain from 8 PM|Down to 45° by 3 AM.|59",
            "Sunday, 3 PM|Some cloud, rain from 8 PM|Down to 45° by 3 AM.|59",
            "Sunday, 4 PM|Some cloud, rain from 8 PM|Down to 45° by 3 AM.|59",
            "Sunday, 5 PM|Sunny, rain from 8 PM|Down to 45° by 3 AM.|58",
            "Sunday, 6 PM|Clear, rain from 8 PM|Down to 45° by 3 AM.|57",
            "Sunday, 7 PM|Clear, rain from 8 PM|Down to 45° by 3 AM.|55",
            "Sunday, 8 PM|Rain until 2 AM|Down to 45° by 3 AM.|52",
            "Sunday, 9 PM|Rain until 2 AM|Down to 45° by 3 AM.|51",
            "Sunday, 10 PM|Rain until 2 AM|Down to 45° by 3 AM.|50",
            "Sunday, 11 PM|Rain until 2 AM|Down to 45° by 3 AM.|49",
            "Monday, 12 AM|Rain until 2 AM|Down to 45° by 3 AM.|48",
            "Monday, 1 AM|Rain until 2 AM|Down to 45° by 3 AM.|47",
            "Monday, 2 AM|Clear, fog from 5 AM|Wind 5 mph.|46",
            "Monday, 3 AM|Clear, fog from 5 AM|Up to 58° by 2 PM.|45",
            "Monday, 4 AM|Clear, fog from 5 AM|Up to 58° by 2 PM.|45",
            "Monday, 5 AM|Fog until 10 AM|No boats go out before then.|46",
            "Monday, 6 AM|Fog until 10 AM|No boats go out before then.|46",
            "Monday, 7 AM|Fog until 10 AM|No boats go out before then.|46",
            "Monday, 8 AM|Fog until 10 AM|No boats go out before then.|46",
            "Monday, 9 AM|Fog until 10 AM, then sun|The first boats go out at 10 AM.|47",
            "Monday, 10 AM|Sunny, cloud from 2 PM|Up to 58° by 2 PM.|49",
            "Monday, 11 AM|Sunny, cloud from 2 PM|Up to 58° by 2 PM.|52",
            "Monday, 12 PM|Sunny, cloud from 2 PM|Up to 58° by 2 PM.|55",
            "Monday, 1 PM|Sunny, cloud from 2 PM|Wind 5 mph.|57",
            "Monday, 2 PM|Some cloud, clear from 6 PM|Down to 47° by 2 AM.|58",
            "Monday, 3 PM|Some cloud, clear from 6 PM|Down to 47° by 2 AM.|58",
            "Monday, 4 PM|Some cloud, clear from 6 PM|Down to 47° by 2 AM.|57",
            "Monday, 5 PM|Some cloud, clear from 6 PM|Down to 47° by 2 AM.|57",
            "Monday, 6 PM|Clear all night|Down to 47° by 2 AM.|56",
            "Monday, 7 PM|Clear all night|Down to 47° by 2 AM.|54",
            "Monday, 8 PM|Clear all night|Down to 47° by 2 AM.|53",
            "Monday, 9 PM|Clear all night|Down to 47° by 2 AM.|52",
            "Monday, 10 PM|Clear all night|Down to 47° by 2 AM.|51",
            "Monday, 11 PM|Clear all night|Down to 47° by 2 AM.|49",
            "Tuesday, 12 AM|Clear all night|Wind 5 mph.|48",
            "Tuesday, 1 AM|Clear, cloud from 7 AM|Wind 5 mph.|48",
            "Tuesday, 2 AM|Clear, cloud from 7 AM|Up to 60° by 12 PM.|47",
            "Tuesday, 3 AM|Clear, cloud from 7 AM|Up to 60° by 12 PM.|47",
            "Tuesday, 4 AM|Clear, cloud from 7 AM|Up to 60° by 12 PM.|47",
            "Tuesday, 5 AM|Clear, cloud from 7 AM|Up to 60° by 12 PM.|48",
            "Tuesday, 6 AM|Clear, cloud from 7 AM|Up to 60° by 12 PM.|50",
            "Tuesday, 7 AM|Some cloud, mild until evening|Up to 60° by 12 PM.|52",
            "Tuesday, 8 AM|Some cloud, mild until evening|Up to 60° by 12 PM.|54",
            "Tuesday, 9 AM|Some cloud, mild until evening|Up to 60° by 12 PM.|55",
            "Tuesday, 10 AM|Some cloud, mild until evening|Up to 60° by 12 PM.|57",
            "Tuesday, 11 AM|Some cloud, mild until evening|60° at noon.|59",
            "Tuesday, 12 PM|Some cloud, mild until evening|60°, the warmest of the day.|60",
            "Tuesday, 1 PM|Some cloud, mild until evening|60°, the warmest of the day.|60",
        )
        assertEquals(page.joinToString("\n"), here.joinToString("\n"))
    }

    @Test
    fun everyWeatherByDayAndByNight() {
        val here = Weather.entries.map { w -> "${w.name.lowercase()}|${listOf(12.0, 23.0).joinToString("/") { words.chosen(w, it).headline.joinToString(" ") }}|${words.chosen(w, 12.0).line}" }
        val page = listOf(
            "clear|Sunny and little wind/Clear all night|Wind 5 mph.",
            "few|Some cloud and little wind/Some cloud all night|Wind 7 mph.",
            "overcast|Grey sky and little wind/Grey sky all night|Wind 7 mph.",
            "fog|Fog until evening/Fog until morning|Wind 2 mph.",
            "drizzle|Drizzle until evening/Drizzle until morning|Wind 5 mph.",
            "rain|Rain until evening/Rain until morning|Wind 12 mph.",
            "thunder|Thunder until evening/Thunder until morning|Wind 22 mph.",
            "snow|Snow until evening/Snow until morning|Wind 5 mph.",
            "snowy|Snow on the ground and little wind/Snow on the ground all night|Wind 4 mph.",
            "wind|Strong wind, gusts to 50 mph/Strong wind, gusts to 50 mph|Wind 33 mph.",
            "heat|Very hot until evening/A hot night until morning|Wind 3 mph.",
            "ice|Ice until evening/Ice until morning|Wind 6 mph.",
            "smoke|Smoke until evening/Smoke until morning|Wind 3 mph.",
        )
        assertEquals(page.joinToString("\n"), here.joinToString("\n"))
        assertEquals(listOf(48, 41, 29), listOf(words.chosenTemperature(Weather.Rain, 12.0), words.chosenTemperature(Weather.Rain, 20.0), words.chosenTemperature(Weather.Snow, 8.0)))
    }
}
