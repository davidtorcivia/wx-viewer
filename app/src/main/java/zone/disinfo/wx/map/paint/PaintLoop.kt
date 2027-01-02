package zone.disinfo.wx.map.paint

import kotlin.math.abs
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Drawn

/** The chip with one window and the map's picture, as [PaintLoop] needs it. Every call may throw [ChipRefused]. */
internal interface PaintChip : AutoCloseable {
    fun window(window: Any?, width: Int, height: Int)

    /** Takes the newest picture of the map, if there is one, and gives the moment when it was handed over; 0 if none came. */
    fun land(): Long

    /**
     * [anew] false: the last paint, moved to where [camera] is. [from]: what was shown, on the way to [scene], [over] of the way. The hatching
     * goes its own way, over old paint as over new.
     */
    fun draw(scene: PaintScene, camera: PaintCamera, density: Float, anew: Boolean, from: PaintScene?, over: Float, inking: PaintInking = PaintInking.None, roams: Boolean = false): Drawn

    /** Whether the last paint still fills the window for [camera]. */
    fun fills(camera: PaintCamera): Boolean

    /** Makes one part of the pictures that [scene] will need soon. True while there is more to make. */
    fun ahead(scene: PaintScene): Boolean

    /** The map draws elsewhere from now on. */
    fun letGo()

    fun spare()
}

