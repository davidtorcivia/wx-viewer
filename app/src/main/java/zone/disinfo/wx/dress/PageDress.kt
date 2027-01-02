package zone.disinfo.wx.dress

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.sheet.Sheets

/** What [place] is printed from: its city, or, where it has none or [land] is told, the sheets of its land. Null while nothing of it is here. It looks at the disk. */
internal fun baseOf(place: Place, cities: Cities, sheets: Sheets, land: String? = null): DressBase? {
    if (land == null && cities.kind(place) != null) return cities.standing(place)?.let { (city, sha256) -> DressBase(DressKind.City, city, sha256) }
    val mine = land ?: sheets.land(place.lat, place.lon) ?: return null
    return sheets.standing(mine)?.let { DressBase(DressKind.Land, mine, it) }
}

/**
 * What one page wears. Whoever opens a pack for the page asks [wear] with it, and hands the answer to the press beside the pack. The page tells the [hours] it shows, and asks [isAnother] when
 * something has [changed]: if so it opens its scene again, in its own good time, by [turn].
 */
internal class PageDress(private val dresses: Dresses, hours: PageHours) {
    private class Given(val base: DressBase, val dress: Dress?)

    private val shown = MutableStateFlow(hours)
    private val turns = MutableStateFlow(0)
    @Volatile private var given: Given? = null
    /** It was said that the scene is to be opened again, and nobody has done it yet. */
    @Volatile private var isTurning = false

    /** To be set together with the forecast of the page, for the press counts its hours by that. What was given already follows. */
    var hours: PageHours
        get() = shown.value
        set(value) {
            shown.value = value
        }

    /** Something has come, was switched, or the clock has gone on. */
    val changed: Flow<Unit> = combine(dresses.arrived, shown) { _, _ -> }

    /** Goes up when the scene is to be opened again, to wear something else. */
    val turned: StateFlow<Int> = turns.asStateFlow()

    /** The dress that lies over the pack [base], or null. Not for the main thread. */
    fun wear(base: DressBase): Dress? = dresses.of(base) { shown.value }.also {
        given = Given(base, it)
        isTurning = false
    }

    /** Whether the picture of [hour] may be one of a kept day. Such a picture is not remembered: it would be shown on another day. */
    fun isWorn(hour: Float): Boolean = given?.dress?.isWorn(hour.toDouble()) == true

    /**
     * Whether [wear] would now give something else, so that the scene must be opened again. Not if it would give nothing: what was given then says no for every hour, and that looks the same.
     * Not for the main thread.
     */
    fun isAnother(): Boolean {
        val given = given?.takeIf { !isTurning } ?: return false
        val next = dresses.of(given.base) { shown.value } ?: return false
        return next.sha256 != given.dress?.sha256 || given.dress.isLost
    }

    fun turn() {
        isTurning = true
        turns.update { it + 1 }
    }
}
