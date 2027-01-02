package zone.disinfo.wx.print

import androidx.compose.runtime.withFrameNanos
import kotlin.math.floor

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

    /** The same between two steps: see [ScenePress.printBetween]. */
    fun draw(hour: Float, step: Double): Drawn = draw(hour, ScenePress.whole(step))

    /** See [ScenePress.moves]. */
    val moves: Moves? get() = null

    /** See [ScenePress.hurries] and [ScenePress.sort]. */
    val hurries: Boolean get() = false
    val sort: Int get() = 0

    /** The next picture is to be timed: it is one that would be printed anyway. */
    fun watch() = Unit

    /** The nanoseconds that the picture took which was to be timed; 0 if nobody knows. Once. */
    fun took(): Long = 0

    /** Prints a picture that nobody gets to see, and says the nanoseconds it took; 0 if it is not ready or nobody knows. */
    fun rehearse(hour: Float, step: Double): Long = 0

    /** The last answer was [Drawn.NotReady] for another reason: the window is on its way to another size, and a picture of the old one would lie in a corner of it. What stands there is still right. */
    val isResizing: Boolean get() = false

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
        when {
            rest < 0 -> Unit
            // Schedule directly onto the next Choreographer vsync without double-waiting behind postDelayed.
            rest <= 14L -> ask()
            // Wake ahead of the target vsync edge so postFrame() lands on time instead of slipping a full frame.
            else -> clock.postDelayed(waited, (rest - 8L).coerceAtLeast(1L))
        }
    }

    fun stop() {
        clock.remove(woken)
        clock.remove(waited)
        clock.removeFrame()
        asked = false
    }
}

/**
 * How often and how finely a chip can print what falls: the pace stays the same, only the steps and the dots get larger. A chip that has just
 * unpacked pictures looks slow, so a bad reading is asked again before it counts, and a slow chip a few times more when the page rests.
 *
 * No reading is good for ever: pictures of another sort take another time, and a chip gets slower as it gets warm. So each sort is timed by
 * itself, what falls again and again, and pictures that are late ask by themselves. The dots are those that the heaviest sort leaves time for: else the
 * page would be laid anew at each change of weather.
 *
 * A coarse glass is seen at once, in every edge; a chip that is merely at rest says so too: it runs slowly because it has nothing to do. So fewer dots come only where a picture takes [SHARP], and before
 * that there are fewer steps.
 *
 * A window that is seen keeps its dots whatever is learnt here: for a moment a picture of the old size can stand in the new window, and the whole page slides down and springs back. So [share] is a wish for the next
 * window ([GlassKeeper]), and this one only gets its pictures more seldom.
 */
internal class LivePace {
    /** What is known of one sort of picture. */
    private class Known {
        /** Nanoseconds at the finest glass; 0 as long as nobody knows. */
        var whole = 0L
        /** Readings in this round, and rounds that ended badly one after the other. */
        var asked = 0
        var rounds = 0
        var next = 0L
        var last = 0L
    }

    private val sorts = HashMap<Int, Known>()
    private var now = sorts.getOrPut(0, ::Known)
    private var falls = false
    private var late = 0

    /** Of the finest width in dots: what the next window should have, and what this one has. */
    var share = 1f
        private set
    var real = 1f
        private set
    /** Readings one after the other that had room for a finer glass. */
    private var roomy = 0
    /** Pictures that nobody saw, and the quickest of them at the finest glass. */
    private var tries = 0
    private var best = Long.MAX_VALUE

    /** Nanoseconds for one picture of this sort at the present share. */
    val cost: Long
        get() = (now.whole.takeIf { it > 0 } ?: sorts.values.maxOf { it.whole }).let { if (it > 0) (it * real.toDouble() * real).toLong() else GOOD }

    /** Nanoseconds until the chip is to be timed; [NOT] if it need not be. */
    fun until(nanos: Long): Long = if (now.next == NOT) NOT else maxOf(0, now.next - nanos)

