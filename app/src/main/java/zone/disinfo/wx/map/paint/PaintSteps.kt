package zone.disinfo.wx.map.paint

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Which camera a picture of the map was drawn with. The map's own thread notes each camera just before it draws with it,
 * and the picture carries the time when it was handed over; so the paint can be laid for the very picture that lies over it.
 * [PaintNotes] sees to the right moment.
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

    companion object {
        /**
         * Enough for eight seconds of a finger that makes 120 steps in each. The paint may take a picture long after it was handed over: a slow chip
         * draws two in a second. Were its camera forgotten by then, it would be given a later one.
         */
        const val MANY = 1024
    }
}

/**
 * Notes each camera in [steps] exactly between the last picture of the map drawn without it and the first one drawn with it.
 *
 * MapLibre tells of a new camera while it changes, but hands it to its drawing thread only after the present message of the main thread: a
 * finger's step comes with the screen's beat, so the whole of that picture's work lies between. A picture begun in that time would still be of
 * the old camera, with the new one already noted. So the map's thread, which takes [queue]'s events before each picture, waits at the note until
 * the camera has come. It loses nothing: all it could draw meanwhile is the picture it has just drawn.
 *
 * The main thread may itself be waiting for an answer of the map's (MapLibre asks so for what stands on the map, and when it is destroyed).
 * Its question then lies behind the note. So the note waits only [patience] milliseconds at a time and goes to the end of the queue again:
 * all that has come meanwhile has its turn, but no picture, for the map's thread draws only when its queue is empty.
 *
 * [soon]: at the very front of the main thread's queue. Between two of its messages the main thread sees to MapLibre's own queue, in which the
 * camera waits; so after one message without news the camera is there.
 */
internal class PaintNotes(
    private val steps: PaintSteps,
    private val queue: (Runnable) -> Unit,
    private val soon: (Runnable) -> Unit,
    private val clock: () -> Long = System::nanoTime,
    private val patience: Long = PATIENCE,
) {
    /** All steps of the camera in one turn of the main thread: a finger that moves, zooms and turns the map makes three, and the map draws the last. */
    private inner class Turn(@Volatile var camera: PaintCamera) : Runnable {
        private val come = CountDownLatch(1)

        /** On the map's thread. */
        override fun run() {
            come.await(patience, TimeUnit.MILLISECONDS)
            // Guarded, so that it is in the queue again before the main thread can put the next turn there.
            synchronized(this) { if (come.count == 0L) steps.put(camera, clock()) else queue(this) }
        }

        fun over() = synchronized(this) { come.countDown() }
    }

    private var turn: Turn? = null
    private var fresh = false
    private val looking = Runnable { look() }

    /** On the main thread, while MapLibre tells that the camera is another. */
    fun note(camera: PaintCamera) {
        fresh = true
        turn?.let {
            it.camera = camera
            return
        }
        turn = Turn(camera).also(queue)
        soon(looking)
    }

    private fun look() {
        if (fresh) {
            fresh = false
            soon(looking)
            return
        }
        turn?.over()
        turn = null
    }

    companion object {
        /** Milliseconds for which a question of the main thread may have to wait behind a note. */
        const val PATIENCE = 4L
    }
}

/**
 * Which camera will be on the glass when a picture of the screen is shown. The land and its paint come to the glass by the map's thread and the
 * paint's, words and lines by the main thread, so that these would run ahead of their ground. How long the ground needs is measured, and the
 * words wait as long.
 */
internal class PaintFlight(private val room: Int = 64) {
    private val cameras = arrayOfNulls<PaintCamera>(room)
    private val times = LongArray(room)
    private var count = 0
    /** Numbers of the newest camera that was seen on the glass, and of the last that was given. */
    private var seen = -1
    private var given = -1
    /** Nanoseconds from the finger to the glass. */
    var lag = USUAL
        private set

    /** The map has [camera] from [nanos] on. */
    @Synchronized
    fun left(camera: PaintCamera, nanos: Long) {
        cameras[count % room] = camera
        times[count % room] = nanos
        count++
    }

    /** A picture laid for [camera], the very one that was [left], went to the glass at [nanos]. */
    @Synchronized
    fun shown(camera: PaintCamera, nanos: Long) {
        for (n in count - 1 downTo maxOf(seen + 1, count - room)) {
            if (cameras[n % room] !== camera) continue
            seen = n
            // Longer than this is a phone that did something else.
            val way = nanos - times[n % room]
            if (way in 0..LONGEST) lag += (way - lag) / 4
            return
        }
    }

    /** The newest camera whose picture is on the glass by [nanos], never an older one than before; null when none was left. */
    @Synchronized
    fun at(nanos: Long): PaintCamera? {
        if (count == 0) return null
        val first = maxOf(seen, given, count - room, 0)
        given = (count - 1 downTo first).firstOrNull { times[it % room] + lag <= nanos } ?: first
        return cameras[given % room]
    }

    /** Whether [at] gave another camera than the newest: then one more picture of the screen is needed. */
    val behind: Boolean
        @Synchronized get() = given < count - 1

    private companion object {
        const val USUAL = 20_000_000L
        const val LONGEST = 100_000_000L
    }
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
