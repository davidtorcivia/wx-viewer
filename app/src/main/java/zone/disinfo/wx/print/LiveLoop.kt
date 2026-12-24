package zone.disinfo.wx.print

import androidx.compose.runtime.withFrameNanos

/** What came of one attempt to put a picture on the screen. */
internal enum class Drawn {
    Shown,
    /** The wood for this hour is still being made ready. */
    NotReady,
    /** The window has gone; a new one will come. */
    NoWindow,
    /** The chip has forgotten everything. */
    Lost,
}

/** The graphics chip with one window, as [LiveLoop] needs it. Every call may throw [ChipRefused]. */
internal interface LiveChip : AutoCloseable {
    /** [window] null when there is none for now; everything else stays. */
    fun window(window: Any?, width: Int, height: Int)

    /** Does one waiting piece of the making; true if there is now more to show than before. */
    fun work(): Boolean

    /** Blocks while the chip is behind. */
    fun draw(hour: Float, step: Int): Drawn

    /** Keeps no more in memory than one picture needs. */
    fun spare()
}

/**
 * Keeps the thread of the river going: from the next picture of the screen to the next, as long as somebody wakes it or
 * [tick] wants to be asked again after some time. Waking and waiting are two things: whoever wakes it while a picture is
 * being printed has something that this picture did not know of, so that is never taken back.
 */
internal class LiveBeat(private val clock: Clock, private val tick: Tick) {
    /** The river's thread and the screen it prints for. */
    interface Clock {
        fun post(what: Runnable)
        fun postDelayed(what: Runnable, millis: Long)
        fun remove(what: Runnable)
        /** [frame] comes once, with the next picture of the screen. */
        fun postFrame()
        fun removeFrame()
    }

    fun interface Tick {
        /** The milliseconds until it wants to be asked again; below 0 only a wake does it. */
        fun at(nanos: Long): Long
    }

    private var asked = false
    private val woken = Runnable(::ask)
    private val waited = Runnable(::ask)

    /** From any thread. */
    fun wake() = clock.post(woken)

    private fun ask() {
        if (asked) return
        asked = true
        clock.postFrame()
    }

    fun frame(nanos: Long) {
        asked = false
        clock.remove(waited)
        val rest = tick.at(nanos)
        if (rest >= 0) clock.postDelayed(waited, rest)
    }

    fun stop() {
        clock.remove(woken)
        clock.remove(waited)
        clock.removeFrame()
        asked = false
    }
}

/**
 * When the living river is printed, and what happens when something goes wrong: the part without Android in it. It lives
 * on one thread. Nothing is printed that would look like the picture on the screen, so a river nobody touches costs
 * only the few steps a second of reeds and water, or nothing at all.
 */