    /** The window has [share] of the finest dots in its width. It may have fewer steps than are asked for. */
    fun got(share: Float) {
        real = share
        // As long as nobody has timed anything, the window is right as it comes. Whole dots make its share a little uneven.
        if (sorts.values.all { it.whole == 0L }) this.share = SHARES.minBy { kotlin.math.abs(it - share) }
    }

    /**
     * A picture that nobody saw took so long. False if another one is to be tried: the first has every program of the chip to make besides, so the quickest is the true one. Only a chip that is
     * far too slow gets a coarser glass for this; of the others the pace takes care, and nobody waits for them.
     */
    fun rehearsed(took: Long): Boolean {
        best = minOf(best, (took / (real.toDouble() * real)).toLong())
        if (best <= HARD) return true
        if (++tries < TRIES) return false
        share = SHARES.firstOrNull { best * it.toDouble() * it <= SHARP } ?: SHARES.last()
        return true
    }

    /** A picture of the [sort] has been printed, in which something [falls] or not. */
    fun turn(nanos: Long, sort: Int, falls: Boolean) {
        val known = sorts.getOrPut(sort, ::Known)
        if (known !== now) {
            now = known
            late = 0
            if (known.next == NOT && nanos - known.last >= AGAIN) known.next = nanos
        }
        if (falls && !this.falls && known.next == NOT) known.next = maxOf(nanos, known.last + AGAIN)
        this.falls = falls
    }

    /** One picture that nobody timed held up the thread for [nanos]; so many too long ones in a row are a question. */
    fun waited(nanos: Long, took: Long) {
        if (took <= maxOf(LATE, cost * 2)) {
            late = 0
            return
        }
        if (++late < MANY) return
        late = 0
        if (now.next == NOT || now.next > nanos + SOON) now.next = nanos
    }

    /** The chip would not say. */
    fun unknown(nanos: Long) {
        now.next = nanos + LATER
    }

    /** [took] nanoseconds. True if [share] is another one now. */
    fun told(nanos: Long, took: Long): Boolean {
        val k = now
        val whole = (took / (real.toDouble() * real)).toLong().coerceAtLeast(1)
        // The readings of one round are of the same picture on the same glass: the best is the true one.
        k.whole = if (k.asked > 0) minOf(k.whole, whole) else whole
        k.last = nanos
        late = 0
        if (cost > SHARP && ++k.asked < HASTE) {
            // On the coarsest glass there is nothing left to win in a hurry: no reading takes away the chip's rest.
            k.next = nanos + if (share == SHARES.last()) maxOf(SOON, least) else SOON
            return false
        }
        k.asked = 0
        val heaviest = sorts.values.maxOf { it.whole }
        // Going up asks for more than going down, and twice: a chip on the edge would else get another glass at every opening.
        var fits = SHARES.firstOrNull { heaviest * it.toDouble() * it <= if (it > share) ROOM else SHARP } ?: SHARES.last()
        roomy = if (fits > share) roomy + 1 else 0
        if (roomy in 1 until SURE) fits = share
        val another = fits != share
        share = fits
        val slow = k.whole * fits.toDouble() * fits > SHARP || fits < 1
        k.rounds = if (slow) k.rounds + 1 else 0
        k.next = if (roomy in 1 until SURE) nanos + SOON else if (slow && k.rounds <= PATIENCE) nanos + LATER else if (falls) nanos + AGAIN else NOT
        return another
    }

    /** Pictures a second of ambient falling weather (interactive gestures, transitions, and tilt run at native vsync). */
    val often: Int get() = if (cost <= EASY) 24 else if (cost <= SHARP) 14 else 7

    /** The same for ambient regional sheet motion (interactive gestures and tilt run at native vsync). */
    val lively: Int get() = if (cost * 5 / 2 <= THIRTIETH) 30 else 15

