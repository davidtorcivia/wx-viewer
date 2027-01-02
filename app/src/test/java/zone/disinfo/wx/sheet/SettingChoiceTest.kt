package zone.disinfo.wx.sheet

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityCatalogue

class SettingChoiceTest {
    private class Town(val name: String, val lat: Double, val lon: Double, val metres: Double, val setting: Setting)

    /** Name, latitude, longitude, height in metres, setting. */
    private fun towns(text: String): List<Town> = text.trim().lines().filter { it.isNotBlank() }.map { line ->
        val (name, lat, lon, metres, land) = line.split('|').map(String::trim)
        Town(name, lat.toDouble(), lon.toDouble(), metres.toDouble(), Setting.entries.first { it.land == land })
    }

    private fun check(towns: List<Town>) {
        val wrong = towns.flatMap { t ->
            listOf(null, t.metres).mapNotNull { h -> SettingChoice.of(t.lat, t.lon, h).takeIf { it != t.setting }?.let { "${t.name}${if (h == null) "" else " at $h m"}: ${it.land}, not ${t.setting.land}" } }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** With and without the height: most phones will not know it. */
    @Test
    fun townsHaveTheLandATravellerExpects() {
        val all = towns(SURE)
        assertTrue("${all.size} towns", all.size >= 120)
        assertEquals("each once", all.size, all.distinctBy { it.name }.size)
        assertEquals("every setting", Setting.entries.toSet(), all.map { it.setting }.toSet())
        check(all)
    }

    /** Here one may think otherwise; NOTES.md of the design tells why. They stand here so that a line that is moved does not move them unseen. */
    @Test
    fun doubtfulTownsStayWhereTheyWerePut() = check(towns(DOUBTFUL))

    @Test
    fun abroadItIsTheNearestInKind() = check(towns(FAR))

    @Test
    fun aTownHighOverItsCountryHasSpruce() {
        for ((name, lat, lon, metres) in listOf(
            listOf("Big Bear Lake", 34.24, -116.91, 2060.0), listOf("Idyllwild", 33.74, -116.72, 1640.0), listOf("Government Camp", 45.30, -121.75, 1190.0), listOf("Angel Fire", 36.39, -105.29, 2560.0),
            listOf("Cloudcroft", 32.96, -105.74, 2640.0),
        )) assertEquals(name as String, Setting.Rockies, SettingChoice.of(lat as Double, lon as Double, metres as Double))
        assertEquals("a wrong height changes nothing", Setting.California, SettingChoice.of(38.58, -121.49, Double.NaN))
        assertEquals(Setting.California, SettingChoice.of(38.58, -121.49, 99_999.0))
        assertEquals("the hills of the East are not the Rockies", Setting.Appalachia, SettingChoice.of(35.76, -82.27, 2037.0))
    }

    @Test
    fun theCitiesKeepTheirCircles() {
        val catalogue = checkNotNull(CityCatalogue.read(File("src/main/assets/cities/catalogue.json").readText()))
        fun city(lat: Double, lon: Double) = SettingChoice.home(catalogue, lat, lon).city?.city
        val cities = catalogue.entries.filter { it.around != null }
        assertEquals(setOf("atl", "augusta", "chicago", "dallas", "dc", "denver", "detroit", "door", "houston", "la", "miami", "minneapolis", "nola", "ny", "philly", "phoenix", "sandiego", "seattle", "sf"), cities.map { it.city }.toSet())
        for (c in cities) {
            val o = c.around!!
            assertEquals(c.name, c.city, city(o.lat, o.lon))
            val north = o.km / 111.2
            assertEquals("${c.name}, just inside", c.city, city(o.lat + north * .98, o.lon))
            assertNull("${c.name}, just outside", city(o.lat + north * 1.02, o.lon))
        }
        // Without its city each of them is still in a land that fits, for the day on which a pack is broken.
        assertEquals(
            listOf(Setting.South, Setting.South, Setting.Lakes, Setting.Plains, Setting.Marsh, Setting.Rockies, Setting.Lakes, Setting.Marsh, Setting.South, Setting.California, Setting.Florida, Setting.Midwest, Setting.South, Setting.Marsh, Setting.Marsh, Setting.Southwest, Setting.California, Setting.Northwest, Setting.California),
            listOf("atl", "augusta", "chicago", "dallas", "dc", "denver", "detroit", "door", "houston", "la", "miami", "minneapolis", "nola", "ny", "philly", "phoenix", "sandiego", "seattle", "sf").map { n -> catalogue[n]!!.around!!.let { SettingChoice.of(it.lat, it.lon) } },
        )
        assertNull("the river stands for no place", city(38.63, -90.20))
        val nowhere = SettingChoice.home(catalogue, Double.NaN, 0.0)
        assertNull(nowhere.city)
        assertEquals(Setting.Plains, nowhere.setting)
    }

    @Test
    fun everyPlaceOnEarthHasASetting() {
        for (lat in -90..90) for (lon in -360..360 step 3) assertNotNull(SettingChoice.of(lat.toDouble(), lon.toDouble()))
        assertEquals("across the date line", SettingChoice.of(52.0, 179.0), SettingChoice.of(52.0, -181.0))
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, 91.0)) assertEquals(Setting.Plains, SettingChoice.of(bad, -100.0))
        assertEquals(Setting.Plains, SettingChoice.of(40.0, Double.NaN))
    }

