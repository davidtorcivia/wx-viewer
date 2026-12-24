package zone.disinfo.wx.map.paint

import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Drawn

/** The chip with one window and the map's picture, as [PaintLoop] needs it. Every call may throw [ChipRefused]. */
internal interface PaintChip : AutoCloseable {
    fun window(window: Any?, width: Int, height: Int)

    /** Takes the newest picture of the map, if there is one, and gives the moment when it was handed over; 0 if none came. */
    fun land(): Long

    /** [anew] false: the last paint, moved to where [camera] is. */
    fun draw(scene: PaintScene, camera: PaintCamera, density: Float, anew: Boolean, from: PaintTimeline?, over: Float): Drawn

    /** Whether the last paint still fills the window for [camera]. */
    fun fills(camera: PaintCamera): Boolean

    fun spare()
}

/** When the map is painted, and what happens when something goes wrong: the part without Android in it. It lives on one thread. */
internal class PaintLoop(
    private val open: () -> PaintChip,
    private val steps: PaintSteps,
    private val pace: PaintPace = PaintPace(),
    private val clock: () -> Long = System::nanoTime,
    private val tell: (State) -> Unit,
) {
    sealed interface State {
        data object Blank : State
        data object Live : State
        /** This phone cannot do it; today's radar must be shown. */
        data class Refused(val why: String) : State
    }

    private var state: State = State.Blank
        set(value) {
            if (field == value) return
            field = value
            tell(value)
        }
    private var chip: PaintChip? = null
    private var window: Any? = null
    private var width = 0
    private var height = 0
    private var running = false
    private var failures = 0
    private var good = 0
    private var shownScene: PaintScene? = null
    private var shownCamera: PaintCamera? = null
    private var landCamera: PaintCamera? = null
    /** A picture of the map waits to be shown. */
    private var land = false
    private var count = 0L
    private var steady: PaintTimeline? = null
    private var from: PaintTimeline? = null
    private var since = 0L

    /** Whether a picture of the map has ever come. */
    @Volatile
    var landed = false
        private set

    fun resume() {
        running = true
        shownScene = null
    }

    fun pause() {
        running = false
        pace.rest()
    }

    fun window(window: Any?, width: Int, height: Int) {
        this.window = window
        this.width = width
        this.height = height
        shownScene = null
        if (window == null && state !is State.Refused) state = State.Blank
        try {
            chip?.window(window, width, height)
        } catch (e: ChipRefused) {
            failed(e.message.orEmpty())
        }
    }

    fun trim(all: Boolean) {
        if (all) close() else chip?.spare()
    }

    /**
     * Draws if there is something new to see: a new picture of the map, another minute, other words. Without a picture of
     * the map ([captures] false) the newest camera counts. Gives the milliseconds until it wants to be asked again, -1 for
     * never: a map that rests costs nothing.
     */
    fun tick(scene: PaintScene?, captures: Boolean): Long {
        if (state is State.Refused) return NEVER
        try {
            // Also unseen, the map's pictures are taken, or its thread would wait for us.
            chip?.let(::take)
            if (!running || window == null || scene == null) return NEVER
            val chip = chip ?: open().also {
                chip = it
                it.window(window, width, height)
            }
            take(chip)
            // Without a new picture of the map the weather may have changed under the one that is there.
            return show(scene, (if (captures) landCamera else steps.last()) ?: return NEVER, chip)
        } catch (e: ChipRefused) {
            return failed(e.message.orEmpty())
        }
    }

    /** Takes a new picture of the map, if one came, and the camera it was drawn with. */
    private fun take(chip: PaintChip) {
        val at = chip.land()
        if (at == 0L) return
        landCamera = steps.at(at)
        land = true
        landed = true
    }

    private fun show(scene: PaintScene, camera: PaintCamera, chip: PaintChip): Long {
        if (scene.timeline !== steady) {
            // A new scan flows in within a second; the very first is simply there, and so is another place.
            from = steady?.takeIf { old -> old.scans.any { it in scene.timeline.scans } }
            since = clock()
            steady = scene.timeline
        }
        var over = 1f
        // The last step of the way is drawn too, so that it ends where it should.
        val arriving = from != null
        if (from != null) {
            over = ((clock() - since) / LEAD).coerceIn(0f, 1f)
            if (over >= 1f) from = null
        }
        val leading = from != null
        val moved = camera != shownCamera
        if (!moved && !land && !arriving && scene === shownScene) return NEVER
        val anew = scene !== shownScene || arriving || (moved && (count % pace.every == 0L || !chip.fills(camera)))
        count++
        val soft = over * over * (3 - 2 * over)
        return when (chip.draw(scene, camera, pace.density, anew, from, soft)) {
            Drawn.Shown -> {
                land = false
                if (moved) pace.shown(clock()) else pace.rest()
                // A picture that was only moved is not the last word: when the finger rests, it is painted anew.
                shownScene = if (anew || !moved) scene else null
                shownCamera = camera
                if (++good >= STEADY) failures = 0
                state = State.Live
                if (leading) FRAME else if (shownScene == null) SETTLE else NEVER
            }
            Drawn.NotReady -> FRAME
            Drawn.NoWindow -> {
                window = null
                chip.window(null, 0, 0)
                state = State.Blank
                NEVER
            }
            Drawn.Lost -> failed("The chip loses its memory again and again")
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
        shownScene = null
        landCamera = null
        land = false
        good = 0
        if (state !is State.Refused) state = State.Blank
        c?.close()
    }

    companion object {
        const val NEVER = -1L
        private const val RETRY = 200L
        private const val STEADY = 120
        private const val FRAME = 1L
        private const val SETTLE = 60L
        /** Nanoseconds in which a new scan flows in. */
        private const val LEAD = 1_100_000_000f
    }
}