    /** The chip has as much rest again, and half as much more if it is slow: nanoseconds from one picture to the next at least. */
    val least: Long get() = if (cost <= SHARP) cost * 2 else cost * 5 / 2

    companion object {
        const val NOT = Long.MAX_VALUE
        private const val EASY = 10_000_000L
        /** What is taken for granted while nobody knows. */
        private const val GOOD = 8_000_000L
        /** So long a picture may take on the finest glass: half of the time between two steps of what falls. */
        private const val SHARP = 32_000_000L
        /** And so long if it is to get a finer glass than it has. */
        private const val ROOM = SHARP * 3 / 4
        private const val SURE = 2
        /** With a picture that takes longer than this no page can be turned by hand. */
        private const val HARD = SHARP * 2
        private const val TRIES = 3
        private const val THIRTIETH = 1_000_000_000L / 30
        private const val SOON = 450_000_000L
        private const val LATER = 4_000_000_000L
        /** What falls is timed again so long after a good reading, and any other sort when it comes back after so long. */
        private const val AGAIN = 45_000_000_000L
        private const val HASTE = 5
        private const val PATIENCE = 4
        /** Two pictures of the screen, and more, many times over. */
        private const val LATE = 34_000_000L
        private const val MANY = 6
        /** 2, 1.6, 1.3, 1 and .8 dots a dp. */
        private val SHARES = floatArrayOf(1f, .8f, .65f, .5f, .4f)
    }
}

/**
 * Counts the steps of all that moves, seven a second. After 39 minutes ([ROUND]) the count begins again, for a chip reckons a large number too roughly for rain, and then clouds and boats stand elsewhere
 * at once. So it counts from when something began to be seen, not from when the phone was switched on: only a page that lies open so long without a pause comes to its end. Scenes that follow each other
 * on one page share one count, or the clouds would leap when a city is opened again for a holiday.
 */
internal class LiveSteps {
    private var from = NEVER
    private var last = 0L

    /** The nanoseconds of this round. */
    @Synchronized
    fun gone(nanos: Long): Long {
        if (from == NEVER || nanos < last || nanos - last > PAUSE) from = nanos
        last = nanos
        return (nanos - from) % (STEP * ROUND)
    }