    /** Lines drawn by hand must not leave crumbs of a third land between two. Every setting is one area or a few large ones. */
    @Test
    fun noCrumbsLieBetweenTheLands() {
        val rows = (0..100).map { 24.6 + it * .25 }
        val columns = (0..230).map { -124.9 + it * .25 }
        val grid = rows.map { lat -> columns.map { SettingChoice.of(lat, it) } }
        val seen = Array(rows.size) { BooleanArray(columns.size) }
        val crumbs = ArrayList<String>()
        for (r in rows.indices) for (c in columns.indices) if (!seen[r][c]) {
            val land = ArrayList<Pair<Int, Int>>()
            val open = ArrayDeque(listOf(r to c))
            seen[r][c] = true
            while (open.isNotEmpty()) {
                val (y, x) = open.removeFirst()
                land += y to x
                for (dy in -1..1) for (dx in -1..1) {
                    val at = y + dy to x + dx
                    if (at.first in rows.indices && at.second in columns.indices && !seen[at.first][at.second] && grid[at.first][at.second] == grid[y][x]) {
                        seen[at.first][at.second] = true
                        open += at
                    }
                }
            }
            if (land.size < 6) crumbs += "${grid[r][c].land} at ${rows[r]}, ${columns[c]}: ${land.size}"
        }
        assertEquals("", crumbs.joinToString("\n"))
    }

    @Test
    fun theLeavesGoByLatitudeHeightAndSea() {
        fun months(lat: Double, lon: Double, metres: Double? = null) = SettingChoice.leafless(lat, lon, metres).sorted()
        assertEquals("Leadville", listOf(1, 2, 3, 4, 5, 10, 11, 12), months(39.25, -106.29, 3100.0))
        assertEquals("Stonington, Maine", listOf(1, 2, 3, 4, 11, 12), months(44.16, -68.67))
        assertEquals("Red Cloud", listOf(1, 2, 3, 4, 11, 12), months(40.09, -98.52, 520.0))
        assertEquals("Washington", listOf(1, 2, 3, 12), months(38.90, -77.04))
        assertEquals("Seattle, by the mild sea", listOf(1, 2, 3, 12), months(47.61, -122.33))
        assertEquals("Thibodaux", listOf(1, 2, 12), months(29.80, -90.82))
        assertEquals("Okeechobee", emptyList<Int>(), months(27.24, -80.83))
        assertEquals("Honolulu", emptyList<Int>(), months(21.31, -157.86))
        assertEquals("Anchorage", listOf(1, 2, 3, 4, 5, 10, 11, 12), months(61.22, -149.90))
        assertEquals("Midway, north of the line of the palms", emptyList<Int>(), months(28.21, -177.38))
        assertEquals("Austin", listOf(1, 2, 12), months(30.27, -97.74))
        assertEquals("Des Moines", listOf(1, 2, 3, 4, 11, 12), months(41.59, -93.62))
        assertEquals("Evansville", listOf(1, 2, 3, 12), months(37.97, -87.57))
        assertEquals("Ely", listOf(1, 2, 3, 4, 11, 12), months(39.25, -114.89))
        assertEquals("Buenos Aires", listOf(6, 7, 8), months(-34.6, -58.38, 25.0))
        assertTrue("no bare tree in January south of the Line", 1 !in months(-37.8, 145.0))
        assertEquals(emptyList<Int>(), months(Double.NaN, 0.0))
        // July has leaves in all of the lower 48, and where January has leaves too it is the far south.
        for (r in 0..100) for (c in 0..115) (24.6 + r * .25 to -124.9 + c * .5).let { (lat, lon) ->
            assertTrue("$lat, $lon", months(lat, lon).none { it in 6..9 })
            assertTrue("$lat, $lon", 1 in months(lat, lon) || lat < 30.75)
        }
    }

