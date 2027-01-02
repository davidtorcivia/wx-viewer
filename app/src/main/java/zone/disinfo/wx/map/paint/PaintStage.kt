package zone.disinfo.wx.map.paint

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.VisibleForTesting
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.print.LiveBeat

/**
 * The painted map: [view] shows paper, paint and the land's ink in one picture. The [map] lies above it in the same place and
 * the same size, takes the fingers and speaks to TalkBack, but shows nothing itself: its ink is drawn on our glass, so
 * that paint and ink can never come apart. Make the map with [options], and give it a style without a background.
 *
 * Everything here is called on the main thread. The thread of the paint sleeps while neither map nor weather change.
 */
internal class PaintStage(
    context: Context,
    private val map: MapView,
    /** The map stands above the paint as a picture of its own from now on: white is white there, not bare paper. */
    private val apart: () -> Unit = {},
    private val tell: (PaintLoop.State) -> Unit,
) : SurfaceHolder.Callback, ComponentCallbacks2 {
    private val app = context.applicationContext
    private val programs = ProgramShelf(File(app.cacheDir, "paint-programs"), Build.FINGERPRINT)
    private val main = Handler(context.mainLooper)
    private val thread = HandlerThread("paint", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val steps = PaintSteps(PaintSteps.MANY)
    /** With which cameras the map stood on the screen when it showed itself, see [PaintWay]. Only the last one counts. */
    private val alone = PaintSteps(1)
    private val flight = PaintFlight()
    private var libre: MapLibreMap? = null
    private var closed = false

    private val way = PaintWay()

    /** False on a phone where the map would not draw on our glass: then it shows itself above the paint. */
    @Volatile
    private var captures = true

    private val loop = PaintLoop(
        open = {
            PaintGlass.open(::text, handler, if (captures) ({ glass -> main.post { lend(glass) } }) else null, {
                // At once, not with the next picture of the screen: the map has already waited for its turn.
                turn()
            }, programs = programs)
        },
        steps = steps,
        alone = alone,
        shown = {
            if (captures) flight.shown(it, System.nanoTime())
            watch?.invoke(it)
        },
        tell = {
            WxDiag.onRadarState(it.toString())
            main.post { if (!closed) tell(it) }
        },
    )
    private lateinit var frames: Choreographer
    private val frame = Choreographer.FrameCallback { beat.frame(it) }
    private val beat: LiveBeat = LiveBeat(
        object : LiveBeat.Clock {
            override fun post(what: Runnable) {
                handler.post(what)
            }

            override fun postDelayed(what: Runnable, millis: Long) {
                handler.postDelayed(what, millis)
            }

            override fun remove(what: Runnable) = handler.removeCallbacks(what)
            override fun postFrame() = frames.postFrameCallback(frame)
            override fun removeFrame() = frames.removeFrameCallback(frame)
        },
    ) { loop.tick(scene, captures) }

    private fun turn() {
        if (loop.tick(scene, captures) >= 0) beat.wake()
    }

    /** What to paint. A new one is a new picture; the same one again is none. */
    @Volatile
    var scene: PaintScene = PaintScene.Paper
        set(value) {
            if (field === value) return
            field = value
            beat.wake()
        }

    /** For tests on a phone: hears on the paint's thread for which camera the picture was laid that has just gone to the glass. */
    @VisibleForTesting
    @Volatile
    var watch: ((PaintCamera) -> Unit)? = null

    /** Goes under the map, in the same place and size. */
    val view = SurfaceView(context).apply { holder.addCallback(this@PaintStage) }

    init {
        handler.post { frames = Choreographer.getInstance() }
        app.registerComponentCallbacks(this)
        // Both are called while the camera changes; MapLibreMap's own listeners come a turn of the main thread later. A finger that drags is only
        // told by the second.
        map.addOnCameraIsChangingListener(::note)
        map.addOnCameraDidChangeListener { note() }
        map.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> note() }
    }

    /** Once the map is ready. */
    fun ready(map: MapLibreMap) {
        libre = map
        note()
    }

    private val notes = PaintNotes(steps, map::queueEvent, { main.postAtFrontOfQueue(it) })

    /** The map's thread notes the camera in the order in which it draws. */
    private fun note() {
        val camera = camera() ?: return
        flight.left(camera, System.nanoTime())
        notes.note(camera)
        // Until the map has shown itself for the first time.
        if (!captures && alone.last() == null) {
            alone.put(camera, System.nanoTime())
            beat.wake()
        }
    }

    /**
     * Where the map is now, null until it is ready and has a size. Asked of the map itself: what MapLibreMap remembers is made anew only when
     * the camera is moved by the app or comes to rest, so under a finger it is the camera of a picture before.
     */
    fun camera(): PaintCamera? {
        val at = libre ?: return null
        if (closed || map.width == 0 || map.height == 0) return null
        val dots = map.pixelRatio.toDouble()
        return PaintCamera.live((map.width / dots).toFloat(), (map.height / dots).toFloat(), at.zoom) { spots, places ->
            for (i in spots.indices) spots[i] *= dots
            at.projection.fromScreenLocations(spots, places)
        }
    }

    /**
     * Which camera land and paint will have on the glass together with what the screen draws in its picture of [nanos]. Null until the map is
     * there. While [behind], one more picture is needed: the ground is still on its way.
     */
    fun glass(nanos: Long): PaintCamera? {
        val picture = (1e9f / (map.display?.refreshRate ?: 60f).coerceIn(30f, 240f)).toLong()
        // What is drawn now is taken to the glass with the next beat. A map that shows itself comes there with this very picture.
        val at = flight.at(nanos + if (captures) picture else picture / 2)
        return if (flight.behind) at else camera()
    }

    val behind get() = flight.behind

    /** The map's own view has taken a picture, and Android will show it with this picture of the screen: at once the paint goes there too. */
    private val taken = Runnable {
        val glass = given
        if (closed || captures || glass == null || glass.isReleased) return@Runnable
        val camera = (if (glass.timestamp == 0L) steps.last() else steps.at(glass.timestamp)) ?: return@Runnable
        if (camera === alone.last()) return@Runnable
        val now = System.nanoTime()
        alone.put(camera, now)
        flight.shown(camera, now)
        handler.post(::turn)
    }

    /** On what the map draws now, or shall draw as soon as it has let go of the one before. */
    private var lent: SurfaceTexture? = null

    /** [lent], once the map has really been given it. */
    private var given: SurfaceTexture? = null
    private var inner: TextureView.SurfaceTextureListener? = null
    private var front = false
    private val looking = Runnable { look() }

    /** The map draws on [glass] from now on. Its own view stays unseen, so that Android never takes the pictures itself. */
    private fun lend(glass: SurfaceTexture) {
        if (closed || !captures) return
        val face = map.renderView as? TextureView
        val listener = inner ?: face?.surfaceTextureListener
        if (face == null || listener == null) return next("The map has no texture")
        inner = listener
        face.visibility = View.INVISIBLE
        way.again()
        hand(face, listener, glass)
    }

    /**
     * Gives the map another glass to draw on. A picture that its thread is still drawing must be finished before the old glass
     * goes: MapLibre takes an error while showing as the loss of whatever glass it holds by then, and would wait for ever.
     */
    private fun hand(face: TextureView, listener: TextureView.SurfaceTextureListener, glass: SurfaceTexture) {
        val before = lent
        lent = glass
        given = null
        // Where Android asks for the glass, it hears that ours is not its to break.
        face.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = listener.onSurfaceTextureAvailable(surface, width, height)
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = listener.onSurfaceTextureSizeChanged(surface, width, height)

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                listener.onSurfaceTextureUpdated(surface)
                // Which picture it is can be told when this turn of the main thread is over: only then Android has taken it.
                if (!captures) main.postAtFrontOfQueue(taken)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                listener.onSurfaceTextureDestroyed(surface)
                return surface !== lent || !captures
            }
        }
        var done = false
        val put = Runnable {
            if (done || closed || lent !== glass) return@Runnable
            done = true
            try {
                if (!captures) {
                    afresh(face)
                    face.visibility = View.VISIBLE
                }
                glass.setDefaultBufferSize(face.width, face.height)
                // Android breaks the glass that was in the view until now.
                if (face.surfaceTexture !== glass) face.setSurfaceTexture(glass)
                listener.onSurfaceTextureAvailable(glass, face.width, face.height)
                given = glass
                if (!captures) map.renderView?.invalidate()
                // A map at rest has nothing new to say and would leave the fresh glass empty until it is moved.
                libre?.triggerRepaint()
                main.removeCallbacks(looking)
                main.post(looking)
            } catch (e: RuntimeException) {
                next(e.toString())
            }
        }
        val go = {
            if (lent === glass && !closed) {
                (before ?: face.surfaceTexture)?.let(listener::onSurfaceTextureDestroyed)
                // The paint lets go of its glass too before Android breaks it.
                val left = Runnable { if (captures) main.post(put) else handler.post { loop.letGo(); main.post(put) } }
                map.queueEvent(left)
                // Should its thread not answer, the map is lost as it is.
                main.postDelayed(left, ANSWER)
            }
        }
        if (face.isAttachedToWindow && face.width > 0) go() else {
            face.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    if (r <= l || b <= t) return
                    v.removeOnLayoutChangeListener(this)
                    main.post { go() }
                }
            })
        }
    }

    /**
     * Android ties only the first glass to the layer that shows a view: one set later is never emptied, and the view stays clear.
     * So it is in every version (DeferredLayerUpdater, mGLContextAttached). Taken out and put back, the view gets a new layer.
     */
    private fun afresh(face: TextureView) {
        val parent = face.parent as? ViewGroup ?: return
        val at = parent.indexOfChild(face)
        val size = face.layoutParams
        parent.removeViewAt(at)
        parent.addView(face, at, size)
    }

    /** A few times a second until the first picture of the map has come, and only while the screen is in front. */
    private fun look() {
        main.removeCallbacks(looking)
        if (closed || !front) return
        if (if (captures) loop.landed && !forced else shown()) way.came()
        if (way.look(SystemClock.uptimeMillis(), steps.last() != null)) turnTo("No picture of the map came") else if (way.ask()) giveAgain()
        if (way.waiting) main.postDelayed(looking, PaintWay.LOOK)
    }

    /** Android calls a glass updated even when it is still empty; only a picture on it has a time. */
    private fun shown(): Boolean = given?.let { !it.isReleased && it.timestamp != 0L } == true

    /** The same glass once more. A map that still has it only draws again. */
    private fun giveAgain() {
        val glass = given ?: return
        val face = map.renderView as? TextureView ?: return
        if (glass.isReleased || face.width == 0 || face.height == 0) return
        android.util.Log.i("paint", "${way.way}: the map gets its glass again")
        inner?.onSurfaceTextureAvailable(glass, face.width, face.height)
        libre?.triggerRepaint()
    }

    private fun next(why: String) {
        if (!closed && way.next()) turnTo(why)
    }

    /**
     * The second best: the map shows itself, clear, above the paint, which is laid for each of its pictures as Android
     * takes it: two pictures on two glasses, one apart at worst. It gets a glass of its own again, for ours goes with the chip that made
     * it. If that shows nothing either: today's radar.
     */
    private fun turnTo(why: String) {
        android.util.Log.w("paint", "${way.way}: $why")
        val face = map.renderView as? TextureView
        val listener = inner ?: face?.surfaceTextureListener
        captures = false
        if (way.way == PaintWay.Way.NONE || face == null || listener == null) {
            handler.post { loop.refuse(why) }
            return
        }
        hand(face, listener, SurfaceTexture(false))
        apart()
        note()
        handler.post { beat.wake() }
    }

    private fun text(name: String) = app.assets.open("paint/$name").use { it.readBytes().decodeToString() }

    fun resume() {
        WxDiag.log("rd_stage", "resume")
        front = true
        main.removeCallbacks(looking)
        if (way.waiting && lent != null) main.post(looking)
        handler.post {
            loop.resume()
            beat.wake()
        }
        main.post { if (front && !closed) libre?.triggerRepaint() }
    }

    fun pause() {
        WxDiag.log("rd_stage", "pause")
        front = false
        loop.pauseImmediate()
        way.look(SystemClock.uptimeMillis(), false)
        main.removeCallbacks(looking)
        handler.postAtFrontOfQueue { loop.pause() }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        WxDiag.log("rd_stage", "surfaceCreated")
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        WxDiag.log("rd_stage", "surfaceChanged ${width}x${height}")
        val surface = holder.surface
        handler.post {
            loop.window(surface, width, height)
            beat.wake()
        }
        // Prompt MapLibre to push a frame onto the lent SurfaceTexture immediately after visibility returns.
        if (front) main.post { if (front && !closed) libre?.triggerRepaint() }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val t0 = SystemClock.uptimeMillis()
        WxDiag.log("rd_stage", "surfaceDestroyed_start")
        // Without a window the loop draws nothing. It is not paused besides: nobody would start it again when only the window comes back.
        val gone = CountDownLatch(1)
        handler.postAtFrontOfQueue {
            loop.window(null, 0, 0)
            gone.countDown()
        }
        val ok = gone.await(1, TimeUnit.SECONDS)
        WxDiag.log("rd_stage", "surfaceDestroyed_end ok=$ok ms=${SystemClock.uptimeMillis() - t0}")
    }

    @Deprecated("Older systems still call it")
    override fun onLowMemory() = trim(false)

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        // The glass must stay while the map lives, so out of sight only the scans go.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) trim(false)
    }

    private fun trim(all: Boolean) {
        handler.post {
            loop.trim(all)
            beat.wake()
        }
    }

    /** Before the map's own onDestroy: its thread must not wait for a glass that nobody empties. */
    fun close() {
        closed = true
        front = false
        lent = null
        given = null
        main.removeCallbacks(looking)
        app.unregisterComponentCallbacks(this)
        view.holder.removeCallback(this)
        val gone = CountDownLatch(1)
        handler.post {
            handler.removeCallbacksAndMessages(null)
            beat.stop()
            loop.close()
            gone.countDown()
            thread.quitSafely()
        }
        gone.await(1, TimeUnit.SECONDS)
    }

    companion object {
        /** Milliseconds the map's thread has to finish its picture. */
        private const val ANSWER = 1000L

        /** For tests on a phone: no picture on our glass counts, so that the second way is really gone. */
        @VisibleForTesting
        var forced = false

        /** How the map must be made, or its ink has no clear ground. */
        fun options(context: Context): MapLibreMapOptions =
            MapLibreMapOptions.createFromAttributes(context).textureMode(true).translucentTextureSurface(true).foregroundLoadColor(Color.TRANSPARENT)
    }
}
