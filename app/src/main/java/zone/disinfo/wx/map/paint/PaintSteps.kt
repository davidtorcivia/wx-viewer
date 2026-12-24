package zone.disinfo.wx.map.paint

/**
 * Which camera a picture of the map was drawn with. The map's own thread notes each camera just before it draws with it,
 * and the picture carries the time when it was handed over; so the paint can be laid for the very picture that lies over it.
 */
internal class PaintSteps(private val room: Int = 16) {
    private val cameras = arrayOfNulls<PaintCamera>(room)
    private val times = LongArray(room)
    private var count = 0

    @Synchronized
    fun put(camera: PaintCamera, nanos: Long) {
        cameras[count % room] = camera
        times[count % room] = nanos
        count++
    }

    /** The camera of the picture handed over at [nanos]; the oldest known when all are younger, null when there is none. */
    @Synchronized
    fun at(nanos: Long): PaintCamera? {
        val n = minOf(count, room)
        for (k in 1..n) {
            val i = (count - k) % room
            if (times[i] <= nanos) return cameras[i]
        }
        return if (n == 0) null else cameras[(count - n) % room]
    }

    @Synchronized
    fun last(): PaintCamera? = if (count == 0) null else cameras[(count - 1) % room]
}

/**
 * How finely to paint so that the finger is followed. Fewer dots first, then only every second picture anew, the others
 * being the last one moved along. It goes down soon and never up again in the same sitting: a paint that
 * changes its grain again and again would be worse than a coarse one.
 */
internal class PaintPace {
    var stage = 0
        private set
    /** Dots of paint for one dp. */
    val density get() = DENSITIES[minOf(stage, DENSITIES.size - 1)]
    /** One in so many pictures is painted anew. */
    val every get() = if (stage >= DENSITIES.size) 2 else 1
    private var slow = 0
    private var seen = 0
    private var before = 0L

    /** A picture was shown at [nanos] while the map moved or the weather ran, so that the next one was wanted at once. */
    fun shown(nanos: Long) {
        val gap = nanos - before
        before = nanos
        // Longer than this is a pause, not a slow picture.
        if (gap <= 0 || gap > PAUSE) return
        seen++
        if (gap > LATE) slow++
        if (seen < COUNT) return
        if (slow * 2 > seen && stage < DENSITIES.size) stage++
        seen = 0
        slow = 0
    }

    fun rest() {
        before = 0
    }

    companion object {
        val DENSITIES = floatArrayOf(2f, 1.5f, 1.25f)
        private const val COUNT = 30
        private const val LATE = 25_000_000L
        private const val PAUSE = 200_000_000L
    }
}
