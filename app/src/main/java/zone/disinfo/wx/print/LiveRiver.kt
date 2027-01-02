package zone.disinfo.wx.print

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import android.view.PixelCopy
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import zone.disinfo.wx.diag.WxDiag

/** The files of the living river: its numbers, its wood, and finished pictures of some hours. */
internal class RiverSource(context: Context, private val folder: String = "river") : SceneSource {
    private val assets = context.applicationContext.assets
    val file: RiverFile by lazy { RiverFile.read(assets.open("$folder/river.bin")) }
    val blocks: LiveBlocks = AssetBlocks(assets, folder)

    override fun press(worker: Executor, wake: () -> Unit): ScenePress = LivePress(file, blocks, worker, wake)

    override fun still(hour: Float): Int = file.stills.indices.minBy { abs(file.stills[it] - hour) }

    override fun still(number: Int): Bitmap? = try {
        assets.open("$folder/still_%02d.webp".format(java.util.Locale.ROOT, number)).use { BitmapFactory.decodeStream(it) }
    } catch (e: IOException) {
        null
    }
}

/**
 * Headless rendering host for a living scene and its GL/Choreographer thread. Shared by both the
 * in-app [SurfaceView] ([SceneWindow]) and the Android Live Wallpaper ([WxWallpaperService]).
 * Everything here is called on the main thread.
 */
internal class SceneHost(
    context: Context,
    private val source: SceneSource,
    meter: LiveMeter? = null,
    maxFps: Int = 0,
    private val setFixedSize: (Int, Int) -> Unit = { _, _ -> },
    private val tell: (LiveLoop.State) -> Unit = {},
) : ComponentCallbacks2 {
    private val app = context.applicationContext
    private val main = Handler(context.mainLooper)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "river-wood").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val thread = HandlerThread("river", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val loop: LiveLoop = LiveLoop(
        open = { LiveStage.open { source.press(worker) { beat.wake() } } },
        tell = { state -> main.post { tell(state) } },
        meter = meter,
        glass = { main.post { share = it; if (!size()) handler.post { loop.stays() } } },
        maxFps = maxFps,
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
    ) { nanos -> loop.tick(nanos, hour, moving) }

    @Volatile
    var hour = 0f
        set(value) {
            if (field == value) return
            field = value
            beat.wake()
        }

    @Volatile
    var moving = false
        set(value) {
            if (field == value) return
            field = value
            beat.wake()
        }

    init {
        handler.post { frames = Choreographer.getInstance() }
        app.registerComponentCallbacks(this)
    }

    fun wake() = beat.wake()

    fun resume() {
        WxDiag.log("wx_win", "resume")
        handler.post {
            WxDiag.log("wx_win", "resume_run")
            loop.resume()
            beat.wake()
        }
    }

    fun pause() {
        WxDiag.log("wx_win", "pause")
        loop.pauseImmediate()
        handler.postAtFrontOfQueue { loop.pause() }
    }

    private val density = context.resources.displayMetrics.density
    private var share = 1f
    private var width = 0
    private var height = 0
    /** What the window was asked to be, and the most dots it would ever have in its width. */
    private var asked = 0 to 0
    @Volatile private var finest = 1

    /** The view has this size, px. */
    fun size(width: Int, height: Int) {
        this.width = width
        this.height = height
        size()
    }

    /** False if the window has this size already. */
    private fun size(): Boolean {
        if (width <= 0 || height <= 0) return false
        val glass = Glass.of(width, height, density, source.fills)
        finest = glass.finest
        val next = glass.size(share)
        if (next == asked) return false
        asked = next
        setFixedSize(next.first, next.second)
        return true
    }

    fun attach(surface: android.view.Surface, width: Int, height: Int) {
        WxDiag.log("wx_win", "surfaceChanged ${width}x${height}")
        val shareNow = (width.toFloat() / finest.coerceAtLeast(1)).coerceIn(0.25f, 1f)
        handler.post {
            WxDiag.log("wx_win", "surfaceChanged_run ${width}x${height}")
            loop.window(surface, width, height, shareNow)
            beat.wake()
        }
    }

    /** The window is taken away when this returns, so the thread must have let go of it. */
    fun detach() {
        val t0 = android.os.SystemClock.uptimeMillis()
        WxDiag.log("wx_win", "surfaceDestroyed_start")
        // Without a window the loop prints nothing. It is not paused besides: nobody would start it again when only the window comes back.
        val gone = CountDownLatch(1)
        handler.postAtFrontOfQueue {
            loop.window(null, 0, 0)
            gone.countDown()
        }
        val ok = gone.await(1, TimeUnit.SECONDS)
        WxDiag.log("wx_win", "surfaceDestroyed_end ok=$ok ms=${android.os.SystemClock.uptimeMillis() - t0}")
    }

    @Deprecated("Older systems still call it")
    override fun onLowMemory() = trim(false)

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        // Going out of sight alone takes nothing: people come back.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) trim(true)
        else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) trim(false)
    }

    private fun trim(all: Boolean) {
        handler.post {
            loop.trim(all)
            // What was thrown away although the page is seen must come back by itself.
            beat.wake()
        }
    }

    fun close() {
        app.unregisterComponentCallbacks(this)
        handler.post {
            handler.removeCallbacksAndMessages(null)
            beat.stop()
            loop.close()
            worker.shutdown()
            thread.quitSafely()
        }
    }
}

