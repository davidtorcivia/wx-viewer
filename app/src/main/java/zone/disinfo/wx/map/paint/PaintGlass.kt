package zone.disinfo.wx.map.paint

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.view.Surface
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Drawn
import zone.disinfo.wx.print.LiveStage

/**
 * [PaintPress] with a context and a window of its own, and a glass on which MapLibre draws its ink: a [SurfaceTexture] of
 * this context. Both come to the screen in one picture. While there is no window, a surface of one dot keeps the context.
 */
internal class PaintGlass private constructor(
    private val display: EGLDisplay,
    private val config: EGLConfig,
    private val context: EGLContext,
    private val dot: EGLSurface,
    private val press: PaintPress,
) : PaintChip {
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var width = 0
    private var height = 0
    private var land: SurfaceTexture? = null
    private var landId = 0
    private val matrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var waiting = false
    private var there = false
    private var unchecked = 3
    private var listen: () -> Unit = {}

    /** The glass for the map. [came] is called on this thread for each of its pictures. */
    private fun glass(handler: Handler, came: () -> Unit): SurfaceTexture {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        landId = id[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, landId)
        for (side in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, side, GLES30.GL_CLAMP_TO_EDGE)
        for (way in intArrayOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, way, GLES30.GL_LINEAR)
        return SurfaceTexture(landId).also {
            land = it
            listen = {
                it.setOnFrameAvailableListener({
                    waiting = true
                    came()
                }, handler)
            }
            listen()
        }
    }

    override fun window(window: Any?, width: Int, height: Int) {
        this.width = width
        this.height = height
        current(dot)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        surface = EGL14.EGL_NO_SURFACE
        if (window == null) return
        val made = try {
            EGL14.eglCreateWindowSurface(display, config, window, intArrayOf(EGL14.EGL_NONE), 0)
        } catch (e: IllegalArgumentException) {
            EGL14.EGL_NO_SURFACE
        }
        if (made == null || made == EGL14.EGL_NO_SURFACE) return
        if (EGL14.eglMakeCurrent(display, made, made, context)) surface = made else EGL14.eglDestroySurface(display, made)
        // Clear any OS 60 Hz frame-rate ceiling so LTPO panels ramp smoothly to 90-120 Hz on pan/zoom and idle down at rest.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && window is Surface && window.isValid)
            runCatching { window.setFrameRate(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
        if (land != null) {
            // A view that was out of sight may have taken the news of new pictures for itself.
            listen()
            waiting = true
        }
    }

    private fun current(surface: EGLSurface) {
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw ChipRefused("Cannot use the context: ${error()}")
    }

    private fun error() = "EGL error 0x${Integer.toHexString(EGL14.eglGetError())}"

    override fun land(): Long {
        val l = land ?: return 0
        if (!waiting) return 0
        waiting = false
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        try {
            l.updateTexImage()
        } catch (e: RuntimeException) {
            throw ChipRefused("Cannot take the map's picture: ${e.message}")
        }
        l.getTransformMatrix(matrix)
        // Before the first picture of the map there is nothing to show, and nothing came.
        there = l.timestamp != 0L
        return l.timestamp
    }

    override fun fills(camera: PaintCamera) = press.camera?.let { PaintPlan.fills(PaintPlan.fit(camera, it, press.rim)) } ?: false

    override fun draw(scene: PaintScene, camera: PaintCamera, density: Float, anew: Boolean, from: PaintScene?, over: Float, inking: PaintInking, roams: Boolean): Drawn {
        if (surface == EGL14.EGL_NO_SURFACE) return Drawn.NoWindow
        // Never finer than the window itself.
        if (anew || press.camera == null) press.paint(scene, camera, minOf(density, width / camera.width), from, over, if (roams) PaintPlan.ROAM else PaintPlan.MARGIN)
        press.show(camera, width, height, if (there) landId else 0, matrix, scene, inking, from, over)
        if (unchecked > 0) {
            // Asking makes some chips wait, so only the first pictures are asked.
            val e = GLES30.glGetError()
            if (e == LOST) return Drawn.Lost
            if (e != GLES30.GL_NO_ERROR) throw ChipRefused("Painting: GL error 0x${Integer.toHexString(e)}")
            unchecked--
        }
        if (EGL14.eglSwapBuffers(display, surface)) {
            press.stands()
            press.keepNext()
            return Drawn.Shown
        }
        return when (val e = EGL14.eglGetError()) {
            EGL14.EGL_CONTEXT_LOST -> Drawn.Lost
            EGL14.EGL_BAD_SURFACE, EGL14.EGL_BAD_NATIVE_WINDOW -> Drawn.NoWindow
            else -> throw ChipRefused("Showing: EGL error 0x${Integer.toHexString(e)}")
        }
    }

    override fun ahead(scene: PaintScene) = press.ahead(scene)

    override fun letGo() {
        land?.let {
            it.setOnFrameAvailableListener(null)
            // From here on the map's thread gets an error and not a wait when it hands over a picture.
            it.release()
        }
        land = null
        waiting = false
        there = false
    }

    override fun spare() = press.spare()

    override fun close() {
        letGo()
        press.close()
        end(display, context, dot, surface)
    }

    companion object {
        private const val LOST = 0x507

        private fun end(display: EGLDisplay, context: EGLContext, vararg surfaces: EGLSurface) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            for (s in surfaces) if (s != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, s)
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
            val colours = intArrayOf(EGL14.EGL_RED_SIZE, EGL14.EGL_GREEN_SIZE, EGL14.EGL_BLUE_SIZE, EGL14.EGL_ALPHA_SIZE)
            return all[LiveStage.usual(List(found[0]) { i -> IntArray(4) { c -> IntArray(1).also { EGL14.eglGetConfigAttrib(display, all[i], colours[c], it, 0) }[0] } })]
        }

        /**
         * On the thread that will paint. [ready] gets the glass for the map as soon as it is there;
         * it is null when the map draws for itself. Throws [ChipRefused] when this phone lacks what the press needs.
         */
        fun open(text: (String) -> String, handler: Handler, ready: ((SurfaceTexture) -> Unit)?, came: () -> Unit, programs: ProgramShelf? = null): PaintGlass {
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
                val glass = PaintGlass(display, config, context, dot, PaintPress(text, programs).apply { open() })
                if (ready != null) ready(glass.glass(handler, came))
                return glass
            } catch (e: ChipRefused) {
                end(display, context, dot)
                throw e
            }
        }
    }
}
