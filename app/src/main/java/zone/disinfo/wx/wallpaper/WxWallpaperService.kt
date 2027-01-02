package zone.disinfo.wx.wallpaper

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.io.File
import java.util.concurrent.Executor
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.press.AssetStock
import zone.disinfo.wx.city.press.CityEngine
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.data.WeatherRepository
import zone.disinfo.wx.dress.Dresses
import zone.disinfo.wx.dress.PageDress
import zone.disinfo.wx.dress.baseOf
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.PackScene
import zone.disinfo.wx.print.SceneHost
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource
import zone.disinfo.wx.sheet.Sheets
import zone.disinfo.wx.sheet.press.SheetGrain
import zone.disinfo.wx.ui.city.DayPart
import zone.disinfo.wx.ui.city.PageStory
import zone.disinfo.wx.ui.city.SeenPictures
import zone.disinfo.wx.ui.city.pageStory

/**
 * Whether a wallpaper that shows a scene of this [kind] is to be opened again when a pack of a city has come. Over a city only if its own place has another pack now than the one with the checksum [city]:
 * new dresses are cut for the new one, and over the old one none would ever be worn again. [standing] is what [Cities.standing] says.
 */
internal fun isOutdone(kind: String?, city: String?, standing: Pair<String, String>?): Boolean = kind != "city" || standing != null && standing.second != city

/**
 * Android Live Wallpaper rendering the user's active place as a live, weather-accurate woodblock
 * print via the shared headless [SceneHost].
 *
 * Guarantees immediate, non-blank rendering in Android's Wallpaper Picker preview and on the home
 * screen:
 * - Implements both [CityPage.Measure] overloads so city packs and regional land sheets both lay out.
 * - Never calls `holder.setFixedSize()` on the system wallpaper surface.
 * - Shows a pre-decoded woodblock still or atmospheric sky gradient on frame 1 while GL planes
 *   unpack, then swaps seamlessly to the live woodblock press.
 * - Pauses GL immediately when hidden (0% CPU screen off) and caps ambient motion to 24 fps.
 */
class WxWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = PrintEngine()

    private class FullBleedMeasure(private val window: PressWindow) : CityPage.Measure {
        override fun window(city: CityNumbers, forecast: CityForecast): PressWindow = window
        override fun window(number: Double): PressWindow = window
    }

    private inner class PrintEngine : Engine() {
        private val main = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val page = CityPage()

        private var host: SceneHost? = null
        private var source: SceneSource? = null
        private var loadJob: Job? = null
        private var tickerJob: Job? = null
        private var placeId: String? = null
        private var mountedKind: String? = null
        /** The checksum of its pack. */
        private var mountedCity: String? = null
        private var mountedLand: String? = null
        private var mountedSheet: String? = null
        /** What the scene wears that stands here. */
        @Volatile private var dress: PageDress? = null
        private var surfaceWidth = 0
        private var surfaceHeight = 0
        private var visible = false

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            val app = applicationContext
            scope.launch {
                runCatching { AssetStock(app).prepare() }
                runCatching { SheetGrain.prepare(app) }
            }
            // Upgrade automatically if the active city or regional sheet finishes downloading.
            scope.launch {
                Cities.of(app).arrived.drop(1).collect {
                    if (isOutdone(mountedKind, mountedCity, activePlace()?.let { (place) -> Cities.of(app).standing(place) })) reloadScene()
                }
            }
            scope.launch {
                Sheets.of(app).arrived.drop(1).collect {
                    // A sheet that stands here may be the one before the one that has just come.
                    if (mountedKind == "sky" || mountedKind == "sheet" && mountedLand?.let { Sheets.of(app).standing(it) } != mountedSheet) reloadScene()
                }
            }
            scope.launch {
                Dresses.of(app).arrived.drop(1).collect {
                    if (dress?.isAnother() == true) reloadScene()
                    // It may also have been switched off.
                    else main.post { host?.wake() }
                }
            }
            reloadScene()
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            val frame = holder.surfaceFrame
            if (frame != null && !frame.isEmpty && (surfaceWidth == 0 || surfaceHeight == 0)) {
                surfaceWidth = frame.width()
                surfaceHeight = frame.height()
                updateMeasure(surfaceWidth, surfaceHeight)
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceWidth = width
            surfaceHeight = height
            updateMeasure(width, height)
            host?.let { h ->
                h.size(width, height)
                if (holder.surface.isValid) {
                    h.attach(holder.surface, width, height)
                    if (visible || isPreview) h.resume()
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            host?.detach()
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            this.visible = visible
            val powerSave =
                runCatching { getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }
                    .getOrDefault(false)
            if (visible) {
                host?.moving = !powerSave
                host?.resume()
                startTicker()
            } else {
                tickerJob?.cancel()
                tickerJob = null
                host?.pause()
            }
        }

        override fun onDestroy() {
            tickerJob?.cancel()
            loadJob?.cancel()
            scope.cancel()
            host?.detach()
            host?.close()
            host = null
            source?.close()
            source = null
            super.onDestroy()
        }

        private fun startTicker() {
            tickerJob?.cancel()
            tickerJob = scope.launch {
                while (isActive) {
                    refreshForecastAndCheckPlace()
                    delay(REFRESH_TICK_MS)
                }
            }
        }

        private fun updateMeasure(widthPx: Int, heightPx: Int) {
            if (widthPx <= 0 || heightPx <= 0) return
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            val widthDp = widthPx / density.toDouble()
            val heightDp = heightPx / density.toDouble()
            val dots = min(2.0, density.toDouble())
            val win = PressWindow(
                width = widthDp,
                height = heightDp,
                dots = dots,
                words = 0.0,
                names = 0.0,
                foot = heightDp,
                numberWidth = 0.0,
                numberHeight = 0.0,
            )
            page.measure = FullBleedMeasure(win)
        }

        private fun activePlace(): Pair<Place, String>? {
            val settings = runCatching { SettingsStore(applicationContext).load() }.getOrNull() ?: return null
            val place = settings.currentPlace?.takeIf { settings.locationEnabled }
                ?: settings.places.firstOrNull()
                ?: return null
            return place to settings.serverUrl
        }

        private fun reloadScene() {
            loadJob?.cancel()
            loadJob = scope.launch {
                val (place, server) = activePlace() ?: return@launch
                placeId = place.id
                val app = applicationContext
                val settings = SettingsStore(app).load()
                val allPlaces = listOfNotNull(settings.currentPlace?.takeIf { settings.locationEnabled }) + settings.places
                Cities.of(app).look(place, allPlaces)
                Sheets.of(app).look(place, allPlaces)

                val cached = runCatching { WeatherRepository(app, server).cachedForecast(place) }.getOrNull()
                val now = System.currentTimeMillis()
                val story = pageStory(place, cached?.forecast, null, emptyList(), settings.displayUnits, now)
                Dresses.of(app).keepIfUntold(settings.holidays)
                val wears = PageDress(Dresses.of(app), story.axis)
                dress = wears
                val forecast = forecast(story, wears)
                page.forecast = forecast

                val skyColors = fallbackSkyColors(story.sky)
                val cachedStill = runCatching {
                    SeenPictures.of(app).takeWidgetBackdrop(
                        place.lat,
                        place.lon,
                        DayPart.of(story.sky, 0.0),
                        story.sky.weather(0.0),
                    )
                }.getOrNull()

                val (kind, inner) = openSource(place, forecast, wears)
                mountedKind = kind
                val wrapped = WallpaperSceneSource(inner, cachedStill, skyColors)
                withContext(Dispatchers.Main) {
                    if (!isActive) {
                        wrapped.close()
                        return@withContext
                    }
                    mountSource(wrapped)
                }
            }
        }

        private suspend fun refreshForecastAndCheckPlace() {
            val (place, server) = activePlace() ?: return
            if (place.id != placeId) {
                reloadScene()
                return
            }
            val app = applicationContext
            val settings = SettingsStore(app).load()
            val repo = WeatherRepository(app, server)
            val cached = runCatching { repo.cachedForecast(place) }.getOrNull()
            val bundle =
                if (cached == null || cached.ageMillis >= FORECAST_STALE_MS) {
                    runCatching { repo.placeBundle(place) }.getOrNull()
                } else null
            val forecastData = bundle?.forecast ?: cached?.forecast
            val now = System.currentTimeMillis()
            val story = pageStory(place, forecastData, bundle?.nowcast, emptyList(), settings.displayUnits, now, bundle?.air)
            val wears = dress
            wears?.hours = story.axis
            page.forecast = forecast(story, wears)
            main.post { host?.wake() }
            // Another day is near, or what was to be worn has come.
            if (wears?.isAnother() == true) reloadScene()
            // Not before something stands here: no first picture waits for a dress.
            else if (source != null) {
                val cities = Cities.of(app)
                val sheets = Sheets.of(app)
                Dresses.of(app).look(baseOf(place, cities, sheets), settings.places.mapNotNull { baseOf(it, cities, sheets) })
            }
        }

        private fun forecast(story: PageStory, wears: PageDress?) =
            CityForecast(wears?.let { story.sky.keeping(it.kept(story.axis)) } ?: story.sky, days = emptyList())

        private suspend fun openSource(place: Place, initialForecast: CityForecast, wears: PageDress): Pair<String, SceneSource?> {
            val app = applicationContext
            val cities = Cities.of(app)
            val pack = runCatching { cities.open(place) }.getOrNull()
            if (pack != null) {
                val engine = CityEngine(page, File(app.cacheDir, "city"), AssetStock(app), { page.forecast ?: initialForecast }, wardrobe = wears.wardrobe)
                val made = runCatching { engine.scene(pack) }.getOrNull()
                if (made != null) {
                    mountedCity = pack.sha256
                    return "city" to PackScene(made) { e -> cities.refuse(pack, e.why) }
                }
                pack.close()
            }
            val sheets = Sheets.of(app)
            val land = sheets.land(place.lat, place.lon)
            if (land != null && !sheets.isPending(land)) {
                mountedLand = land
                mountedSheet = sheets.standing(land)
                return "sheet" to sheets.source(land, place.lat, page, wears) { page.forecast ?: initialForecast }
            }
            return "sky" to null
        }

        private fun mountSource(next: SceneSource) {
            val oldHost = host
            val oldSource = source
            host = null
            source = next
            oldHost?.detach()
            oldHost?.close()
            oldSource?.close()

            val holder = surfaceHolder
            val frame = holder.surfaceFrame
            val w = if (surfaceWidth > 0) surfaceWidth else (frame?.width() ?: 0)
            val h = if (surfaceHeight > 0) surfaceHeight else (frame?.height() ?: 0)
            if (w > 0 && h > 0) {
                surfaceWidth = w
                surfaceHeight = h
                updateMeasure(w, h)
            }
            // Never resize the system WallpaperService SurfaceHolder via setFixedSize.
            val newHost = SceneHost(
                context = applicationContext,
                source = next,
                maxFps = MAX_WALLPAPER_FPS,
                setFixedSize = { _, _ -> },
            )
            host = newHost
            val powerSave =
                runCatching { getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }
                    .getOrDefault(false)
            newHost.moving = !powerSave
            if (w > 0 && h > 0) {
                newHost.size(w, h)
                if (holder.surface.isValid) newHost.attach(holder.surface, w, h)
            }
            if (visible || isPreview) newHost.resume()
        }
    }

    private companion object {
        const val MAX_WALLPAPER_FPS = 24
        const val REFRESH_TICK_MS = 15 * 60_000L
        const val FORECAST_STALE_MS = 45 * 60_000L
    }
}

/** Top & bottom sRGB (0..1) sky colors from the current forecast hour for an instant warm woodblock gradient. */
internal fun fallbackSkyColors(sky: Hours): FloatArray {
    val light = sky.light(0.0)
    val clock = light.near(sky.clock(0.0))
    val day = light.seen && clock > light.sunrise && clock < light.sunset
    val twilight = light.seen && (kotlin.math.abs(clock - light.sunrise) < 1.1 || kotlin.math.abs(clock - light.sunset) < 1.1)
    return when {
        twilight -> floatArrayOf(0.16f, 0.21f, 0.34f, 0.86f, 0.56f, 0.42f)
        day -> floatArrayOf(0.45f, 0.62f, 0.77f, 0.90f, 0.88f, 0.80f)
        else -> floatArrayOf(0.08f, 0.11f, 0.19f, 0.19f, 0.24f, 0.34f)
    }
}

/**
 * Wraps a city or regional [SceneSource] so Android's wallpaper preview & home screen paint an
 * immediate woodblock still (or atmospheric sky gradient) on frame 1 while the full GL press
 * unpacks planes in the background, then hands over cleanly with zero blank frames.
 */
private class WallpaperSceneSource(
    private val inner: SceneSource?,
    private val cachedStill: Bitmap?,
    private val skyColors: FloatArray,
) : SceneSource {
    override val fills: Boolean get() = true

    override fun press(worker: Executor, wake: () -> Unit): ScenePress {
        val live = inner?.press(worker, wake)
        return WallpaperPress(inner, live, cachedStill, skyColors)
    }

    override fun still(hour: Float): Int = inner?.still(hour) ?: 0

    override fun still(number: Int): Bitmap? = inner?.still(number) ?: cachedStill

    override fun close() {
        inner?.close()
    }
}

private class WallpaperPress(
    private val source: SceneSource?,
    private val inner: ScenePress?,
    private val cachedStill: Bitmap?,
    private val skyColors: FloatArray,
) : ScenePress {
    private var program = 0
    private var vao = 0
    private var tex = 0
    private var texAspect = 1f
    private var stillDrawn = false
    private var liveReady = false
    private var drawnW = 0
    private var drawnH = 0

    override fun open() {
        inner?.open()
        ensureStillPipeline()
    }

    override fun work(): Boolean = inner?.work() ?: false

    override fun print(hour: Float, step: Int, width: Int, height: Int): Boolean =
        printBetween(hour, step.toDouble(), width, height)

    override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean {
        if (inner != null && inner.printBetween(hour, step, width, height)) {
            if (!liveReady) {
                liveReady = true
                releaseStillPipeline()
            }
            return true
        }
        // Inner press is still unpacking (or offline sky-only fallback): paint the cached/still woodblock once immediately.
        if (stillDrawn && drawnW == width && drawnH == height) return false
        ensureStillPipeline()
        if (program == 0) return false
        if (tex == 0) {
            val bmp = runCatching { source?.let { it.still(it.still(hour)) } }.getOrNull() ?: cachedStill
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                uploadBitmap(bmp)
            }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindVertexArray(vao)
        GLES30.glUseProgram(program)
        val hasTex = tex != 0
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "hasTex"), if (hasTex) 1 else 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(program, "topC"), skyColors[0], skyColors[1], skyColors[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(program, "botC"), skyColors[3], skyColors[4], skyColors[5])
        if (hasTex) {
            val viewAspect = width.toFloat() / height.coerceAtLeast(1)
            val sx = if (viewAspect > texAspect) 1f else viewAspect / texAspect
            val sy = if (viewAspect > texAspect) texAspect / viewAspect else 1f
            GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "crop"), sx, sy)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "tex"), 0)
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glUseProgram(0)
        stillDrawn = true
        drawnW = width
        drawnH = height
        return true
    }

    override val moves: Moves? get() = if (liveReady) inner?.moves else Moves.Nothing
    override val hurries: Boolean get() = if (liveReady) inner?.hurries == true else false
    override val sort: Int get() = inner?.sort ?: 0

    override fun spare() {
        inner?.spare()
        if (liveReady) releaseStillPipeline()
    }

    private fun uploadBitmap(bmp: Bitmap) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && bmp.config == Bitmap.Config.HARDWARE) return
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id == 0) return
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        tex = id
        texAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
    }

    private fun ensureStillPipeline() {
        if (vao == 0) {
            val vaos = IntArray(1)
            GLES30.glGenVertexArrays(1, vaos, 0)
            vao = vaos[0]
        }
        if (program != 0) return
        val vs = compile(GLES30.GL_VERTEX_SHADER, STILL_V)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, STILL_F)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES30.glDeleteShader(vs)
            if (fs != 0) GLES30.glDeleteShader(fs)
            return
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            GLES30.glDeleteProgram(p)
            return
        }
        program = p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        if (s == 0) return 0
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            GLES30.glDeleteShader(s)
            return 0
        }
        return s
    }

    private fun releaseStillPipeline() {
        if (tex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
            tex = 0
        }
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            program = 0
        }
        if (vao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            vao = 0
        }
    }

    private companion object {
        const val STILL_V = """#version 300 es
out vec2 uv;
void main() {
  vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1);
  uv = vec2(c.x, 1.0 - c.y);
  gl_Position = vec4(c * 2.0 - 1.0, 0.0, 1.0);
}
"""
        const val STILL_F = """#version 300 es
precision highp float;
in vec2 uv;
uniform int hasTex;
uniform sampler2D tex;
uniform vec2 crop;
uniform vec3 topC, botC;
out vec4 o;
void main() {
  if (hasTex != 0) {
    vec2 q = (uv - 0.5) * crop + 0.5;
    o = vec4(texture(tex, clamp(q, vec2(0.0), vec2(1.0))).rgb, 1.0);
  } else {
    float g = smoothstep(0.0, 1.0, uv.y);
    o = vec4(mix(topC, botC, g), 1.0);
  }
}
"""
    }
}