internal class LiveLoop(
    private val open: () -> LiveChip,
    private val tell: (State) -> Unit,
    private val meter: LiveMeter? = null,
    private val watch: Watch = Watch(System::nanoTime),
) {
    fun interface Watch {
        fun nanos(): Long
    }

    sealed interface State {
        /** Nothing on the screen yet, or no longer. */
        data object Blank : State
        data object Live : State
        /** The chip cannot print, for good. */
        data class Refused(val why: String) : State
    }

    private var state: State = State.Blank
        set(value) {
            if (field == value) return
            field = value
            tell(value)
        }
    private var chip: LiveChip? = null
    private var window: Any? = null
    private var width = 0
    private var height = 0
    private var running = false
    private var shownHour = Float.NaN
    private var shownStep = Int.MIN_VALUE
    private var lastHour = Float.NaN
    private var failures = 0
    private var good = 0

    fun resume() {
        running = true
        shownHour = Float.NaN
    }

    /** The wood stays on the press, so that coming back is quick. */
    fun pause() {
        running = false
        meter?.rest()
    }

    fun window(window: Any?, width: Int, height: Int) {
        this.window = window
        this.width = width
        this.height = height
        shownHour = Float.NaN
        if (window == null) state = (state as? State.Refused) ?: State.Blank
        try {
            chip?.window(window, width, height)
        } catch (e: ChipRefused) {
            failed(e.message.orEmpty())
        }
    }

    /** [all]: the app is out of sight, so everything goes; otherwise only what the picture on the screen does not need. */
    fun trim(all: Boolean) {
        if (all) return close()
        try {
            chip?.spare()
        } catch (e: ChipRefused) {
            failed(e.message.orEmpty())
        }
    }

    /**
     * Prints if there is something new to see. [hour] is the wanted hour; [moving] whether reeds, water, smoke and rain
     * move. Gives the milliseconds until it wants to be asked again, [NEVER] if only a change can bring something new.
     */
    fun tick(nanos: Long, hour: Float, moving: Boolean): Long {
        val window = window
        if (!running || window == null || state is State.Refused) return NEVER
        try {
            val chip = chip ?: open().also {
                chip = it
                it.window(window, width, height)
            }
            if (chip.work()) shownHour = Float.NaN
            val step = if (moving) (nanos / STEP % STEPS).toInt() else -1
            val rest = if (moving) (STEP - nanos % STEP) / 1_000_000 + 1 else NEVER
            if (hour == shownHour && step == shownStep) return rest
            when (chip.draw(hour, step)) {
                Drawn.Shown -> {
                    // A step of the reeds is no new picture. Nor does it say that the hour rests: the page may just be stuck.
                    if (hour != lastHour) meter?.shown(watch.nanos())
                    lastHour = hour
                    shownHour = hour
                    shownStep = step
                    if (++good >= STEADY) failures = 0
                    state = State.Live
                }
                // The worker wakes the loop when the next piece is there. Until then a finished picture is nearer than the last one.
                Drawn.NotReady -> {
                    shownHour = Float.NaN
                    state = State.Blank
                }
                Drawn.NoWindow -> {
                    this.window = null
                    chip.window(null, 0, 0)
                    state = State.Blank
                    return NEVER
                }
                Drawn.Lost -> return failed("The chip loses its memory again and again")
            }
            return rest
        } catch (e: ChipRefused) {
            return failed(e.message.orEmpty())
        }
    }

    /** Once may be bad luck, so everything is made anew; twice without many good pictures in between is the phone. */
    private fun failed(why: String): Long {
        close()
        if (++failures < 2) return RETRY
        state = State.Refused(why)
        return NEVER
    }

    fun close() {
        val c = chip
        chip = null
        shownHour = Float.NaN
        good = 0
        if (state !is State.Refused) state = State.Blank
        c?.close()
    }

    companion object {
        const val NEVER = -1L
        private const val RETRY = 200L
        private const val STEADY = 120
        /** Reeds, water, smoke and rain take 7 steps a second, as a flip book. */
        private const val STEP = 1_000_000_000L / 7
        private const val STEPS = 16_384L
    }
}

/**
 * How many pictures a second really reach the screen while something moves. Written by two threads, read by others: the
 * river's says when a picture is there, the page's whether one is due at all. Only the page can know that. When the river
 * gets no new hour, either the hand rests or the page hangs, and a page that hangs must not look like a hand that rests.
 */
internal class LiveMeter {
    private val gaps = LongArray(ALL)
    private var count = 0
    private var last = 0L
    private var counting = false
    private var following = false

    /** Counts while this runs. With [resting] an [hour] that stays from one picture of the page to the next is a pause. */
    suspend fun count(hour: () -> Float, resting: Boolean): Nothing {
        begin()
        try {
            var before = Float.NaN
            while (true) {
                withFrameNanos { }
                val now = hour()
                if (resting && now == before) rest()
                before = now
            }
        } finally {
            end()
        }
    }

    @Synchronized
    fun begin() {
        counting = true
        following = false
    }

    @Synchronized
    fun end() {
        counting = false
    }

    /** A picture of another hour has been handed over at [nanos]. */
    @Synchronized
    fun shown(nanos: Long) {
        if (!counting) return
        if (following) gaps[count++ % ALL] = nanos - last
        last = nanos
        following = true
    }

    /** Nothing new to show: what follows is a pause, not a slow picture. */
    @Synchronized
    fun rest() {
        following = false
    }

    @Synchronized
    fun reset() {
        count = 0
        following = false
    }

    /** [pictures] measured, how many a second on average, and how long the slowest of a hundred and the slowest took. */
    data class Reading(val pictures: Int, val perSecond: Double, val slow: Double, val slowest: Double)

    /** Of the last [most] pictures; null while there are too few to say. */
    @Synchronized
    fun read(most: Int = 240): Reading? {
        val n = minOf(count, most, ALL)
        if (n < 8) return null
        val sorted = LongArray(n) { gaps[(count - 1 - it) % ALL] }.apply { sort() }
        return Reading(n, 1e9 * n / sorted.sum(), sorted[(n - 1) * 99 / 100] / 1e6, sorted[n - 1] / 1e6)
    }

    companion object {
        /** As many as are kept: half a minute at 120 a second. */
        const val ALL = 4096
    }
}