/** When the map is painted, and what happens when something goes wrong: the part without Android in it. It lives on one thread. */
internal class PaintLoop(
    private val open: () -> PaintChip,
    private val steps: PaintSteps,
    private val pace: PaintPace = PaintPace(),
    private val clock: () -> Long = System::nanoTime,
    /** The cameras of the pictures of a map that shows itself, as they come to the glass. */
    private val alone: PaintSteps = steps,
    /** A picture laid for this camera has gone to the glass. */
    private val shown: (PaintCamera) -> Unit = {},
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
    @Volatile private var running = false
    private var failures = 0
    private var good = 0
    /** What the paint was laid for, and the camera under which it was last shown. */
    private var paintedScene: PaintScene? = null
    private var paintedCamera: PaintCamera? = null
    private var shownCamera: PaintCamera? = null
    private var landCamera: PaintCamera? = null
    /** A picture of the map waits to be shown. */
    private var land = false
    private var count = 0L
    private var steady: PaintTimeline? = null
    /** What the picture is led over from: another list of scans, or, when the running weather begins [again], another minute. */
    private var from: PaintScene? = null
    private var again = false
    private var since = 0L
    /** The scene of the picture before. */
    private var last: PaintScene? = null
    /** The hatching on the glass, that which it goes over into, and since when. */
    private var hatched: PaintHatch? = null
    private var hatching: PaintHatch? = null
    private var inked = 0L
    /** The clock before which no further picture is shown, less a little. */
    private var due = 0L
    /** How far the wind has gone, in rounds, how fast it goes, 0 to 1, and when that was last counted and last drawn. */
    private var blown = 0f
    private var sway = 0f
    private var counted = 0L
    private var swayed = 0L

    /** Whether a picture of the map has come on the present glass. */
    @Volatile
    var landed = false
        private set

    fun resume() {
        running = true
        paintedScene = null
        last = null
    }

    fun pauseImmediate() {
        running = false
    }

    fun pause() {
        running = false
        pace.rest()
    }

    fun window(window: Any?, width: Int, height: Int) {
        this.window = window
        this.width = width
        this.height = height
        paintedScene = null
        if (window == null && state !is State.Refused) state = State.Blank
        try {
            chip?.window(window, width, height)
        } catch (e: ChipRefused) {
            failed(e.message.orEmpty())
        }
    }

    /** The map has another glass now, one that is not ours. */
    fun letGo() {
        landCamera = null
        land = false
        chip?.letGo()
    }

    /** Nothing of the map can be shown here. */
    fun refuse(why: String) {
        close()
        state = State.Refused(why)
    }

    fun trim(all: Boolean) {
        if (all) close() else chip?.spare()
    }

    /**
     * Draws if there is something new to see: a new picture of the map, another minute, other words. Without a picture of
     * the map ([captures] false) the camera counts with which the map shows itself. Gives the milliseconds until it wants to be asked again, -1 for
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
            return show(scene, (if (captures) landCamera else alone.last()) ?: return NEVER, chip, captures)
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

    private fun show(scene: PaintScene, camera: PaintCamera, chip: PaintChip, captures: Boolean): Long {
        val now = clock()
        turn(scene, now)
        // The last step of the way is drawn too, so that it ends where it should.
        val arriving = from != null
        var over = 1f
        if (arriving) {
            over = ((now - since) / (if (again) SEAM else LEAD)).coerceIn(0f, 1f)
            if (scene.still) over = 1f
        }
        val moved = camera != shownCamera
        val flows = moved || arriving || scene.running
        // A layer of the air lies still on the land: while a finger moves the map the finished picture goes with it. Another one is worth the chip's work
        // only where this one does not reach to the rim any more, and now and then when there is something else to see on it. The wind holds its breath.
        val old = paintedScene
        val news = old == null || scene.air?.tells(old.air) != true || scene.wet && (scene.time != old.time || scene.timeline !== old.timeline) || abs(camera.zoom - (paintedCamera ?: camera).zoom) > BLURS
        val goes = moved && !arriving && !scene.running &&
            ((scene.air != null && old?.air?.kind == scene.air.kind && !(news && now - swayed >= DRAGGED)) || (scene.air == null && old?.air == null && !news)) &&
            chip.fills(camera)
        val sways = sway(scene, now, goes)
        val stale = arriving || scene !== paintedScene || camera != paintedCamera || sways && now - swayed >= BREEZE - EARLY
        val inking = ink(scene, camera, now)
        val inks = inking.old !== inking.new
        if (!moved && !land && !stale && !inks) return if (sways) ((BREEZE - (now - swayed)) / 1_000_000).coerceAtLeast(1) else NEVER
        // Keep 60 Hz ceiling when MapLibre captures offscreen or map is stationary; unlock native 90-120 Hz on direct pans.
        if (now < due - EARLY && (captures || !moved)) return FRAME
        val anew = stale && !goes && (!flows || pace.every == 1 || count % pace.every == 0L || paintedScene == null || !chip.fills(camera) || over >= 1f && arriving)
        count++
        // Every second picture is left out while it plays; there is nothing new to see then.
        if (!anew && !moved && !land && !inks) {
            step(now)
            return FRAME
        }
        val seen = (steady.takeIf { it !== scene.timeline }?.let(scene::of) ?: scene).let { if (sways) it.swayed(blown) else it }
        val soft = over * over * (3 - 2 * over)
        val before = from?.takeIf { over < 1f }?.let { if (again) it.swayed(blown) else seen.of(it.timeline) }
        return when (chip.draw(seen, camera, pace.density, anew, before, soft, inking, roams = before == null && (moved || scene.air != null && !sways && !scene.running))) {
            Drawn.Shown -> {
                land = false
                step(now)
                if (flows) pace.shown(clock()) else pace.rest()
                if (anew) {
                    paintedScene = scene
                    paintedCamera = camera
                    swayed = now
                }
                shownCamera = camera
                shown(camera)
                if (over >= 1f) from = null
                if (inking.over >= 1f) hatched = hatching
                if (++good >= STEADY) failures = 0
                state = State.Live
                val more = scene.running && scene.wet && chip.ahead(seen)
                when {
                    from != null || steady !== scene.timeline || more || hatched !== scene.hatch -> FRAME
                    // A picture that was only moved is not the last word: when the finger rests, it is painted anew.
                    paintedCamera != camera -> SETTLE
                    sways -> BREEZE / 1_000_000
                    else -> NEVER
                }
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

    /**
     * One picture of the sixty has had its turn. Those of a map that shows itself come without waiting for theirs, and may not use up the turns of
     * what shall be seen when it stands still again.
     */
    private fun step(now: Long) {
        due = minOf(maxOf(due, now - EARLY), now + EARLY) + SIXTIETH
    }

    /**
     * Whether another list of scans tells something else of the minute on the glass. Then it flows in within a second, one
     * after the other: a third one waits until the second has arrived. The very first is simply there. The same where weather that runs begins
     * at another minute: the storm does not leap over the glass, one picture of it goes and the other comes.
     */
    private fun turn(scene: PaintScene, now: Long) {
        val before = last
        last = scene
        // Another layer comes over the one before, also where nothing runs.
        if (before != null && before.air?.kind != scene.air?.kind) {
            from = before
            again = true
            since = now
            steady = scene.timeline
            return
        }
        if (scene.wet && before != null && scene.running && scene.time - before.time !in -BACK..ON && before.timeline.scans.isNotEmpty()) {
            from = before
            again = true
            since = now
            steady = scene.timeline
            return
        }
        if (scene.timeline === steady || from != null) return
        val old = steady
        steady = scene.timeline
        if (old == null || old.scans.isEmpty() || scene.timeline.same(old, scene.time)) return
        from = scene.of(old)
        again = false
        since = now
    }

    /**
     * Counts how far the wind has gone. Its hairs set off and come to rest within a second and a half and stay where they are; where motion is
     * unwelcome they do not move at all, and while the picture is only moved ([held]) nothing is counted, or they would leap in the next. False when all stands still: then no picture is wanted for its sake.
     */
    private fun sway(scene: PaintScene, now: Long, held: Boolean): Boolean {
        val passed = if (counted == 0L) 0f else ((now - counted) / 1e9f).coerceIn(0f, .1f)
        counted = now
        val blows = scene.air?.blows == true && !scene.still
        val before = sway
        sway = if (scene.still) 0f else if (blows) minOf(1f, sway + passed / 1.5f) else maxOf(0f, sway - passed / 1.5f)
        if (!held) blown = (blown + passed * sway / PaintHairs.ROUND).mod(1f)
        // The last step is drawn too, so that it ends at rest.
        return blows || before > 0f
    }

    /**
     * New lines come softly, old ones go so, and where only the border is another, it moves over. The same order as with scans: what comes
     * meanwhile waits until this has arrived. But the next piece of the same ground is no news: it takes the place of the one before at once,
     * and lines come softly only where the glass had already gone beyond that.
     */
    private fun ink(scene: PaintScene, camera: PaintCamera, now: Long): PaintInking {
        val next = scene.hatch
        if (next !== hatching) {
            val same = next != null && hatching?.agrees(next) == true
            if (hatched === hatching) {
                hatching = next
                inked = if (same && hatched?.ground?.covers(camera) == true) now - INK.toLong() else now
            } else if (same) hatching = next
        }
        val over = if (scene.still || hatched === hatching) 1f else ((now - inked) / INK).coerceIn(0f, 1f)
        return PaintInking(hatched, hatching, over * over * (3 - 2 * over))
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
        paintedScene = null
        last = null
        landCamera = null
        land = false
        landed = false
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
        /** The same where running weather begins anew. */
        private const val SEAM = 600_000_000f
        /** The same for the hatching. */
        private const val INK = 400_000_000f
        /** Seconds of weather that nothing but a new beginning goes back. */
        private const val BACK = 30.0
        /** Nor on, also on a slow phone. */
        private const val ON = 600.0
        private const val SIXTIETH = 16_666_667L
        /** From one picture of the swelling wind to the next: thirty a second are smooth enough for so slow a thing. */
        private const val BREEZE = 33_333_333L
        /** The same of a layer of the air that has something new to tell while a finger moves the map. */
        private const val DRAGGED = 120_000_000L
        /** So many zooms from its own a picture that is only moved begins to look soft or crowded. */
        private const val BLURS = .3
        /** A picture may come so much before its time: no clock beats evenly. */
        private const val EARLY = 4_000_000L
    }
}
