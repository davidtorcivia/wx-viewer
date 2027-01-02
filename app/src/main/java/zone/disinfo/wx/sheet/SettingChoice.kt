package zone.disinfo.wx.sheet

import kotlin.math.abs
import zone.disinfo.wx.city.CityCatalogue
import zone.disinfo.wx.city.CityEntry

/** The sixteen settings; [land] is the name of the file, as SHEET.md has it. */
internal enum class Setting(val land: String) {
    Plains("plains"), Rockies("rockies"), Maine("maine"), Southwest("southwest"), South("south"), Florida("florida"), Marsh("marsh"), Lakes("lakes"), Appalachia("appalachia"),
    Northwest("northwest"), California("california"), Alaska("alaska"), Hawaii("hawaii"), HillCountry("hillcountry"), Midwest("midwest"), GreatBasin("greatbasin"),
}

/**
 * Where a place is at home: in the scene of a [city], or, without one, in its [setting], which every place has.
 * [leafless]: the months, 1 to 12, in which its trees stand bare, empty where they never do. [bare]: the months of the picture `bare`: those, or where there are none
 * the dry half of the year.
 */
internal class Home(val city: CityEntry?, val setting: Setting, val leafless: Set<Int>, val bare: Set<Int>)

/**
 * Which setting a place has. The phone decides it by this table alone, from latitude and longitude, and from the height in metres where somebody knows it; no place is sent anywhere.
 *
 * The lines follow the land and not the states: crests, the foot of the mountains, the end of the tide, the belt of woods round the Lakes. They are drawn by hand and good to some ten miles, which is less
 * than the land itself takes to change. The first area that holds a place has it; so an area may be drawn carelessly where an earlier one lies over it. What lies in none is open land, the Plains:
 * from the wheat of the Dakotas to the plains of Texas.
 */
internal object SettingChoice {
    /** Cities first, by their circles in the [catalogue]. */
    fun home(catalogue: CityCatalogue, lat: Double, lon: Double, metres: Double? = null): Home {
        val setting = of(lat, lon, metres)
        val leafless = leafless(lat, lon, metres)
        return Home(if (isPlace(lat, lon)) catalogue.near(lat, lon) else null, setting, leafless, bare(setting, leafless, lat))
    }

    /** The setting, as if there were no cities. */
    fun of(lat: Double, lon: Double, metres: Double? = null): Setting {
        // Nobody lives there; it is a broken number, and the page must not stay empty for it.
        if (!isPlace(lat, lon)) return Setting.Plains
        val east = around(lon)
        val height = metres?.takeIf { it.isFinite() && it in -500.0..9000.0 }
        return if (lat in 24.0..49.5 && east in -128.0..-66.0) near(lat, east, height) else far(lat, east, height)
    }

    private fun isPlace(lat: Double, lon: Double) = lat.isFinite() && lon.isFinite() && abs(lat) <= 90

    private fun around(lon: Double) = ((lon + 180) % 360 + 360) % 360 - 180

    /* ---------------------------------------------------------------- the lower 48, and what of their neighbours lies in the same frame */

    private fun near(lat: Double, lon: Double, height: Double?): Setting {
        val setting = AREAS.firstOrNull { it.holds(lat, lon) }?.setting ?: Setting.Plains
        // A town high over its own country has spruce and snow about it: Big Bear over the orange groves, Angel Fire over the adobe, Government Camp over the wet firs.
        val timber = when (setting) {
            Setting.California -> 1400.0
            Setting.Northwest -> 1100.0
            Setting.Southwest, Setting.GreatBasin, Setting.Plains -> if (lon < -103.5) 2350.0 else return setting
            else -> return setting
        }
        return if (height != null && height >= timber) Setting.Rockies else setting
    }

    /** An area by its corners, latitude and longitude in turn; the last one is joined to the first. */
    private class Area(val setting: Setting, vararg val at: Double) {
        fun holds(lat: Double, lon: Double): Boolean {
            var inside = false
            var j = at.size - 2
            for (i in at.indices step 2) {
                if (at[i] > lat != at[j] > lat && lon < (at[j + 1] - at[i + 1]) * (lat - at[i]) / (at[j] - at[i]) + at[i + 1]) inside = !inside
                j = i
            }
            return inside
        }
    }