/** In-app [SurfaceView] wrapper over [SceneHost]. */
private class SceneWindow(context: Context, source: SceneSource, meter: LiveMeter?, tell: (LiveLoop.State) -> Unit) :
    SurfaceHolder.Callback {
    val view = SurfaceView(context).apply { holder.addCallback(this@SceneWindow) }
    val host = SceneHost(context, source, meter, setFixedSize = { w, h -> view.holder.setFixedSize(w, h) }, tell = tell)

    var hour: Float
        get() = host.hour
        set(value) { host.hour = value }

    var moving: Boolean
        get() = host.moving
        set(value) { host.moving = value }

    fun wake() = host.wake()
    fun resume() = host.resume()
    fun pause() = host.pause()
    fun size(width: Int, height: Int) = host.size(width, height)

    override fun surfaceCreated(holder: SurfaceHolder) {
        WxDiag.log("wx_win", "surfaceCreated")
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        host.attach(holder.surface, width, height)

    override fun surfaceDestroyed(holder: SurfaceHolder) = host.detach()

    fun close() {
        view.holder.removeCallback(this)
        host.close()
    }
}

/** How many dots a window is printed with. [finest]: the most in its width. */
internal class Glass private constructor(private val width: Int, private val height: Int, val finest: Int, private val least: Int) {
    /** [share] of the finest, but never so few that letters on a shop could not be told from bricks. */
    fun size(share: Float): Pair<Int, Int> {
        val w = maxOf(least, (finest * share).roundToInt()).coerceIn(1, finest)
        return w to (height.toFloat() * w / width).roundToInt().coerceAtLeast(1)
    }

    companion object {
        /** More dots show nothing more of the river: its wood is cut at 2 px per dp. */
        private const val WIDEST = 1080
        /** A city lies on the chip in seven sheets, four bytes a dot each: with more dots than these it would take more than 120 MB while it is laid. */
        const val MOST = 2_600_000
        private const val COARSEST = .8f

        /** A city [fills] its window with just 2 dots a dp, or fewer if the chip is slow or the window large. The river takes what it always took. */
        fun of(width: Int, height: Int, density: Float, fills: Boolean): Glass {
            if (!fills) return minOf(width, WIDEST).let { Glass(width, height, it, it) }
            val dp = width / density
            val cap = kotlin.math.sqrt(MOST.toDouble() * width / height)
            val finest = minOf(width.toDouble(), dp * 2.0, cap).roundToInt().coerceAtLeast(1)
            return Glass(width, height, finest, minOf(finest, (dp * COARSEST).roundToInt()))
        }
    }
}

/**
 * [source] at [hour], 0 to [LightScript.HOURS], printed as often as [hour] changes. With [moving], reeds, water, smoke
 * and rain move too. A finished picture of a near hour stands in until the first print is ready, on phones whose chip
 * cannot print, and on phones with little memory. A wide window shows the whole sheet, a tall one is filled.
 *
 * A source that [SceneSource.fills] gets the whole window. Its finished picture goes softly when the press prints, and rain falls over
 * it until then; [onStill] says that it is there. While it lives, [glass] gives copies of it.
 *
 * It says nothing to screen readers: whoever knows what hour this is and how to change it must do that. Another [source]
 * needs another one of these.
 */
@Composable
internal fun LivingScene(
    source: SceneSource,
    hour: () -> Float,
    modifier: Modifier = Modifier,
    moving: Boolean = true,
    meter: LiveMeter? = null,
    onStill: () -> Unit = {},
    glass: LivingGlass? = null,
    visible: Boolean = true,
    /** False only when another SurfaceView (e.g. Radar) takes the screen; Compose-only rooms cover the paused surface cleanly with zero EGL teardown. */
    surfaceVisible: Boolean = visible,
    onState: (LiveLoop.State) -> Unit = {},
) {
    val context = LocalContext.current
    val tight = remember { context.getSystemService(ActivityManager::class.java).isLowRamDevice }
    var state by remember { mutableStateOf(if (tight) LiveLoop.State.Refused("Little memory") else LiveLoop.State.Blank) }
    val report by rememberUpdatedState(onState)
    val now by rememberUpdatedState(hour)
    LaunchedEffect(state) {
        WxDiag.onWeatherState(state.toString())
        report(state)
    }
    LaunchedEffect(source, state is LiveLoop.State.Refused) { source.alone(state is LiveLoop.State.Refused) }
    SceneBox(source, modifier) {
        if (state !is LiveLoop.State.Refused) {
            val window = remember { SceneWindow(context, source, meter) { state = it } }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            var started by remember(window) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
            DisposableEffect(window, lifecycle) {
                val watch = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_START) started = true
                    else if (event == Lifecycle.Event.ON_STOP) started = false
                }
                lifecycle.addObserver(watch)
                onDispose { lifecycle.removeObserver(watch) }
            }
            LaunchedEffect(window, started, visible, surfaceVisible) {
                val want = started && visible && surfaceVisible
                WxDiag.log("wx_scene", "effect want=$want started=$started vis=$visible surfVis=$surfaceVisible state=$state")
                if (want) window.resume() else window.pause()
            }
            DisposableEffect(window) { onDispose(window::close) }
            DisposableEffect(window, glass, state is LiveLoop.State.Live, visible) {
                if (state is LiveLoop.State.Live && visible) glass?.view = window.view
                onDispose { if (glass?.view === window.view) glass.view = null }
            }
            LaunchedEffect(window) { snapshotFlow { now() }.collect { window.hour = it } }
            LaunchedEffect(window, moving, visible) { window.moving = moving && visible }
            AndroidView(
                factory = { window.view.apply { visibility = if (surfaceVisible) android.view.View.VISIBLE else android.view.View.GONE } },
                modifier = Modifier.fillMaxSize().onSizeChanged { window.size(it.width, it.height) },
                update = { view ->
                    val target = if (surfaceVisible) android.view.View.VISIBLE else android.view.View.GONE
                    if (view.visibility != target) {
                        val t0 = android.os.SystemClock.uptimeMillis()
                        if (target != android.view.View.VISIBLE) window.pause()
                        view.visibility = target
                        WxDiag.onWeatherSurface("vis=${if (target == android.view.View.VISIBLE) "VISIBLE" else "GONE"} ms=${android.os.SystemClock.uptimeMillis() - t0}")
                    }
                },
            )
        }
        if (!visible) return@SceneBox
        val prints = state is LiveLoop.State.Live || state is LiveLoop.State.Held
        if (!source.fills) {
            if (!prints) Still(source, hour)
            return@SceneBox
        }
        // Over a living print nothing comes at once, neither the finished picture nor, when the press has the hour, the print again.
        val over = remember { Animatable(1f) }
        val seen = !prints || over.value > 0
        var isThere by remember { mutableStateOf(false) }
        LaunchedEffect(seen) { if (!seen) isThere = false }
        LaunchedEffect(state, isThere) {
            val to = if (prints) 0f else 1f
            when {
                !moving -> if (prints || isThere) over.snapTo(to)
                prints -> over.animateTo(to, tween(AWAY))
                state !is LiveLoop.State.Stale -> over.snapTo(to)
                isThere -> over.animateTo(to, tween(BACK))
            }
        }
        if (seen) Box(Modifier.fillMaxSize().alpha(if (state is LiveLoop.State.Blank || state is LiveLoop.State.Refused) 1f else over.value)) {
            Still(source, hour) {
                isThere = true
                onStill()
            }
            if (moving) FallingStrokes(source, hour)
        }
        // The print is held while the glass gets other dots: rain goes on over it.
        if (state is LiveLoop.State.Held && moving && over.value == 0f) FallingStrokes(source, hour)
    }
}