    @Test
    fun whereNoLeafFallsBareIsTheDryHalfOfTheYear() {
        val none = CityCatalogue(emptyList())
        assertEquals(setOf(11, 12, 1, 2, 3, 4), SettingChoice.home(none, 27.24, -80.83).bare)
        assertEquals("Darwin", (5..10).toSet(), SettingChoice.home(none, -12.46, 130.84).bare)
        SettingChoice.home(none, 44.16, -68.67).run { assertEquals(leafless, bare) }
        assertEquals("green all the year, and no print for a dry season", emptySet<Int>(), SettingChoice.home(none, 25.90, -97.50).bare)
    }

    private companion object {
        const val SURE = """
Ely NV | 39.25 | -114.89 | 1962 | greatbasin
Eureka NV | 39.51 | -115.96 | 1970 | greatbasin
Winnemucca NV | 40.97 | -117.74 | 1310 | greatbasin
Tonopah NV | 38.07 | -117.23 | 1840 | greatbasin
Austin TX | 30.27 | -97.74 | 150 | hillcountry
San Antonio TX | 29.42 | -98.49 | 200 | hillcountry
Honolulu HI | 21.31 | -157.86 | 5 | hawaii
Anchorage | 61.22 | -149.90 | 30 | alaska
Red Cloud NE | 40.09 | -98.52 | 520 | plains
Lincoln NE | 40.81 | -96.70 | 360 | midwest
Omaha NE | 41.26 | -95.94 | 330 | midwest
North Platte NE | 41.12 | -100.77 | 855 | plains
Scottsbluff NE | 41.87 | -103.66 | 1180 | plains
Wichita KS | 37.69 | -97.34 | 400 | plains
Dodge City KS | 37.75 | -100.02 | 760 | plains
Goodland KS | 39.35 | -101.71 | 1125 | plains
Kansas City MO | 39.10 | -94.58 | 275 | midwest
Oklahoma City OK | 35.47 | -97.52 | 365 | plains
Tulsa OK | 36.15 | -95.99 | 220 | plains
Amarillo TX | 35.19 | -101.84 | 1100 | plains
Lubbock TX | 33.58 | -101.86 | 990 | plains
Dallas TX | 32.78 | -96.80 | 130 | plains
Abilene TX | 32.45 | -99.73 | 520 | plains
Fargo ND | 46.88 | -96.79 | 275 | plains
Bismarck ND | 46.81 | -100.78 | 515 | plains
Minot ND | 48.23 | -101.30 | 490 | plains
Sioux Falls SD | 43.55 | -96.73 | 450 | midwest
Pierre SD | 44.37 | -100.35 | 440 | plains
Des Moines IA | 41.59 | -93.62 | 290 | midwest
Iowa City IA | 41.66 | -91.53 | 205 | midwest
Peoria IL | 40.69 | -89.59 | 150 | midwest
Springfield IL | 39.80 | -89.65 | 180 | midwest
Indianapolis IN | 39.77 | -86.16 | 220 | midwest
Miles City MT | 46.41 | -105.84 | 720 | plains
Billings MT | 45.78 | -108.50 | 950 | plains
Cheyenne WY | 41.14 | -104.82 | 1850 | plains
Lamar CO | 38.09 | -102.62 | 1105 | plains
Pueblo CO | 38.25 | -104.61 | 1430 | plains
Walla Walla WA | 46.06 | -118.34 | 290 | plains
Leadville CO | 39.25 | -106.29 | 3100 | rockies
Aspen CO | 39.19 | -106.82 | 2440 | rockies
Boulder CO | 40.01 | -105.27 | 1630 | rockies
Colorado Springs CO | 38.83 | -104.82 | 1840 | rockies
Durango CO | 37.28 | -107.88 | 1990 | rockies
Steamboat Springs CO | 40.48 | -106.83 | 2050 | rockies
Jackson WY | 43.48 | -110.76 | 1900 | rockies
Cody WY | 44.53 | -109.06 | 1530 | rockies
Laramie WY | 41.31 | -105.59 | 2190 | rockies
Bozeman MT | 45.68 | -111.04 | 1460 | rockies
Missoula MT | 46.87 | -113.99 | 980 | rockies
Helena MT | 46.59 | -112.04 | 1180 | rockies
Kalispell MT | 48.20 | -114.31 | 900 | rockies
Sun Valley ID | 43.70 | -114.35 | 1800 | rockies
Coeur d'Alene ID | 47.68 | -116.78 | 665 | rockies
Salt Lake City UT | 40.76 | -111.89 | 1290 | rockies
Park City UT | 40.65 | -111.50 | 2100 | rockies
Truckee CA | 39.33 | -120.18 | 1775 | rockies
South Lake Tahoe CA | 38.94 | -119.98 | 1900 | rockies
Mammoth Lakes CA | 37.65 | -118.97 | 2400 | rockies
Deadwood SD | 44.38 | -103.73 | 1380 | rockies
Portland ME | 43.66 | -70.26 | 20 | maine
Stonington ME | 44.16 | -68.67 | 10 | maine
Bar Harbor ME | 44.39 | -68.20 | 15 | maine
Bangor ME | 44.80 | -68.78 | 36 | maine
Presque Isle ME | 46.68 | -68.02 | 135 | maine
Portsmouth NH | 43.07 | -70.76 | 6 | maine
Concord NH | 43.21 | -71.54 | 88 | maine
North Conway NH | 44.05 | -71.13 | 160 | maine
Burlington VT | 44.48 | -73.21 | 60 | maine
Montpelier VT | 44.26 | -72.58 | 160 | maine
Phoenix AZ | 33.45 | -112.07 | 330 | southwest
Tucson AZ | 32.22 | -110.97 | 730 | southwest
Yuma AZ | 32.69 | -114.63 | 43 | southwest
Sedona AZ | 34.87 | -111.76 | 1320 | southwest
Page AZ | 36.91 | -111.46 | 1310 | southwest
Las Vegas NV | 36.17 | -115.14 | 610 | southwest
Palm Springs CA | 33.83 | -116.55 | 145 | southwest
Barstow CA | 34.90 | -117.02 | 660 | southwest
Furnace Creek CA | 36.46 | -116.87 | -58 | southwest
St. George UT | 37.10 | -113.58 | 870 | southwest
Moab UT | 38.57 | -109.55 | 1230 | southwest
Albuquerque NM | 35.08 | -106.65 | 1620 | southwest
Santa Fe NM | 35.69 | -105.94 | 2190 | southwest
Taos NM | 36.41 | -105.57 | 2120 | southwest
Las Cruces NM | 32.32 | -106.77 | 1190 | southwest
Roswell NM | 33.39 | -104.52 | 1090 | southwest
El Paso TX | 31.76 | -106.49 | 1140 | southwest
Terlingua TX | 29.32 | -103.62 | 880 | southwest
New Orleans LA | 29.95 | -90.07 | 1 | south
Thibodaux LA | 29.80 | -90.82 | 4 | south
Lafayette LA | 30.22 | -92.02 | 11 | south
Shreveport LA | 32.52 | -93.75 | 43 | south
Natchez MS | 31.56 | -91.40 | 60 | south
Jackson MS | 32.30 | -90.18 | 85 | south
Biloxi MS | 30.40 | -88.89 | 6 | south
Memphis TN | 35.15 | -90.05 | 100 | south
Pine Bluff AR | 34.23 | -92.00 | 68 | south
Mobile AL | 30.69 | -88.04 | 3 | south
Montgomery AL | 32.37 | -86.30 | 73 | south
Tallahassee FL | 30.44 | -84.28 | 60 | south
Pensacola FL | 30.42 | -87.22 | 30 | south
Albany GA | 31.58 | -84.16 | 60 | south
Macon GA | 32.84 | -83.63 | 115 | south
Houston TX | 29.76 | -95.37 | 15 | south
Beaumont TX | 30.08 | -94.13 | 5 | south
Miami FL | 25.76 | -80.19 | 2 | florida
Key West FL | 24.56 | -81.78 | 2 | florida
Okeechobee FL | 27.24 | -80.83 | 8 | florida
Orlando FL | 28.54 | -81.38 | 30 | florida
Tampa FL | 27.95 | -82.46 | 3 | florida
Fort Myers FL | 26.64 | -81.87 | 3 | florida
Naples FL | 26.14 | -81.79 | 2 | florida
Gainesville FL | 29.65 | -82.32 | 50 | florida
Daytona Beach FL | 29.21 | -81.02 | 3 | florida
Jacksonville FL | 30.33 | -81.66 | 5 | florida
Newburyport MA | 42.81 | -70.87 | 10 | marsh
Barnstable MA | 41.70 | -70.30 | 10 | marsh
Providence RI | 41.82 | -71.41 | 20 | marsh
New Haven CT | 41.31 | -72.92 | 18 | marsh
Montauk NY | 41.04 | -71.95 | 10 | marsh
Atlantic City NJ | 39.36 | -74.42 | 2 | marsh
Lewes DE | 38.77 | -75.14 | 4 | marsh
Annapolis MD | 38.98 | -76.49 | 12 | marsh
Baltimore MD | 39.29 | -76.61 | 10 | marsh
Washington DC | 38.90 | -77.04 | 10 | marsh
Norfolk VA | 36.85 | -76.29 | 2 | marsh
Wilmington NC | 34.23 | -77.94 | 9 | marsh
Charleston SC | 32.78 | -79.93 | 3 | marsh
Savannah GA | 32.08 | -81.09 | 6 | marsh
Brunswick GA | 31.15 | -81.49 | 3 | marsh
Duluth MN | 46.79 | -92.10 | 210 | lakes
Grand Marais MN | 47.75 | -90.33 | 190 | lakes
Marquette MI | 46.54 | -87.40 | 200 | lakes
Grand Marais MI | 46.67 | -85.99 | 200 | lakes
Traverse City MI | 44.76 | -85.62 | 180 | lakes
Detroit MI | 42.33 | -83.05 | 180 | lakes
Grand Rapids MI | 42.96 | -85.67 | 195 | lakes
Green Bay WI | 44.51 | -88.01 | 180 | lakes
Milwaukee WI | 43.04 | -87.91 | 190 | lakes
Chicago IL | 41.88 | -87.63 | 180 | lakes
Michigan City IN | 41.71 | -86.90 | 190 | lakes
Cleveland OH | 41.50 | -81.69 | 200 | lakes
Erie PA | 42.13 | -80.09 | 200 | lakes
Buffalo NY | 42.89 | -78.88 | 180 | lakes
Rochester NY | 43.16 | -77.61 | 155 | lakes
Oswego NY | 43.46 | -76.51 | 90 | lakes
Marshall NC | 35.80 | -82.68 | 500 | appalachia
Asheville NC | 35.60 | -82.55 | 650 | appalachia
Boone NC | 36.22 | -81.67 | 1015 | appalachia
Roanoke VA | 37.27 | -79.94 | 285 | appalachia
Charlottesville VA | 38.03 | -78.48 | 180 | appalachia
Charleston WV | 38.35 | -81.63 | 180 | appalachia
Elkins WV | 38.93 | -79.85 | 590 | appalachia
Knoxville TN | 35.96 | -83.92 | 270 | appalachia
Chattanooga TN | 35.05 | -85.31 | 205 | appalachia
Hazard KY | 37.25 | -83.19 | 265 | appalachia
Pittsburgh PA | 40.44 | -80.00 | 230 | appalachia
State College PA | 40.79 | -77.86 | 350 | appalachia
Scranton PA | 41.41 | -75.66 | 230 | appalachia
Binghamton NY | 42.10 | -75.92 | 260 | appalachia
Woodstock NY | 42.04 | -74.12 | 170 | appalachia
Seattle WA | 47.61 | -122.33 | 50 | northwest
La Conner WA | 48.39 | -122.50 | 5 | northwest
Olympia WA | 47.04 | -122.90 | 30 | northwest
Forks WA | 47.95 | -124.39 | 90 | northwest
Portland OR | 45.52 | -122.68 | 15 | northwest
Eugene OR | 44.05 | -123.09 | 130 | northwest
Astoria OR | 46.19 | -123.83 | 7 | northwest
Coos Bay OR | 43.37 | -124.22 | 3 | northwest
Hood River OR | 45.71 | -121.52 | 50 | northwest
Eureka CA | 40.80 | -124.16 | 12 | northwest
San Francisco CA | 37.77 | -122.42 | 16 | california
Sacramento CA | 38.58 | -121.49 | 9 | california
Fresno CA | 36.74 | -119.79 | 94 | california
Bakersfield CA | 35.37 | -119.02 | 123 | california
Monterey CA | 36.60 | -121.89 | 8 | california
Cambria CA | 35.56 | -121.08 | 20 | california
Santa Barbara CA | 34.42 | -119.70 | 15 | california
San Diego CA | 32.72 | -117.16 | 19 | california
Napa CA | 38.30 | -122.29 | 6 | california
Redding CA | 40.59 | -122.39 | 172 | california
Mendocino CA | 39.31 | -123.80 | 47 | california
Sonora CA | 37.98 | -120.38 | 545 | california
"""

        const val DOUBTFUL = """
Fallon NV | 39.47 | -118.78 | 1208 | greatbasin
Carson City NV | 39.16 | -119.77 | 1463 | greatbasin
Wendover UT | 40.74 | -114.03 | 1330 | greatbasin
Tooele UT | 40.53 | -112.30 | 1540 | greatbasin
Delta UT | 39.35 | -112.58 | 1415 | greatbasin
Milford UT | 38.40 | -113.01 | 1510 | greatbasin
Burns OR | 43.59 | -119.05 | 1264 | greatbasin
Lakeview OR | 42.19 | -120.35 | 1463 | greatbasin
Nampa ID | 43.58 | -116.56 | 768 | greatbasin
Baker NV | 39.01 | -114.12 | 1620 | greatbasin
Ogden UT | 41.22 | -111.97 | 1310 | rockies
Provo UT | 40.23 | -111.66 | 1387 | rockies
Pocatello ID | 42.87 | -112.45 | 1360 | rockies
Bishop CA | 37.36 | -118.40 | 1264 | rockies
Susanville CA | 40.42 | -120.65 | 1275 | rockies
Alturas CA | 41.48 | -120.54 | 1332 | rockies
Minden NV | 38.95 | -119.77 | 1440 | rockies
Caliente NV | 37.61 | -114.51 | 1342 | rockies
Beatty NV | 36.91 | -116.76 | 1008 | southwest
Dayton OH | 39.76 | -84.19 | 225 | midwest
Mansfield OH | 40.76 | -82.52 | 380 | midwest
Lima OH | 40.74 | -84.11 | 265 | midwest
Findlay OH | 41.04 | -83.65 | 237 | midwest
Fort Wayne IN | 41.08 | -85.14 | 240 | midwest
Lafayette IN | 40.42 | -86.89 | 185 | midwest
Terre Haute IN | 39.47 | -87.41 | 150 | midwest
Evansville IN | 37.97 | -87.57 | 118 | midwest
Gibson City IL | 40.47 | -88.37 | 229 | midwest
Champaign IL | 40.12 | -88.24 | 225 | midwest
Joliet IL | 41.53 | -88.08 | 165 | midwest
Rockford IL | 42.27 | -89.09 | 218 | midwest
Quincy IL | 39.94 | -91.41 | 180 | midwest
Carbondale IL | 37.73 | -89.22 | 127 | midwest
Cape Girardeau MO | 37.31 | -89.52 | 107 | midwest
Hannibal MO | 39.71 | -91.36 | 150 | midwest
Columbia MO | 38.95 | -92.33 | 231 | midwest
St. Joseph MO | 39.77 | -94.85 | 250 | midwest
Lawrence KS | 38.97 | -95.24 | 264 | midwest
Dubuque IA | 42.50 | -90.66 | 188 | midwest
Cedar Rapids IA | 41.98 | -91.67 | 247 | midwest
Mason City IA | 43.15 | -93.20 | 343 | midwest
Sioux City IA | 42.50 | -96.40 | 335 | midwest
Rochester MN | 44.02 | -92.47 | 317 | midwest
Mankato MN | 44.16 | -94.00 | 240 | midwest
St. Cloud MN | 45.56 | -94.16 | 316 | midwest
Marshall MN | 44.45 | -95.79 | 355 | midwest
La Crosse WI | 43.80 | -91.24 | 203 | midwest
Eau Claire WI | 44.81 | -91.50 | 240 | midwest
Jackson MI | 42.25 | -84.40 | 285 | midwest
Battle Creek MI | 42.32 | -85.18 | 250 | midwest
Ann Arbor MI | 42.28 | -83.74 | 256 | midwest
Norfolk NE | 42.03 | -97.42 | 465 | plains
Grand Island NE | 40.92 | -98.34 | 568 | plains
Manhattan KS | 39.18 | -96.57 | 311 | plains
Joplin MO | 37.08 | -94.51 | 307 | plains
Watertown SD | 44.90 | -97.11 | 528 | plains
Mitchell SD | 43.71 | -98.03 | 396 | plains
Rolla MO | 37.95 | -91.77 | 341 | appalachia
Poplar Bluff MO | 36.76 | -90.39 | 105 | south
Cairo IL | 37.00 | -89.18 | 96 | south
South Bend IN | 41.68 | -86.25 | 212 | lakes
Kalamazoo MI | 42.29 | -85.59 | 239 | lakes
Georgetown TX | 30.63 | -97.68 | 230 | hillcountry
San Marcos TX | 29.88 | -97.94 | 187 | hillcountry
New Braunfels TX | 29.70 | -98.12 | 192 | hillcountry
Fredericksburg TX | 30.28 | -98.87 | 516 | hillcountry
Kerrville TX | 30.05 | -99.14 | 500 | hillcountry
Leakey TX | 29.73 | -99.76 | 490 | hillcountry
Uvalde TX | 29.21 | -99.79 | 277 | hillcountry
Junction TX | 30.49 | -99.77 | 521 | hillcountry
Mason TX | 30.75 | -99.23 | 472 | hillcountry
Llano TX | 30.76 | -98.68 | 314 | hillcountry
Lampasas TX | 31.06 | -98.18 | 313 | hillcountry
Rocksprings TX | 30.02 | -100.21 | 732 | hillcountry
Brady TX | 31.14 | -99.34 | 511 | hillcountry
Waco TX | 31.55 | -97.15 | 143 | plains
Temple TX | 31.10 | -97.34 | 219 | plains
Killeen TX | 31.12 | -97.73 | 270 | plains
San Angelo TX | 31.46 | -100.44 | 562 | plains
Lockhart TX | 29.88 | -97.67 | 158 | plains
Pleasanton TX | 28.97 | -98.48 | 114 | plains
Del Rio TX | 29.36 | -100.90 | 304 | southwest
Eagle Pass TX | 28.71 | -100.50 | 222 | southwest
Denver CO | 39.74 | -104.99 | 1609 | rockies
Trinidad CO | 37.17 | -104.50 | 1835 | plains
Casper WY | 42.85 | -106.32 | 1560 | plains
Great Falls MT | 47.50 | -111.30 | 1010 | plains
Rapid City SD | 44.08 | -103.23 | 980 | plains
Spokane WA | 47.66 | -117.43 | 570 | rockies
Boise ID | 43.62 | -116.20 | 820 | greatbasin
Twin Falls ID | 42.56 | -114.46 | 1140 | greatbasin
Yakima WA | 46.60 | -120.51 | 325 | plains
Wenatchee WA | 47.42 | -120.31 | 240 | plains
Bend OR | 44.06 | -121.31 | 1105 | rockies
Klamath Falls OR | 42.22 | -121.78 | 1250 | rockies
Medford OR | 42.33 | -122.87 | 420 | northwest
Reno NV | 39.53 | -119.81 | 1370 | greatbasin
Elko NV | 40.83 | -115.76 | 1540 | greatbasin
Cedar City UT | 37.68 | -113.06 | 1780 | rockies
Grand Junction CO | 39.06 | -108.55 | 1400 | southwest
Flagstaff AZ | 35.20 | -111.65 | 2106 | rockies
Midland TX | 32.00 | -102.08 | 850 | plains
Laredo TX | 27.51 | -99.51 | 137 | southwest
Brownsville TX | 25.90 | -97.50 | 10 | south
Tyler TX | 32.35 | -95.30 | 165 | south
Little Rock AR | 34.75 | -92.29 | 100 | south
Fayetteville AR | 36.06 | -94.16 | 425 | appalachia
Springfield MO | 37.21 | -93.29 | 395 | appalachia
St. Louis MO | 38.63 | -90.20 | 140 | midwest
Paducah KY | 37.08 | -88.60 | 104 | south
Nashville TN | 36.16 | -86.78 | 170 | appalachia
Louisville KY | 38.25 | -85.76 | 142 | appalachia
Cincinnati OH | 39.10 | -84.51 | 147 | appalachia
Columbus OH | 39.96 | -83.00 | 275 | midwest
Akron OH | 41.08 | -81.52 | 306 | appalachia
Bloomington IN | 39.17 | -86.53 | 235 | appalachia
Birmingham AL | 33.52 | -86.80 | 187 | appalachia
Charlotte NC | 35.23 | -80.84 | 230 | appalachia
Raleigh NC | 35.78 | -78.64 | 96 | appalachia
Greenville SC | 34.85 | -82.39 | 295 | appalachia
Columbia SC | 34.00 | -81.03 | 89 | south
Fayetteville NC | 35.05 | -78.88 | 70 | south
Greenville NC | 35.61 | -77.37 | 17 | marsh
Richmond VA | 37.54 | -77.44 | 50 | marsh
Philadelphia PA | 39.95 | -75.17 | 12 | marsh
Hartford CT | 41.76 | -72.69 | 18 | marsh
Worcester MA | 42.26 | -71.80 | 146 | marsh
Springfield MA | 42.10 | -72.59 | 21 | appalachia
Albany NY | 42.65 | -73.75 | 45 | appalachia
Lake Placid NY | 44.28 | -73.98 | 550 | appalachia
Syracuse NY | 43.05 | -76.15 | 120 | lakes
Lansing MI | 42.73 | -84.56 | 265 | midwest
Toledo OH | 41.65 | -83.54 | 187 | lakes
Madison WI | 43.07 | -89.40 | 266 | midwest
Wausau WI | 44.96 | -89.63 | 365 | lakes
Minneapolis MN | 44.98 | -93.27 | 255 | midwest
Bemidji MN | 47.47 | -94.88 | 410 | lakes
"""

        const val FAR = """
Kailua-Kona | 19.64 | -155.99 | 5 | hawaii
Volcano | 19.44 | -155.24 | 1220 | hawaii
Naalehu | 19.06 | -155.59 | 205 | hawaii
Kahului | 20.89 | -156.47 | 5 | hawaii
Hana | 20.76 | -155.99 | 30 | hawaii
Lanai City | 20.83 | -156.92 | 490 | hawaii
Kaunakakai | 21.09 | -157.02 | 3 | hawaii
Lihue | 21.98 | -159.37 | 60 | hawaii
Puuwai | 21.90 | -160.20 | 10 | hawaii
Midway | 28.21 | -177.38 | 4 | hawaii
Willow | 61.75 | -150.05 | 67 | alaska
Homer | 59.64 | -151.55 | 29 | alaska
Seward | 60.10 | -149.44 | 5 | alaska
Valdez | 61.13 | -146.35 | 10 | alaska
Cordova | 60.54 | -145.76 | 10 | alaska
Tok | 63.34 | -142.99 | 500 | alaska
Eagle | 64.79 | -141.20 | 270 | alaska
Bethel | 60.79 | -161.76 | 10 | alaska
Gambell | 63.78 | -171.74 | 5 | alaska
Utqiagvik | 71.29 | -156.79 | 3 | alaska
Adak | 51.88 | -176.65 | 5 | alaska
Shemya | 52.72 | 174.11 | 30 | alaska
Yakutat | 59.55 | -139.73 | 10 | northwest
Skagway | 59.46 | -135.31 | 10 | northwest
Sitka | 57.05 | -135.33 | 8 | northwest
Hyder | 55.92 | -130.02 | 10 | northwest
Prince Rupert | 54.32 | -130.32 | 40 | northwest
Whitehorse | 60.72 | -135.06 | 640 | rockies
Dawson | 64.06 | -139.43 | 320 | rockies
Beaver Creek | 62.38 | -140.87 | 650 | rockies
Old Crow | 67.57 | -139.83 | 250 | rockies
Provideniya | 64.42 | -173.23 | 10 | plains
Fairbanks | 64.84 | -147.72 | 136 | alaska
Juneau | 58.30 | -134.42 | 17 | northwest
Ketchikan | 55.34 | -131.65 | 5 | northwest
Kodiak | 57.79 | -152.41 | 10 | alaska
Dutch Harbor | 53.89 | -166.54 | 5 | alaska
Nome | 64.50 | -165.41 | 6 | alaska
Hilo | 19.71 | -155.08 | 18 | hawaii
San Juan | 18.47 | -66.11 | 8 | florida
Nassau | 25.05 | -77.35 | 5 | florida
Vancouver | 49.26 | -123.11 | 70 | northwest
Banff | 51.18 | -115.57 | 1383 | rockies
Calgary | 51.05 | -114.07 | 1045 | plains
Saskatoon | 52.13 | -106.67 | 480 | plains
Winnipeg | 49.90 | -97.14 | 240 | plains
Thunder Bay | 48.38 | -89.25 | 200 | lakes
Toronto | 43.65 | -79.38 | 76 | lakes
Ottawa | 45.42 | -75.70 | 70 | lakes
Montreal | 45.50 | -73.57 | 30 | maine
Quebec | 46.81 | -71.21 | 60 | maine
Halifax | 44.65 | -63.58 | 20 | maine
St. John's | 47.56 | -52.71 | 10 | maine
Tijuana | 32.51 | -117.04 | 20 | california
Hermosillo | 29.07 | -110.96 | 210 | southwest
Monterrey | 25.67 | -100.31 | 540 | southwest
Cancun | 21.16 | -86.85 | 5 | florida
London | 51.51 | -.13 | 11 | marsh
Dublin | 53.35 | -6.26 | 20 | northwest
Edinburgh | 55.95 | -3.19 | 47 | northwest
Bergen | 60.39 | 5.32 | 12 | northwest
Amsterdam | 52.37 | 4.90 | 0 | marsh
Copenhagen | 55.68 | 12.57 | 5 | marsh
Helsinki | 60.17 | 24.94 | 10 | lakes
Reykjavik | 64.15 | -21.94 | 15 | maine
Rome | 41.90 | 12.50 | 21 | california
Lisbon | 38.72 | -9.14 | 20 | california
Innsbruck | 47.27 | 11.39 | 574 | rockies
Prague | 50.08 | 14.44 | 200 | appalachia
Kyiv | 50.45 | 30.52 | 179 | plains
Cairo | 30.04 | 31.24 | 23 | southwest
Riyadh | 24.71 | 46.68 | 612 | southwest
Cape Town | -33.92 | 18.42 | 10 | california
Singapore | 1.35 | 103.82 | 15 | florida
Kyoto | 35.01 | 135.77 | 50 | appalachia
Shanghai | 31.23 | 121.47 | 4 | south
Alice Springs | -23.70 | 133.88 | 545 | southwest
Melbourne | -37.81 | 144.96 | 31 | california
Auckland | -36.85 | 174.76 | 20 | northwest
Buenos Aires | -34.60 | -58.38 | 25 | plains
Santiago | -33.45 | -70.67 | 570 | california
La Paz | -16.50 | -68.15 | 3640 | rockies
"""
    }
}