    private val AREAS = listOf(
        // The peninsula, from the St. Marys and the Suwannee to the Keys, and the Bahamas.
        Area(Setting.Florida, 30.75, -80.8, 30.75, -82.1, 30.6, -83.0, 30.0, -83.4, 29.0, -83.6, 26.0, -82.9, 23.9, -82.9, 23.9, -72.0, 27.5, -72.0, 30.75, -79.5),
        // Maine, New Hampshire, Vermont to Lake Champlain; the St. Lawrence below Montreal and the shores of Fundy beyond them.
        Area(
            Setting.Maine, 45.1, -73.4, 43.6, -73.35, 42.75, -73.25, 42.72, -71.3, 42.85, -71.1, 42.87, -70.5, 43.0, -65.9, 49.6, -65.9, 49.6, -69.0, 47.5, -71.9, 46.3, -72.9, 45.6, -74.0,
        ),
        // Farm country of lower Michigan, out of reach of the lake snow.
        Area(Setting.Midwest, 43.3, -85.1, 43.3, -84.2, 42.9, -83.9, 42.4, -83.65, 41.9, -83.8, 41.2, -83.9, 41.2, -85.3, 42.4, -85.35),
        // The Lakes: both peninsulas of Michigan, the woods of birch and spruce in the north, and in the south a strip of shore with its lake snow, from Chicago to Syracuse and Watertown.
        Area(
            Setting.Lakes, 49.6, -95.5, 47.2, -95.6, 46.2, -95.0, 45.9, -93.2, 45.3, -91.5, 45.0, -90.3, 44.75, -88.9, 44.1, -88.75, 43.3, -88.4, 42.5, -88.25, 41.9, -88.05, 41.45, -87.7, 41.45, -86.9,
            41.6, -86.0, 41.65, -84.8, 41.35, -83.9, 41.3, -83.0, 41.25, -82.2, 41.2, -81.3, 41.5, -80.7, 41.85, -79.9, 42.1, -79.4, 42.4, -78.9, 42.7, -78.3, 42.85, -77.4, 42.85, -76.3, 42.95, -75.7,
            43.7, -75.6, 44.3, -75.3, 45.0, -74.6, 45.6, -74.0, 46.3, -72.9, 47.5, -71.9, 49.6, -69.0,
        ),
        // Salt marsh and tide: Cape Ann to the St. Marys, inland to where the rivers fall, at Trenton, Baltimore, Washington, Richmond.
        Area(
            Setting.Marsh, 42.87, -70.4, 42.85, -71.1, 42.72, -71.3, 42.3, -71.95, 41.95, -72.2, 41.95, -72.8, 41.3, -73.3, 41.1, -73.9, 40.75, -74.6, 40.35, -74.95, 40.05, -75.6, 39.75, -75.85,
            39.55, -76.4, 39.4, -76.9, 39.1, -77.4, 38.3, -77.65, 37.6, -77.7, 37.0, -77.6, 36.5, -77.5, 35.7, -77.6, 35.1, -77.6, 34.5, -78.2, 33.8, -79.2, 33.0, -80.3, 32.3, -81.35, 31.2, -81.8,
            30.75, -81.9, 30.75, -79.5, 35.0, -74.5, 40.0, -69.0, 42.87, -69.0,
        ),
        // Ridges and hollows: Adirondacks, Catskills and Berkshires, the long ridges and the plateau behind them, the Piedmont at their foot, the hills of Kentucky and Tennessee.
        Area(
            Setting.Appalachia, 45.1, -74.7, 45.1, -73.0, 42.7, -71.2, 41.0, -72.5, 40.0, -75.2, 39.0, -77.0, 37.5, -77.4, 36.5, -77.5, 35.6, -78.3, 35.3, -79.2, 34.95, -80.3, 34.85, -81.2, 34.55, -82.2,
            34.25, -83.3, 34.1, -84.6, 33.6, -85.4, 33.2, -86.6, 33.35, -87.3, 34.1, -87.6, 34.6, -88.0, 35.4, -88.0, 36.6, -88.0, 37.3, -88.0, 37.7, -87.3, 38.2, -86.7, 38.9, -86.9, 39.3, -86.75,
            39.3, -86.3, 38.9, -85.6, 39.15, -85.0, 39.35, -84.5, 39.3, -83.4, 39.6, -82.8, 40.3, -82.4, 40.8, -82.0, 41.4, -81.9, 42.0, -80.0, 42.9, -78.5, 43.0, -76.0, 44.1, -75.8,
        ),
        // The Ozarks and the Ouachitas: the same oak ridges and hollows, west of the great river.
        Area(
            Setting.Appalachia, 38.5, -91.2, 38.3, -92.8, 37.5, -93.6, 36.9, -94.3, 35.6, -94.7, 35.2, -94.6, 34.3, -94.6, 34.3, -93.0, 34.9, -92.7, 35.4, -91.9, 36.5, -90.8, 37.3, -90.0, 38.0, -90.4,
        ),
        // Low, warm, slow water: the coastal plain from Fayetteville to the Rio Grande, and up the great river to the mouth of the Ohio.
        Area(
            Setting.South, 37.2, -88.0, 37.2, -90.5, 36.3, -91.5, 35.6, -92.0, 34.9, -92.7, 34.2, -93.0, 34.2, -94.6, 33.8, -95.5, 32.6, -95.9, 31.3, -96.1, 30.7, -96.6, 29.7, -96.9, 28.9, -97.5,
            27.8, -98.0, 26.0, -98.6, 24.0, -98.4, 24.0, -97.0, 28.3, -94.0, 28.3, -89.0, 29.0, -84.5, 29.0, -83.6, 30.0, -83.4, 30.75, -82.9, 30.75, -81.8, 32.3, -81.2, 33.0, -80.2, 33.8, -79.1,
            34.5, -78.1, 35.1, -77.5, 35.7, -77.5, 36.5, -77.5, 35.6, -81.0, 35.2, -85.0, 35.4, -88.0,
        ),
        // Limestone, live oak and clear rivers: the edge of the Balcones from Georgetown to Uvalde, and the plateau behind it.
        Area(
            Setting.HillCountry, 30.75, -97.5, 30.2, -97.55, 29.8, -97.85, 29.4, -98.2, 29.1, -98.6, 29.1, -99.95, 29.35, -100.5, 30.0, -100.45, 30.6, -100.1, 31.0, -99.95, 31.35, -99.1, 31.3, -98.1,
            30.95, -97.85,
        ),
        // Maize country, from the foot of the Ohio hills to the edge of the wheat.
        Area(
            Setting.Midwest, 46.1, -96.5, 46.1, -92.0, 45.0, -88.0, 42.0, -87.0, 42.0, -82.5, 41.5, -81.5, 39.0, -81.8, 38.6, -85.0, 37.1, -87.0, 37.1, -90.5, 38.2, -90.8, 38.0, -92.5, 37.3, -93.4,
            37.3, -94.5, 38.4, -95.0, 39.0, -96.0, 40.0, -96.9, 41.3, -97.2, 43.5, -97.2, 45.3, -96.9,
        ),
        // West of the crest of the Cascades, and down the coast as far as the redwoods stand in the fog.
        Area(
            Setting.Northwest, 49.6, -120.9, 48.5, -120.8, 47.4, -121.3, 46.8, -121.45, 46.2, -121.4, 45.75, -121.45, 45.3, -121.65, 44.4, -121.85, 43.9, -121.95, 42.9, -122.15, 42.0, -122.45,
            41.9, -123.3, 41.0, -123.4, 40.2, -123.6, 39.95, -124.0, 39.95, -128.1, 49.6, -128.1,
        ),
        // Coast and valley, up into the foothills under the Sierra, and down to where the passes let the desert in.
        Area(
            Setting.California, 39.95, -128.1, 39.95, -124.0, 40.2, -123.6, 40.95, -122.9, 40.95, -122.3, 40.8, -121.95, 40.4, -121.75, 39.9, -121.35, 39.35, -120.8, 38.75, -120.45, 38.1, -120.15,
            37.65, -119.75, 37.2, -119.3, 36.6, -118.8, 35.9, -118.55, 35.3, -118.5, 34.85, -118.6, 34.4, -117.6, 34.35, -116.8, 34.0, -116.75, 33.4, -116.5, 32.4, -116.25, 31.5, -116.2, 31.5, -119.0,
        ),
        // Sage and dry lakes: from the foot of the Sierra to the foot of the Wasatch, where no river finds the sea, and north over the lava of the Snake.
        Area(
            Setting.GreatBasin, 43.9, -120.3, 43.95, -116.6, 43.7, -115.95, 43.0, -114.3, 42.9, -112.9, 42.0, -112.3, 41.2, -112.15, 40.6, -112.1, 39.6, -112.2, 38.4, -112.9, 37.9, -113.9, 37.9, -116.4,
            37.6, -117.9, 38.3, -118.9, 39.0, -119.75, 40.3, -120.2, 41.9, -120.5, 43.0, -120.9,
        ),
        // The pines of the Mogollon rim and the White Mountains, high over the desert on both sides.
        Area(Setting.Rockies, 35.5, -112.4, 35.5, -111.4, 34.9, -111.2, 34.5, -110.4, 34.4, -109.3, 33.6, -109.0, 33.6, -109.8, 34.1, -110.3, 34.35, -111.3, 34.95, -111.7),
        // Desert and red rock: Mojave and Sonora, the canyons up to Moab and Grand Junction, the adobe towns, the far side of the Pecos, the brush along the Rio Grande.
        Area(
            Setting.Southwest, 35.3, -118.6, 35.9, -118.0, 36.8, -117.6, 37.4, -116.9, 37.4, -114.2, 37.55, -113.3, 37.6, -112.4, 38.2, -111.9, 39.15, -110.9, 39.2, -109.4, 39.3, -108.4, 38.7, -108.4,
            37.7, -108.35, 37.2, -108.1, 36.9, -107.3, 36.6, -106.2, 36.75, -105.6, 36.5, -105.35, 35.7, -105.0, 35.1, -104.3, 34.0, -104.0, 32.9, -103.7, 32.0, -103.2, 31.2, -102.4, 30.4, -101.2,
            29.9, -100.5, 29.1, -99.4, 27.9, -98.9, 26.3, -98.8, 24.0, -98.4, 24.0, -112.5, 31.5, -117.0, 34.3, -118.7,
        ),
        // The dry side of the Cascades: wheat, orchards and cottonwoods along the Columbia, Yakima to the Palouse.
        Area(
            Setting.Plains, 48.0, -120.0, 48.0, -119.0, 47.9, -117.9, 47.0, -117.0, 46.3, -116.85, 45.9, -118.2, 45.5, -118.6, 45.2, -120.5, 45.5, -121.35, 46.2, -121.0, 46.9, -120.9, 47.55, -120.5,
        ),
        // The mountains, from their eastern foot to the Sierra, with the high valleys between: a ridge in every window.
        Area(
            Setting.Rockies, 49.6, -113.6, 48.5, -112.95, 47.4, -112.2, 46.8, -111.2, 46.4, -110.5, 45.9, -109.9, 45.1, -109.1, 44.5, -108.8, 45.1, -107.9, 45.0, -106.85, 44.2, -106.55, 43.5, -107.2,
            42.9, -107.2, 42.3, -106.3, 41.9, -105.4, 41.0, -105.1, 40.8, -104.95, 39.8, -104.75, 38.75, -104.65, 38.3, -105.0, 37.2, -104.75, 36.5, -105.0, 36.0, -107.0, 37.0, -114.0, 36.5, -118.3,
            38.0, -120.5, 40.0, -121.9, 42.0, -122.9, 49.6, -121.1,
        ),
        // The Black Hills.
        Area(Setting.Rockies, 44.6, -104.2, 44.6, -103.5, 44.0, -103.3, 43.45, -103.4, 43.45, -104.1),
    )