    companion object {
        /** Reeds, water, smoke and rain take 7 steps a second, as a flip book. */
        const val STEP = 1_000_000_000L / 7
        /** The presses know this number: see `SheetPress.tick`. */
        const val ROUND = 16_384L
        private const val NEVER = Long.MIN_VALUE
        /** So long nothing was printed: the page was away, or nothing moved in it. The slowest chip needs less for a picture. */
        private const val PAUSE = 15_000_000_000L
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
    /** Says which share of the finest dots suits this chip. Whoever owns the window gives it that as soon as nobody sees it: see [isBare]. */
    private val glass: (Float) -> Unit = {},
    /** Optional upper fps cap (0 = native display refresh; e.g. 24 for live wallpaper battery savings). */
    private val maxFps: Int = 0,
    /** True if nobody has timed this chip yet, and its window can have other dots. Then it is timed before the first picture is shown. */
    private val isNew: () -> Boolean = { false },
    private val steps: LiveSteps = LiveSteps(),
) {
    fun interface Watch {
        fun nanos(): Long
    }

    sealed interface State {
        /** Nothing on the screen yet, or no longer. */
        data object Blank : State
        /** What stands there is of another hour, and the right one is not ready: a finished picture is to come over it, softly. */
        data object Stale : State
        data object Live : State
        /** The last picture is still right, but stands still: it is made anew for a coarser or finer glass. */
        data object Held : State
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
    @Volatile private var running = false
    private var shownHour = Float.NaN
    private var shownStep = Double.NaN
    private var shownAt = 0L
    private val pace = LivePace()
    /** The next window is the same but for its dots. */
    private var sameGlass = false
    /** The window has another shape, so what stood there is no picture any more. */
    private var bent = false
    /** The hour of the last call, and since when it is that. */
    private var seenHour = Float.NaN
    private var turnedAt = 0L
    private var lastHour = Float.NaN
    private var failures = 0
    private var good = 0
    /** Nothing has been shown in this window yet, so it may still become another one. */
    @Volatile
    var isBare = true
        private set
    private var isTried = false
    /** Until then nothing is printed, for a window with other dots is on its way. */
    private var waits = 0L

    fun resume() {
        running = true
        shownHour = Float.NaN
    }

    /** Stops scheduling new GL draws immediately from the main thread before surface teardown. */
    fun pauseImmediate() {
        running = false
    }

    /** The wood stays on the press, so that coming back is quick. */
    fun pause() {
        running = false
        meter?.rest()
    }

    /** [share]: how many of the finest dots it has in its width. */
    fun window(window: Any?, width: Int, height: Int, share: Float = 1f) {
        // Only the dots are others: what stands there now goes on filling it.
        val same = sameGlass && window != null && this.window != null && kotlin.math.abs(width.toLong() * this.height - height.toLong() * this.width) < 2L * maxOf(width, this.width)
        val shape = width != this.width || height != this.height
        this.window = window
        this.width = width
        this.height = height
        waits = 0
        // One window straight after another is the same one to whoever looks at it.
        if (window == null) isBare = true
        if (window != null) pace.got(share)
        if (same) {
            if (state is State.Live) state = State.Held
        } else if (state is State.Held || state is State.Stale) state = State.Blank
        else if (shape) bent = true
        sameGlass = false
        shownHour = Float.NaN
        if (window == null) state = (state as? State.Refused) ?: State.Blank
        try {
            chip?.window(window, width, height)
        } catch (e: ChipRefused) {
            failed(e.message.orEmpty())
        }
    }

    /** The window keeps the dots it has: somebody sees it, or they are as few as they may be. */
    fun stays() {
        sameGlass = false
        waits = 0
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
            if (hour != seenHour) {
                // Only what rests is timed: a hand must never wait for it.
                turnedAt = if (seenHour.isNaN()) nanos - REST else nanos
                seenHour = hour
            }
            // The picture that is held is of this one hour.
            if (state is State.Held && hour != lastHour) state = State.Stale
            if (nanos < waits) return wait(waits - nanos)
            val step = if (moving) step(nanos, chip) else -1.0
            if (moving && isBare && !isTried && state is State.Blank && isNew()) {
                val took = chip.rehearse(hour, step)
                if (took > 0) {
                    if (!pace.rehearsed(took)) return 0
                    isTried = true
                    val before = pace.real
                    if (pace.share != before) {
                        sameGlass = true
                        waits = nanos + WINDOW
                    }
                    glass(pace.share)
                    if (pace.share != before) return wait(WINDOW)
                }
            }
            val timed = moving && state is State.Live && !chip.hurries && chip.moves != null && nanos - turnedAt >= REST && pace.until(nanos) == 0L
            if (hour == shownHour && moving == shownStep >= 0 && !chip.hurries && !timed) {
                if (step == shownStep || moving && (chip.moves == Moves.Nothing || early(nanos, chip) > 0)) return rest(nanos, chip, moving)
            }
            if (timed) chip.watch()
            val from = watch.nanos()
            when (chip.draw(hour, step)) {
                Drawn.Shown -> {
                    // A step of the reeds is no new picture. Nor does it say that the hour rests: the page may just be stuck.
                    if (hour != lastHour) meter?.shown(watch.nanos())
                    lastHour = hour
                    shownHour = hour
                    shownStep = step
                    shownAt = nanos
                    if (++good >= STEADY) failures = 0
                    bent = false
                    isBare = false
                    state = State.Live
                    if (chip.moves != null) {
                        pace.turn(nanos, chip.sort, chip.moves == Moves.Falls || chip.moves == Moves.Lives)
                        if (timed) chip.took().let { if (it <= 0) pace.unknown(nanos) else if (pace.told(nanos, it)) another() } else pace.waited(nanos, watch.nanos() - from)
                    }
                }
                // The worker wakes the loop when the next piece is there. Until then a finished picture is nearer than the last one.
                Drawn.NotReady -> {
                    shownHour = Float.NaN
                    // The window will say its new size, and that wakes the loop.
                    if (chip.isResizing) return RETRY
                    if (state !is State.Held) state = away()
                    return if (moving) wait(STEP - nanos % STEP) else NEVER
                }
                Drawn.NoWindow -> {
                    this.window = null
                    chip.window(null, 0, 0)
                    state = State.Blank
                    return NEVER
                }
                Drawn.Lost -> return failed("The chip loses its memory again and again")
            }
            return rest(nanos, chip, moving)
        } catch (e: ChipRefused) {
            return failed(e.message.orEmpty())
        }
    }

    /** The step of this moment; of what falls, native display vsync (when [often] == 0) or capped steps/sec. */
    private fun step(nanos: Long, chip: LiveChip): Double {
        val steps = this.steps.gone(nanos) / STEP.toDouble()
        val often = often(chip)
        return when (often) {
            0 -> steps
            7 -> floor(steps)
            else -> floor(steps * often / 7) * 7 / often
        }
    }

    private fun often(chip: LiveChip): Int {
        val raw = when (chip.moves) {
            Moves.Falls -> pace.often
            Moves.Lives -> pace.lively
            else -> 7
        }
        return if (maxFps > 0) (if (raw == 0) maxFps else minOf(raw, maxFps)) else raw
    }

    /** Nanoseconds that a chip which needs long is still to be left alone. The hand never waits for this. */
    private fun early(nanos: Long, chip: LiveChip): Long = if (chip.moves == null) 0 else shownAt + pace.least - nanos

    /** Milliseconds until something looks different, or until the chip is to be timed. */
    private fun rest(nanos: Long, chip: LiveChip, moving: Boolean): Long {
        // One picture goes over into another: run at native display vsync on fast chips, paced on slow chips.
        if (chip.hurries) return if (pace.cost <= 6_000_000L && maxFps == 0) 0L else maxOf(0, (shownAt + pace.cost * 3 / 2 - nanos) / 1_000_000)
        if (!moving) return NEVER
        val asks = if (chip.moves == null) LivePace.NOT else pace.until(nanos).let { if (it == LivePace.NOT) it else maxOf(it, turnedAt + REST - nanos) }
        val rate = often(chip)
        val next = when {
            chip.moves == Moves.Nothing -> LivePace.NOT
            rate == 0 -> maxOf(0L, early(nanos, chip))
            else -> (STEP * 7 / rate).let { every -> maxOf(every - steps.gone(nanos) % every, early(nanos, chip)) }
        }
        return minOf(asks, next).let { if (it == LivePace.NOT) NEVER else if (it <= 0L) 0L else wait(it) }
    }

    private fun wait(nanos: Long) = nanos / 1_000_000 + 1

    private fun another() {
        sameGlass = true
        glass(pace.share)
    }

    /** What is to be seen when no picture is ready: on a glass where one stands, nothing may come suddenly. */
    private fun away(): State = if (!bent && (state is State.Live || state is State.Held || state is State.Stale)) State.Stale else State.Blank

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
        if (state !is State.Refused) state = away()
        c?.close()
    }

    companion object {
        const val NEVER = -1L
        private const val RETRY = 200L
        private const val STEADY = 120
        /** Nanoseconds after which an hour that nobody turns rests. */
        private const val REST = 1_000_000_000L
        /** A window with other dots comes within two pictures of the screen. If the page hangs for so long, the first print comes in the window there is. */
        private const val WINDOW = 2_000_000_000L
        private const val STEP = LiveSteps.STEP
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
