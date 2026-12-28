package zone.disinfo.wx.sheet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import zone.disinfo.wx.city.press.CityDay
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.Cut
import zone.disinfo.wx.city.press.DayCut
import zone.disinfo.wx.city.press.StripLand
import zone.disinfo.wx.city.press.StripPainter
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.print.Strokes

/** A sheet as the page sees it, for one forecast on one page. For the main thread. */
internal class SheetScene(private val pack: SheetPack, val forecast: CityForecast, private val hours: SheetHours, val lie: SheetSeat, override val strip: StripPrint, days: List<CityDay>) : PageScene {
    constructor(pack: SheetPack, forecast: CityForecast, hours: SheetHours, lie: SheetSeat, days: List<CityDay>, land: () -> StripLand?) : this(
        pack, forecast, hours, lie, StripPainter(SheetSkyline.numbers(pack.land, pack.slant > 0), forecast.hours, { pack.strip(hours.state(it.toFloat())) }, false, land), days,
    )

    /** Goes up when more of the pack is read: then the inks may be others, so whoever has asked asks again. */
    private var known by mutableIntStateOf(0)

    /** From any thread. */
    @Synchronized
    fun learnt() {
        known++
    }

    private val byDay = days.associateBy { it.day }

    /** The names stand where they always do. */
    override val beam get() = false

    override val seat: NumberSeat? get() = lie.number

    /** The inks that stand on the page now: they stay until others are clearly better. */
    private var said: SheetInks? = null
    private var saidTop: SheetInks? = null
    private var saidBehind: SheetInks? = null

    override fun inks(hour: Float, wish: Wish?): SceneInks {
        known
        val state = hours.state(hour, wish)
        val inks = inks(state, lie.place, said).also { said = it }
        return SceneInks(inks.small, inks.number, top(state), sky(state))
    }

    /** When a storm has all of the page there is nothing left before its edge. */
    private fun inks(state: SheetState, place: SheetPlace, before: SheetInks?): SheetInks =
        (if (isAll(state)) pack.front(state, place, before)?.behind else null) ?: pack.inks(state, place, before)

    private fun isAll(state: SheetState) = state.storm >= 1

    private fun top(state: SheetState): Int = inks(state, lie.top, saidTop).also { saidTop = it }.small

    private fun sky(state: SheetState): Int = pack.strip(state)?.sky?.firstOrNull() ?: DUSK

    override fun front(hour: Float, wish: Wish?): SceneFront? {
        known
        val state = hours.state(hour, wish)
        val front = (if (isAll(state)) null else pack.front(state, lie.place, saidBehind)) ?: return null.also { saidBehind = null }
        saidBehind = front.behind
        // Every line of the page asks where the edge is, not only the number.
        val edge = (pack.front(state, lie.wide) ?: front).edge
        val top = pack.front(state, lie.top)?.behind?.small ?: front.behind.small
        return SceneFront(SceneInks(front.behind.small, front.behind.number, top, sky(state)), front.isLeft) { y -> lie.x(edge((lie.place.top + y / lie.scale).toFloat()).toDouble()).toFloat() }
    }

    /** The bars of the system are one, so the edge of a storm changes them when it is in the middle. */
    override fun isTopPale(hour: Float, wish: Wish?): Boolean {
        val front = front(hour, wish)
        val ink = if (front != null && (lie.width / 2 < front.edge(0f)) == front.isLeft) front.behind.top else top(hours.state(hour, wish))
        return ink and 255 > 128
    }

    override fun hour(day: Long): Int? = byDay[day]?.hour

    override fun strokes(hour: Float, wish: Wish?): Strokes? {
        val s = hours.state(hour, wish)
        val snows = s.snow > maxOf(s.rain, s.storm)
        val amount = if (snows) s.snow else maxOf(if (s.rain < LEAST) 0f else s.rain, s.storm)
        if (amount < FAINT) return null
        val p = lie.place
        return Strokes(
            amount.toDouble().coerceAtMost(1.0), pack.slant * (.6 + .4 * s.wind), doubleArrayOf(p.left.toDouble(), p.top.toDouble(), (p.left + p.width).toDouble(), p.foot.toDouble()), p.left.toDouble(), p.top.toDouble(), lie.scale,
            if (snows) Strokes.SNOW else if (s.sun > 0) Strokes.BY_DAY else Strokes.BY_NIGHT, snows,
        )
    }

    private val cuts = HashMap<List<Any>, Cut>()

    /** Nobody knows from outside who stands where in a sheet, so a cut goes by the horizon alone. */
    override fun cut(i: Int, day: Long, aspect: Float, width: Float, height: Float): Cut? =
        if (day !in byDay) null else cuts.getOrPut(listOf(i, aspect, width, height)) { DayCut.of(i, aspect, width, height, lie.y(HORIZON).toFloat().coerceIn(0f, height), emptyList()) }

    private companion object {
        /** Less rain is neither printed nor said. */
        const val LEAST = .12f
        const val FAINT = .02f
        /** In units of the land: about there the far country ends in all of them. */
        const val HORIZON = 430.0
        val DUSK = 0xff2f3b45.toInt()
    }
}