    /* ---------------------------------------------------------------- everywhere else, the nearest in kind until it has its own */

    private class Box(val setting: Setting, val south: Double, val north: Double, val west: Double, val east: Double)

    private fun far(lat: Double, lon: Double, height: Double?): Setting = when {
        height != null && height >= 2300 -> Setting.Rockies
        else -> BOXES.firstOrNull { lat >= it.south && lat < it.north && lon >= it.west && lon < it.east }?.setting ?: when {
            abs(lat) < 24 -> Setting.Florida
            abs(lat) < 35 -> Setting.South
            else -> Setting.Plains
        }
    }

    private val BOXES = listOf(
        // Alaska, from the border of the Yukon to the last of the Aleutians, over the date line; the step at 64.2 leaves Chukotka out. Its southeast keeps the wet firs, and the Yukon the mountains.
        Box(Setting.Alaska, 51.0, 64.2, -180.0, -141.0), Box(Setting.Alaska, 64.2, 72.0, -169.0, -141.0), Box(Setting.Alaska, 51.0, 54.0, 172.0, 180.0),
        Box(Setting.Northwest, 54.0, 60.2, -141.0, -129.9), Box(Setting.Rockies, 60.2, 68.0, -141.0, -124.0),
        // Hawaii, as far as Midway.
        Box(Setting.Hawaii, 18.5, 29.0, -179.0, -154.0),
        // Canada.
        Box(Setting.Northwest, 49.5, 51.5, -128.5, -122.6), Box(Setting.Northwest, 51.5, 55.5, -134.0, -127.0), Box(Setting.Rockies, 49.5, 60.2, -134.0, -114.2), Box(Setting.Plains, 49.5, 60.0, -114.2, -95.5),
        Box(Setting.Lakes, 49.5, 60.0, -95.5, -70.0), Box(Setting.Lakes, 60.0, 65.0, -124.0, -100.0), Box(Setting.Maine, 43.0, 61.0, -70.0, -52.0), Box(Setting.Maine, 59.0, 84.0, -60.0, -12.0),
        // Mexico and South America.
        Box(Setting.Southwest, 22.0, 33.0, -115.5, -98.4), Box(Setting.Southwest, 18.8, 22.0, -104.5, -98.0), Box(Setting.Rockies, 4.0, 7.5, -76.0, -72.8), Box(Setting.Rockies, -3.5, 1.5, -79.3, -77.8),
        Box(Setting.Rockies, -15.0, -9.0, -76.3, -71.0), Box(Setting.Rockies, -23.0, -15.0, -70.0, -65.0), Box(Setting.Southwest, -30.0, -4.5, -82.0, -68.0), Box(Setting.California, -38.0, -30.0, -74.0, -70.0),
        Box(Setting.Northwest, -56.0, -38.0, -76.0, -71.4), Box(Setting.Plains, -56.0, -30.0, -71.4, -57.5), Box(Setting.South, -34.0, -23.4, -61.0, -44.0),
        // Europe.
        Box(Setting.Marsh, 50.8, 53.6, -.7, 7.0), Box(Setting.Marsh, 53.0, 57.8, 7.0, 12.8), Box(Setting.Northwest, 49.8, 61.0, -11.0, 2.0), Box(Setting.Northwest, 57.8, 63.5, 4.0, 8.5),
        Box(Setting.Northwest, 63.5, 71.5, 8.5, 20.0), Box(Setting.Lakes, 56.5, 71.5, 8.5, 42.0), Box(Setting.Maine, 47.0, 49.0, -5.5, -1.5), Box(Setting.Rockies, 45.7, 47.7, 6.0, 13.6),
        Box(Setting.Appalachia, 47.7, 51.0, 7.5, 19.0), Box(Setting.Rockies, 41.0, 44.0, 40.0, 49.0), Box(Setting.California, 35.0, 44.2, -10.0, 4.0), Box(Setting.California, 31.5, 35.0, -10.0, -1.0),
        Box(Setting.California, 36.0, 44.3, 4.0, 36.5), Box(Setting.California, 31.2, 36.0, 32.0, 36.5),
        // Africa.
        Box(Setting.Southwest, 14.0, 36.0, -17.5, 38.0), Box(Setting.California, -35.0, -31.5, 17.0, 21.5), Box(Setting.Southwest, -31.5, -17.0, 11.5, 22.0), Box(Setting.Plains, -35.0, -15.0, 21.5, 30.8),
        Box(Setting.Plains, -5.0, 1.5, 34.0, 39.0),
        // Asia.
        Box(Setting.Rockies, 27.4, 36.0, 80.5, 104.0), Box(Setting.Rockies, 31.0, 39.5, 68.0, 80.5), Box(Setting.Southwest, 13.0, 38.0, 36.5, 68.0), Box(Setting.Southwest, 22.0, 31.0, 68.0, 73.5),
        Box(Setting.Plains, 24.0, 32.0, 73.5, 88.0), Box(Setting.Southwest, 36.0, 46.0, 78.0, 106.0), Box(Setting.Appalachia, 33.0, 43.0, 124.5, 132.0), Box(Setting.Appalachia, 30.0, 46.0, 132.0, 146.0),
        Box(Setting.Appalachia, 30.0, 33.0, 129.0, 132.0),
        // Australia and New Zealand.
        Box(Setting.California, -36.0, -31.0, 114.5, 119.0), Box(Setting.California, -39.2, -34.0, 135.0, 150.0), Box(Setting.California, -38.0, -31.0, 150.0, 154.0), Box(Setting.Northwest, -44.0, -39.2, 144.0, 149.0),
        Box(Setting.Northwest, -48.0, -34.0, 166.0, 179.9), Box(Setting.Southwest, -34.0, -18.5, 113.0, 145.0),
    )

