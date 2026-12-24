package zone.disinfo.wx.map.paint

/**
 * Which way the map's ink comes onto the screen, decided by what arrives and not by what a phone promises. First on our own
 * glass, in one picture with the paint; if no picture of the map ever comes that way, the map stands above the paint by
 * itself; if none comes that way either, this phone gets today's radar. Without Android in it.
 */
internal class PaintWay(private val patience: Long = PATIENCE) {
    enum class Way { GLASS, APART, NONE }

    var way = Way.GLASS
        private set
    /** A picture of the map has come the present [way]. */
    var arrived = false
        private set
    private var waited = 0L
    private var before = 0L
    private var asked = 0L

    /** Whether there is still something to wait for. */
    val waiting get() = !arrived && way != Way.NONE

    /** The map was given another glass: its picture is awaited anew. */
    fun again() {
        arrived = false
        waited = 0
        before = 0
        asked = 0
    }

    /** A picture of the map came. */
    fun came() {
        arrived = true
    }

    /**
     * Asked a few times a second. [front]: the screen is in front and the map has something to draw; only such time counts, for
     * a map that sleeps in the background draws nowhere. True when the way has just changed.
     */
    fun look(millis: Long, front: Boolean): Boolean {
        val passed = if (before == 0L) 0 else (millis - before).coerceIn(0, LONGEST)
        before = if (front) millis else 0
        if (!front || !waiting) return false
        waited += passed
        return waited >= patience && next()
    }

    /**
     * Whether the map should be given its glass once more, true once in [ASK] milliseconds of waiting. A map whose picture failed
     * while the glass was changed forgets the new one too, and no wish for a picture reaches it any more.
     */
    fun ask(): Boolean {
        if (!waiting || waited - asked < ASK) return false
        asked = waited
        return true
    }

    /** This way is closed. True when there is another one, or none is left; false when none was left before. */
    fun next(): Boolean {
        if (way == Way.NONE) return false
        way = Way.entries[way.ordinal + 1]
        again()
        return true
    }

    companion object {
        /** Milliseconds in front of the eyes in which the first picture must come. */
        const val PATIENCE = 4000L
        /** Milliseconds without a picture after which the map gets its glass again. */
        const val ASK = 1000L
        /** Between two looks a busy main thread may sleep; that is not the map's fault. */
        private const val LONGEST = 500L
        /** Milliseconds between two looks. */
        const val LOOK = 200L
    }
}
