package zone.disinfo.wx.map.paint

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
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
    private val main = Handler(context.mainLooper)
    private val thread = HandlerThread("paint", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val density = context.resources.displayMetrics.density
    private val steps = PaintSteps()
    private var libre: MapLibreMap? = null
    private var closed = false

    /** False on a phone where the map would not draw on our glass: then it shows itself above the paint. */
    @Volatile
    private var captures = true

    private val loop = PaintLoop(
        open = {
            PaintGlass.open(::text, handler, if (captures) ({ glass -> main.post { lend(glass) } }) else null) {
                // At once, not with the next picture of the screen: the map has already waited for its turn.
                turn()
            }
        },
        steps = steps,
        tell = { main.post { if (!closed) tell(it) } },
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

    /** Goes under the map, in the same place and size. */
    val view = SurfaceView(context).apply { holder.addCallback(this@PaintStage) }

    init {
        handler.post { frames = Choreographer.getInstance() }
        app.registerComponentCallbacks(this)
        // Both are called while the camera changes; MapLibreMap's own listeners come a turn of the main thread later.
        map.addOnCameraIsChangingListener(::note)
        map.addOnCameraDidChangeListener { note() }
        map.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> note() }
    }

    /** Once the map is ready. */
    fun ready(map: MapLibreMap) {
        libre = map
        note()
    }

    /** The map's thread notes the camera in the order in which it draws. */
    private fun note() {
        val camera = camera() ?: return
        map.queueEvent { steps.put(camera, System.nanoTime()) }
        if (!captures) {
            steps.put(camera, System.nanoTime())
            beat.wake()
        }
    }

    /** Where the map is now, null until it is ready and has a size. */
    fun camera(): PaintCamera? {
        val c = libre?.cameraPosition ?: return null
        val at = c.target ?: return null
        if (map.width == 0 || map.height == 0) return null
        val pad = c.padding ?: NONE
        return PaintCamera.padded(
            at.latitude, at.longitude, c.zoom, map.width / density, map.height / density, c.bearing,
            pad[0] / density, pad[1] / density, pad[2] / density, pad[3] / density,
        )
    }

    private var lent: SurfaceTexture? = null
    private var inner: TextureView.SurfaceTextureListener? = null

    /** The map draws on [glass] from now on. Its own view stays unseen, so that Android never takes the pictures itself. */
    private fun lend(glass: SurfaceTexture) {
        val face = map.renderView as? TextureView
        val listener = inner ?: face?.surfaceTextureListener
        if (closed) return
        if (face == null || listener == null) return stand("The map has no texture")
        val before = lent
        lent = glass
        inner = listener
        face.visibility = View.INVISIBLE
        val put = {
            if (lent === glass && face.isAttachedToWindow && face.width > 0) {
                try {
                    // A chip that began anew brings another glass; the map must let go of the broken one first.
                    if (before != null) listener.onSurfaceTextureDestroyed(before)
                    glass.setDefaultBufferSize(face.width, face.height)
                    if (face.surfaceTexture !== glass) face.setSurfaceTexture(glass)
                    listener.onSurfaceTextureAvailable(glass, face.width, face.height)
                    main.postDelayed({ if (lent === glass && !arrived) stand("The map does not draw on our glass") }, PATIENCE)
                } catch (e: RuntimeException) {
                    stand(e.toString())
                }
            }
        }
        face.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = listener.onSurfaceTextureAvailable(surface, width, height)
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = listener.onSurfaceTextureSizeChanged(surface, width, height)
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = listener.onSurfaceTextureUpdated(surface)

            /** The glass is ours to keep: false says that Android must not break it. */
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                listener.onSurfaceTextureDestroyed(surface)
                return surface !== glass
            }
        }
        if (face.isAttachedToWindow && face.width > 0) put() else {
            face.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    if (r <= l || b <= t) return
                    v.removeOnLayoutChangeListener(this)
                    main.post { put() }
                }
            })
        }
    }

    /** True once the map has drawn on our glass, or has nothing to draw yet. */
    private val arrived get() = steps.last() == null || loop.landed

    /** The second best: the map shows itself, clear, above the paint, which follows its camera. One picture apart at worst. */
    private fun stand(why: String) {
        if (closed || !captures) return
        android.util.Log.w("paint", "Two pictures instead of one: $why")
        captures = false
        lent = null
        val face = map.renderView as? TextureView
        inner?.let { face?.surfaceTextureListener = it }
        handler.post {
            loop.close()
            main.post {
                if (closed) return@post
                face?.visibility = View.VISIBLE
                apart()
                note()
            }
            beat.wake()
        }
    }

    private fun text(name: String) = app.assets.open("paint/$name").use { it.readBytes().decodeToString() }

    fun resume() {
        handler.post {
            loop.resume()
            beat.wake()
        }
    }

    fun pause() {
        handler.post { loop.pause() }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val surface = holder.surface
        handler.post {
            loop.window(surface, width, height)
            beat.wake()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val gone = CountDownLatch(1)
        handler.post {
            loop.window(null, 0, 0)
            gone.countDown()
        }
        gone.await(1, TimeUnit.SECONDS)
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
        lent = null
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
        private const val PATIENCE = 4000L
        private val NONE = DoubleArray(4)

        /** How the map must be made, or its ink has no clear ground. */
        fun options(context: Context): MapLibreMapOptions =
            MapLibreMapOptions.createFromAttributes(context).textureMode(true).translucentTextureSurface(true).foregroundLoadColor(Color.TRANSPARENT)
    }
}