    /* ---------------------------------------------------------------- the year of the leaves */

    /**
     * The months in which more than half of the days have bare trees. Spring goes north by a degree in four days, and up a hill in the same way, 160 metres for a degree; mild air from the sea
     * brings it nine degrees earlier on the wet northwest coast. South of the Line it is turned round by half a year.
     */
    fun leafless(lat: Double, lon: Double, metres: Double? = null): Set<Int> {
        if (!isPlace(lat, lon)) return emptySet()
        val setting = of(lat, lon, metres)
        if (setting == Setting.Florida || setting == Setting.Hawaii || abs(lat) < 25) return emptySet()
        val height = metres?.takeIf { it.isFinite() && it in -500.0..9000.0 } ?: when (setting) {
            Setting.Rockies -> 1700.0
            Setting.GreatBasin -> 1500.0
            Setting.Southwest -> 900.0
            Setting.Plains, Setting.Midwest, Setting.HillCountry, Setting.Appalachia -> 300.0
            else -> 50.0
        }
        val north = abs(lat) + height / 160 - if (setting == Setting.Northwest) 9 else 0
        val months = when {
            north >= 55 -> listOf(10, 11, 12, 1, 2, 3, 4, 5)
            north >= 42 -> listOf(11, 12, 1, 2, 3, 4)
            north >= 39.9 -> listOf(12, 1, 2, 3, 4)
            north >= 36 -> listOf(12, 1, 2, 3)
            north >= 29.4 -> listOf(12, 1, 2)
            else -> emptyList()
        }
        return (if (lat < 0) months.map { (it + 5) % 12 + 1 } else months).toSet()
    }

    /** Florida keeps its leaves and has a dry half of the year; its `bare` is drawn for that half. South of the Line it is the other one. */
    private fun bare(setting: Setting, leafless: Set<Int>, lat: Double): Set<Int> = if (setting != Setting.Florida) leafless else if (lat < 0) (5..10).toSet() else setOf(11, 12, 1, 2, 3, 4)
}