/** The window of a living scene, for whoever wants a copy of what is on it. For the main thread. */
internal class LivingGlass {
    /** Null while nothing lives. */
    var view: SurfaceView? by mutableStateOf(null)

    /** What is on the glass now, in its own dots; null if it cannot be had. */
    suspend fun copy(): Bitmap? {
        val view = view ?: return null
        val frame = view.holder.surfaceFrame
        if (frame.isEmpty || !view.holder.surface.isValid) return null
        val picture = try {
            Bitmap.createBitmap(frame.width(), frame.height(), Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return null
        }
        return suspendCancellableCoroutine { waits ->
            try {
                PixelCopy.request(view, picture, { waits.resume(picture.takeIf { _ -> it == PixelCopy.SUCCESS }) }, Handler(view.context.mainLooper))
            } catch (_: IllegalArgumentException) {
                // The window has just gone.
                waits.resume(null)
            }
        }
    }
}

/** Milliseconds in which the finished picture of a city goes from over its living print. */
private const val AWAY = 160

/** And in which one comes over a living print that has no picture of the hour. */
private const val BACK = 140

/** How wide the sheet lies in a page of this size: a wide page shows all of it, a tall one is filled. */
internal fun sheetWidth(width: Float, height: Float): Float = if (width / height > .62f) height * 412 / 892 else width

/** The one place of a scene in its page, for everything that shows it: the window, the finished pictures, and those that fade. */
@Composable
internal fun SheetBox(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val width = sheetWidth(maxWidth.value, maxHeight.value).dp
        Box(if (width < maxWidth) Modifier.size(width, maxHeight) else Modifier.fillMaxSize(), content = content)
    }
}

/** The place of [source] in its page. */
@Composable
internal fun SceneBox(source: SceneSource, modifier: Modifier, content: @Composable BoxScope.() -> Unit) =
    if (source.fills) Box(modifier, content = content) else SheetBox(modifier, content)

/** A finished picture as it fills its [SheetBox]. */
@Composable
internal fun SheetPicture(picture: ImageBitmap, modifier: Modifier = Modifier) =
    Image(picture, null, modifier.fillMaxSize(), alignment = Alignment.BottomCenter, contentScale = ContentScale.Crop)

/** The finished picture that is nearest. */
@Composable
private fun Still(source: SceneSource, hour: () -> Float, onStill: () -> Unit = {}) {
    val there by rememberUpdatedState(onStill)
    val now by rememberUpdatedState(hour)
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(source) {
        try {
            withContext(Dispatchers.IO) { source.still(now()) }
            snapshotFlow { source.still(now()) }.collectLatest { n -> withContext(Dispatchers.IO) { source.still(n) }?.let { picture = it.asImageBitmap(); there() } }
        } catch (_: IOException) {
            // The last picture stays. If a pack is broken, PackScene has said so, and another scene is on its way.
        }
    }
    picture?.let { SheetPicture(it) }
}
