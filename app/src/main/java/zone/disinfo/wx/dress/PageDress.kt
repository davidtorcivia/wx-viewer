package zone.disinfo.wx.dress

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.press.HandedDress
import zone.disinfo.wx.city.press.Wardrobe
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.sheet.SheetDress
import zone.disinfo.wx.sheet.Sheets

/** What [place] is printed from: its city, or, where it has none or [land] is told, the sheets of its land. Null while nothing of it is here. It looks at the disk. */
internal fun baseOf(place: Place, cities: Cities, sheets: Sheets, land: String? = null): DressBase? {
    if (land == null && cities.kind(place) != null) return cities.standing(place)?.let { (city, sha256) -> DressBase(DressKind.City, city, sha256) }
    val mine = land ?: sheets.land(place.lat, place.lon) ?: return null
    return sheets.standing(mine)?.let { DressBase(DressKind.Land, mine, it) }
}

/**
 * What one page, or a wallpaper, wears. The press of the cities gets it as a [wardrobe], that of the lands by [ofLand], and both ask [kept] for every hour. The page tells the [hours] it shows, and asks
 * [isAnother] when something has [changed]: if so it opens its scene again, in its own good time, by [turn].
 */
internal class PageDress(private val dresses: Dresses, hours: PageHours?) {
    private class Given(val base: DressBase, val dress: Dress?)

    private val shown = MutableStateFlow(hours)
    private val turns = MutableStateFlow(0)
    @Volatile private var given: Given? = null
    /** It was said that the scene is to be opened again, and nobody has done it yet. */
    @Volatile private var isTurning = false

    /** To be set together with the forecast of the page: which day is near is asked by them. Null while nobody knows the clock of the place: until then no day is near. */
    var hours: PageHours?
        get() = shown.value
        set(value) {
            shown.value = value
        }

    /** Something has come, was switched, or the clock has gone on. */
    val changed: Flow<Unit> = combine(dresses.arrived, shown) { _, _ -> }

    /** Goes up when [kept] may say another thing than before of what is worn already. */
    val answered: StateFlow<Int> get() = dresses.answered

    /** Goes up when the scene is to be opened again, to wear something else. */
    val turned: StateFlow<Int> = turns.asStateFlow()

    /** The dress that lies over the pack [base], or null. Not for the main thread. */
    fun wear(base: DressBase): Dress? = shown.value?.let { dresses.of(base, it) }.also {
        given = Given(base, it)
        isTurning = false
    }

    /** For the press of the cities. What is no good is not given again. While a city comes in over the one before it, that one still reads its own dress, so each hears only of itself. */
    val wardrobe = Wardrobe { over -> wear(DressBase(DressKind.City, over.city, over.sha256))?.let { dress -> HandedDress({ dress.refuse(it.why) }) { CityPack.open(dress.read(), dress.sha256) } } }

    /** For the press of the lands: what lies over the sheets of [land] with this checksum, or null. It is read when the press wants it. */
    fun ofLand(land: String, sha256: String): SheetDress? = wear(DressBase(DressKind.Land, land, sha256))?.let { dress -> SheetDress(dress.sha256, { dress.refuse(it.why) }, dress::read) }

    /**
     * Whether the day of what is worn is kept at an hour of a forecast with these [hours]. It follows whatever is given later, for a forecast is often there before its scene. Many threads ask it many
     * times a second: the days are reckoned once for each dress, and then only looked up.
     */
    fun kept(hours: PageHours?): (Double) -> Boolean {
        if (hours == null) return { false }
        val last = AtomicReference<Pair<Dress, (Double) -> Boolean>?>()
        return { hour ->
            val dress = given?.dress
            dress != null && (last.get()?.takeIf { it.first === dress } ?: (dress to dress.kept(hours)).also(last::set)).second(hour)
        }
    }

    /** Whether the picture of [hour] may be one of a kept day. Such a picture is not remembered: it would be shown on another day. */
    fun isWorn(hour: Float): Boolean = shown.value?.let { given?.dress?.kept(it) }?.invoke(hour.toDouble()) == true

    /**
     * Whether [wear] would now give something else, so that the scene must be opened again. Not if it would give nothing: what was given then says no for every hour, for it goes by the same list, and that looks the same.
     * Not for the main thread.
     */
    fun isAnother(): Boolean {
        val given = given?.takeIf { !isTurning } ?: return false
        val next = shown.value?.let { dresses.of(given.base, it) } ?: return false
        return next.sha256 != given.dress?.sha256 || given.dress.isLost
    }

    fun turn() {
        isTurning = true
        turns.update { it + 1 }
    }
}
