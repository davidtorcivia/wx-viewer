package zone.disinfo.wx.city.press

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore

/** Who comes to the boathouse in Boston, in every weather and warmth. */
class CityCastTest {
    private val numbers by lazy { File("src/debug/assets/cities/door.pack").readBytes().let { CityNumbers.of(CityPack.open(it, CityStore.sha256(it))) } }
    private val cast by lazy { CityCast(numbers) }

    /** A day of one weather from midnight on. */
    private fun day(weather: Weather, warmth: Double?) = Hours.of(0.0, List(24) { HourSky(weather, .6, 6.0, warmth) }, listOf(DayLight(6.8, 18.1)))

    private fun names(hours: Hours, hour: Double) = cast.at(hours, hour, Company.Weather).filter { !it.plant && !it.soft }.map { numbers.figures[it.figure].name to it.flat }

    private val warmths = mapOf(Weather.Snow to listOf(15.0, 31.0), Weather.Snowy to listOf(15.0, 38.0), Weather.Ice to listOf(25.0, 33.0), Weather.Heat to listOf(97.0))
    private fun each(what: (String, Hours) -> Unit) = Weather.entries.forEach { w -> for (t in warmths[w] ?: listOf(20.0, 42.0, 46.0, 50.0, 60.0, 72.0, 76.0, 88.0)) what("$w at $t", day(w, t)) }

    /** On the yard or between the racks, where a face can be seen. Boats, birds and the coat on its hook do not count. */
    private fun near(hours: Hours, hour: Double) = names(hours, hour).filter { (_, flat) -> numbers.flats[flat - 1].name.let { it == "yard" || it == "racks" } }.map { it.first }

    @Test
    fun thereIsAlwaysSomebodyAndEverySecondHourSomebodyElse() {
        val faults = ArrayList<String>()
        each { name, hours ->
            val day = (0..23).map { near(hours, it.toDouble()) }
            day.forEachIndexed { h, who -> if (who.isEmpty()) faults += "$name at $h: nobody" }
            for (h in 0..21) if (day[h] == day[h + 1] && day[h] == day[h + 2]) faults += "$name at $h: ${day[h]} for three hours"
        }
        assertEquals(emptyList<String>(), faults)
    }

    @Test
    fun nobodyRowsInTheFrostOrWearsWoolInTheHeat() {
        val rowing = setOf("eight", "eight2", "scull", "sail", "sailr", "lau", "wipeN", "oars", "mend", "hose", "cool")
        val wool = setOf("crate", "coach", "tele", "wait", "lunch")
        for (w in Weather.entries) for (h in 0..23) {
            if (w != Weather.Heat) assertEquals("$w at $h", emptySet<String>(), names(day(w, 30.0), h.toDouble()).map { it.first }.toSet() intersect rowing)
            if (w in setOf(Weather.Clear, Weather.Few, Weather.Overcast, Weather.Heat)) assertEquals("$w at $h", emptySet<String>(), names(day(w, 90.0), h.toDouble()).map { it.first }.toSet() intersect wool)
        }
        assertTrue("and they do row in autumn", names(day(Weather.Clear, 58.0), 10.0).any { it.first == "eight" })
    }

    /** At a whole hour, where the finger rests. */
    @Test
    fun nobodyStandsInAnother() = each { name, hours ->
        for (h in 0..23) {
            val boxes = cast.at(hours, h.toDouble(), Company.Weather).filter { !it.plant && !it.soft && numbers.flats[it.flat - 1].name.let { n -> n == "yard" || n == "racks" } }.map { numbers.figures[it.figure].name to cast.box(it) }
            for ((i, a) in boxes.withIndex()) for (b in boxes.drop(i + 1)) assertTrue("$name at $h: ${a.first} and ${b.first}", a.second[2] <= b.second[0] || b.second[2] <= a.second[0] || a.second[3] <= b.second[1] || b.second[3] <= a.second[1])
        }
    }

    /** The sky begins to change an hour before; people keep to the weather of the nearest hour, so nobody holds an umbrella under a dry sky. */
    @Test
    fun theyHaveTheWeatherOfTheNearestHour() {
        val spells = listOf(Spell(0.0, Weather.Clear), Spell(5.0, Weather.Rain))
        assertEquals(listOf(Weather.Clear, Weather.Clear, Weather.Rain, Weather.Rain), listOf(4.0, 4.4, 4.6, 5.0).map { CityCast.weatherAt(spells, it) })
    }
}
