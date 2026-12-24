package zone.disinfo.wx.city.press

/**
 * Which figures lie on the chip, and which is fetched next. Near bodies are the heaviest thing a city has, so only those of this
 * picture and of the ones that come next lie there. The fetching is up to the hand; it says what [arrived], and [free] takes one away.
 */
internal class PressBench(figures: Int, private val room: Int = ROOM, private val free: (Int) -> Unit) {
    private enum class Is { Away, Coming, Here, /** The pack cannot give it: never asked for again. */ Never }

    private val state = Array(figures) { Is.Away }
    /** Bytes on the chip, known once it has been read. */
    private val weight = IntArray(figures) { -1 }
    private var needs = PressNeeds(emptyList(), emptyList())
    private var tight = false

    /** Another picture is wanted: what it does not need, now or soon, goes at once. */
    fun turnTo(needs: PressNeeds) {
        if (needs === this.needs) return
        this.needs = needs
        for (i in state.indices) if (state[i] == Is.Here && !wants(i)) drop(i)
    }

    fun isShown(figure: Int) = figure in needs.now

    fun isHere(figure: Int) = state[figure] == Is.Here

    fun isMissing(figure: Int) = state[figure] == Is.Never

    /** Everybody whom the picture shows lies here, or cannot be had. */
    val isWhole: Boolean get() = needs.now.none { state[it] == Is.Away || state[it] == Is.Coming }

    /** Whom to fetch now; whoever asks must fetch it. Null: nobody. */
    fun next(): Int? {
        val i = needs.now.firstOrNull { state[it] == Is.Away } ?: if (tight) null else needs.next.firstOrNull { state[it] == Is.Away && maxOf(weight[it], 0) < left(it) }
        if (i != null) state[i] = Is.Coming
        return i
    }

    /** [bytes]: what it weighs, or null if there is no such figure in the pack. True if it is to be put on the chip; then it lies here. */
    fun arrived(figure: Int, bytes: Int?): Boolean {
        if (bytes == null) {
            state[figure] = Is.Never
            return false
        }
        weight[figure] = bytes
        val takes = wants(figure) && (figure in needs.now || bytes < left(figure))
        state[figure] = if (takes) Is.Here else Is.Away
        // The farthest makes room for the nearer.
        if (takes) for (i in needs.next.asReversed()) {
            if (all() <= room) break
            if (i != figure && i !in needs.now && state[i] == Is.Here) drop(i)
        }
        return takes
    }

    /** From now on only what the picture shows lies here. */
    fun spare() {
        tight = true
        for (i in state.indices) if (state[i] == Is.Here && !wants(i)) drop(i)
    }

    private fun wants(figure: Int) = figure in needs.now || !tight && !needs.drops(figure)

    /** The room for [figure] when only those lie here that are wanted before it. */
    private fun left(figure: Int): Int {
        var left = room
        for (i in state.indices) if (state[i] == Is.Here && i in needs.now) left -= weight[i]
        for (i in needs.next) {
            if (i == figure) break
            if (state[i] == Is.Here && i !in needs.now) left -= weight[i]
        }
        return left
    }

    private fun all() = state.indices.sumOf { if (state[it] == Is.Here) weight[it] else 0 }

    private fun drop(figure: Int) {
        state[figure] = Is.Away
        free(figure)
    }

    companion object {
        /** Bytes. Those of one picture are always taken, however many. */
        const val ROOM = 12_000_000
    }
}
