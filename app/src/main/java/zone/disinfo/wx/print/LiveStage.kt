package zone.disinfo.wx.print

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import zone.disinfo.wx.diag.WxDiag

/**
 * A [ScenePress] with a context of its own that prints straight into a window. The context outlives the window: while there
 * is none, a surface of one dot keeps it current, and the wood stays on the press.
 */
internal class LiveStage private constructor(
    private val display: EGLDisplay,
    private val config: EGLConfig,
    private val context: EGLContext,
    private val dot: EGLSurface,
    private val press: ScenePress,
) : LiveChip {
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var width = 0
    private var height = 0
    private var unchecked = true

    override fun window(window: Any?, width: Int, height: Int) {
        val t0 = SystemClock.uptimeMillis()
        this.width = width
        this.height = height
        current(dot)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        surface = EGL14.EGL_NO_SURFACE
        if (window == null) {
            WxDiag.log("wx_egl", "window(null) ms=${SystemClock.uptimeMillis() - t0}")
            return
        }
        // A window that has gone meanwhile is no fault of the chip: draw says so.
        val made = try {
            EGL14.eglCreateWindowSurface(display, config, window, intArrayOf(EGL14.EGL_NONE), 0)
        } catch (e: IllegalArgumentException) {
            EGL14.EGL_NO_SURFACE
        }
        if (made == null || made == EGL14.EGL_NO_SURFACE) {
            WxDiag.log("wx_egl", "window(${width}x${height}) create_failed ms=${SystemClock.uptimeMillis() - t0}")
            return
        }
        if (EGL14.eglMakeCurrent(display, made, made, context)) {
            surface = made
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && window is Surface && window.isValid) {
                runCatching { window.setFrameRate(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
            }
            WxDiag.log("wx_egl", "window(${width}x${height}) ok ms=${SystemClock.uptimeMillis() - t0}")
        } else {
            EGL14.eglDestroySurface(display, made)
            WxDiag.log("wx_egl", "window(${width}x${height}) makeCurrent_failed ms=${SystemClock.uptimeMillis() - t0}")
        }
    }

    private fun current(surface: EGLSurface) {
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw ChipRefused("Cannot use the context: ${error()}")
    }

    private fun error() = "EGL error 0x${Integer.toHexString(EGL14.eglGetError())}"

    override fun work(): Boolean = press.work().also { if (it) unchecked = true }

    override val moves get() = press.moves

    override val hurries get() = press.hurries

    override val sort get() = press.sort

    private var isWatched = false
    private var took = 0L

    override fun watch() {
        isWatched = true
    }

    override fun took(): Long = took.also { took = 0 }

    /** Waits until the chip has done what it was given, but never long. False if it is still at it. */
    private fun done(): Boolean {
        val sign = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        if (sign == 0L) return false
        val e = GLES30.glClientWaitSync(sign, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, PATIENT)
        GLES30.glDeleteSync(sign)
        return e == GLES30.GL_ALREADY_SIGNALED || e == GLES30.GL_CONDITION_SATISFIED
    }

    override fun draw(hour: Float, step: Int): Drawn = draw(hour, step.toDouble())

    override fun draw(hour: Float, step: Double): Drawn {
        if (surface == EGL14.EGL_NO_SURFACE) return Drawn.NoWindow
        val watched = isWatched
        isWatched = false
        val from = System.nanoTime()
        if (!press.printBetween(hour, step, width, height)) return Drawn.NotReady
        // Present the finished frame to SurfaceFlinger BEFORE checking any timing fence so
        // frame presentation is never delayed by GPU synchronization.
        if (unchecked) {
            // Asking makes some chips wait, so it is done once after each cutting.
            val e = GLES30.glGetError()
            if (e == LOST) return Drawn.Lost
            if (e != GLES30.GL_NO_ERROR) throw ChipRefused("Printing: GL error 0x${Integer.toHexString(e)}")
            unchecked = false
        }
        val sign = if (watched) GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0) else 0L
        val swapped = EGL14.eglSwapBuffers(display, surface)
        if (sign != 0L) {
            val e = GLES30.glClientWaitSync(sign, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, PATIENT)
            GLES30.glDeleteSync(sign)
            val ok = e == GLES30.GL_ALREADY_SIGNALED || e == GLES30.GL_CONDITION_SATISFIED
            took = if (ok) System.nanoTime() - from else maxOf(PATIENT, System.nanoTime() - from)
        } else {
            took = 0
        }
        if (swapped) {
            val drawMs = (System.nanoTime() - from) / 1_000_000L
            if (WxDiag.waitingForWeather) WxDiag.markWeatherFrame("gl_swap_${drawMs}ms")
            else if (drawMs >= 80L) WxDiag.log("wx_egl", "slow_draw ms=$drawMs ${width}x${height}")
            return Drawn.Shown
        }
        return when (val e = EGL14.eglGetError()) {
            EGL14.EGL_CONTEXT_LOST -> Drawn.Lost
            EGL14.EGL_BAD_SURFACE, EGL14.EGL_BAD_NATIVE_WINDOW -> Drawn.NoWindow
            else -> throw ChipRefused("Showing: EGL error 0x${Integer.toHexString(e)}")
        }
    }

    override fun spare() = press.spare()

    override fun close() = end(display, context, dot, surface)

    companion object {
        /** Nanoseconds that the thread waits for the chip when a picture is timed, after presentation. */
        private const val PATIENT = 35_000_000L

        /** GL_CONTEXT_LOST, which OpenGL ES 3.0 knows only by its number. */
        private const val LOST = 0x507

        private fun end(display: EGLDisplay, context: EGLContext, vararg surfaces: EGLSurface) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            for (s in surfaces) if (s != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, s)
            // The context takes every texture and program with it.
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }

        private fun config(display: EGLDisplay): EGLConfig? {
            val wanted = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE,
            )
            val found = IntArray(1)
            if (!EGL14.eglChooseConfig(display, wanted, 0, null, 0, 0, found, 0) || found[0] < 1) return null
            val all = arrayOfNulls<EGLConfig>(found[0])
            if (!EGL14.eglChooseConfig(display, wanted, 0, all, 0, all.size, found, 0) || found[0] < 1) return null
            val bits = List(found[0]) { i ->
                IntArray(COLOURS.size) { c -> IntArray(1).also { EGL14.eglGetConfigAttrib(display, all[i], COLOURS[c], it, 0) }[0] }
            }
            return all[usual(bits)]
        }

        private val COLOURS = intArrayOf(EGL14.EGL_RED_SIZE, EGL14.EGL_GREEN_SIZE, EGL14.EGL_BLUE_SIZE, EGL14.EGL_ALPHA_SIZE)

        /**
         * The number of the config with 8 bits for each colour, best with 8 for alpha, which is what windows and pictures
         * have. The chip lists those with more bits first, and not everybody who takes a window's pictures can read them.
         * Each of [bits] is red, green, blue and alpha.
         */
        fun usual(bits: List<IntArray>): Int {
            fun first(alpha: Int?) = bits.indexOfFirst { it[0] == 8 && it[1] == 8 && it[2] == 8 && (alpha == null || it[3] == alpha) }
            return first(8).takeIf { it >= 0 } ?: first(null).coerceAtLeast(0)
        }

        /** Throws [ChipRefused] when this phone lacks what the press needs. [press] is made once the context is there. */
        fun open(press: () -> ScenePress): LiveStage {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            var context: EGLContext = EGL14.EGL_NO_CONTEXT
            var dot: EGLSurface = EGL14.EGL_NO_SURFACE
            try {
                val version = IntArray(2)
                if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) throw ChipRefused("No display")
                val config = config(display) ?: throw ChipRefused("No OpenGL ES 3")
                context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
                if (context == EGL14.EGL_NO_CONTEXT) throw ChipRefused("No context")
                dot = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
                if (dot == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, dot, dot, context)) throw ChipRefused("No surface")
                return LiveStage(display, config, context, dot, press().apply { open() })
            } catch (e: ChipRefused) {
                end(display, context, dot)
                throw e
            }
        }
    }
}
