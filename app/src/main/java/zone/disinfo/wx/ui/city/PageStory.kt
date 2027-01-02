package zone.disinfo.wx.ui.city

import java.time.LocalDate
import java.time.ZoneId
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.dress.PageHours

/** One line of Details: "Wind", "7 mph, gusts 11". Optional [link] opens a companion room (e.g. "Plumes"). */
internal class PageFact(val name: String, val says: String, val link: String? = null)

/** A place where the page comes to rest: one of the next hours, or a whole day. All words are ready, in the units and by the clock of the reader. */
internal sealed interface PageStop {
    /** Where it lies on the axis of the page: the hour of [PageStory.sky] that the press prints. */
    val at: Int
    /** Over the headline: "Wednesday, Oct 1, 3 PM"; now, "Wednesday, Oct 1"; on a whole day, whose headline has its name, "Oct 4". */
    val date: String?
    /** One or two lines, broken where they are to be broken; none where the forecast says nothing. */
    val headline: List<String>
    val line: String?
    /** The big number, in degrees of the reader. Null: there is none. */
    val number: Int?
    /** The head of Details: "Wednesday 3 PM, 59°". */
    val title: String
    val facts: List<PageFact>
    /** All of it as one sentence, for who listens. */
    val spoken: String
    /** Local astronomical almanac summary for Details (daylight duration + delta + moon phase). */
    val almanac: String? get() = null
}

internal class PageHour(
    override val at: Int,
    /** When it begins. Never reckoned with: a day of 23 or 25 hours has its hours here as they are. */
    val time: Long,
    /** On the strip: "Now", "3 PM", "15:00". */
    val label: String,
    /** The hour of the clock of the place, 0 to 23. On the day on which the clocks go back one of them comes twice. */
    val clock: Int,
    /** The day that begins with this hour, "Thu 2", for its name on the strip. */
    val begins: String?,
    override val date: String?,
    override val headline: List<String>,
    override val line: String?,
    override val number: Int?,
    override val title: String,
    override val facts: List<PageFact>,
    override val spoken: String,
    override val almanac: String? = null,
    /** Minute-by-minute 60-min intensity ribbon when radar sees active or imminent rain/snow. */
    val rainRibbon: RadarHours.NowcastRibbon? = null,
) : PageStop

internal class PageDay(
    override val at: Int,
    val day: LocalDate,
    /** "Today", "Saturday", "Next Wednesday" from the seventh day on, and "Sat 4" on the strip and in Ten days. */
    val name: String,
    val short: String,
    val high: Int?,
    val low: Int?,
    /** For Ten days: "Rain from 8 PM", "Sun all day", "Rain, 80%". The headline is that of a page of its own, with the name of the day. */
    val says: String?,
    override val headline: List<String>,
    override val line: String?,
    override val title: String,
    override val facts: List<PageFact>,
    override val spoken: String,
    val rain: DayRain? = null,
    /** The day by itself for its print in Ten days, from [DAWN] o'clock on, or from now; it begins [from] hours after the axis does. */
    val sky: Hours? = null,
    val from: Int = 0,
    override val almanac: String? = null,
) : PageStop {
    override val date get() = PageWords.date(day)
    override val number get() = high

    companion object {
        const val DAWN = 5
    }
}

/** The one line that says a warning is in force; it opens the page of Alerts. [many]: how many there are. */
internal class PageWarning(val says: String, val many: Int, /** Without its end, where the letters are too large for all of it. */ val short: String = says)

/**
 * Everything the page draws and says, made of a forecast by [pageStory] and changed by nobody. The page knows no weather, no units and no clock of its own.
 *
 * There is one axis for all of it, hours from the present one: the press prints its hour, the strip lies along it, and every stop has its place on it.
 */
internal class PageStory(
    val place: String,
    /** What the press prints: every hour of the axis, to the evening of the last day. */
    val sky: Hours,
    /** The place's own, by which its days begin and end. */
    val zone: ZoneId,
    /** Up to 48; the first is now. Where no forecast is here yet, that one alone, without words and number. */
    val hours: List<PageHour>,
    /** From today to the last day of the forecast, at most ten, for Ten days. */
    val days: List<PageDay>,
    val warning: PageWarning?,
    /** Over Ten days, in one or two lines: "Rain tonight," "again on Sunday". */
    val tenDays: List<String> = listOf(PageLie.TEN_DAYS),
    /** Temperature trend context line under the Ten days heading. */
    val tenDaysContext: String? = null,
    /** Quiet ensemble confidence cue when models diverge sharply or disagree on rain/snow changeover. */
    val modelSplit: String? = null,
    /** Whether [zone] is the place's own. Without a forecast nobody knows it, and the phone's stands in. */
    val isZoneTold: Boolean = true,
) {
    /** The hours of [sky] by the clock and the calendar of the place. Null while no forecast has told those: [zone] is then that of the phone, by which no day is kept. */
    val axis: PageHours? get() = if (isZoneTold) PageHours(hours.first().time, zone) else null

    /** Where the page rests: at every hour, then on every day whose noon lies behind the last hour. */
    val stops: List<PageStop> = hours + days.filter { it.at > hours.last().at }
}
