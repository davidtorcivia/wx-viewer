package zone.disinfo.wx.diag

import android.app.Application
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.BuildConfig

/**
 * Opt-in freeze & lifecycle diagnostics, compiled inert unless `-Pwx.diagLogUrl=...` is passed
 * at build time. Captures main-thread ANR stalls, visual Weather/Radar resume hangs, and
 * SurfaceView/EGL transition breadcrumbs, uploading stack traces directly from a background
 * watchdog thread so even a hard UI-thread deadlock still reports home.
 *
 * Privacy: never logs GPS coordinates, place names, or weather text — only generic route/surface
 * states, timings, device model/SDK, and thread stack traces.
 */
internal object WxDiag {
    private const val TAG = "WxDiag"
    private const val RING_CAP = 260
    private const val WATCHDOG_INTERVAL_MS = 150L
    private const val MAIN_STALL_TIER1_MS = 400L
    private const val MAIN_STALL_TIER2_MS = 1_500L
    private const val MAIN_STALL_TIER3_MS = 4_000L
    private const val WEATHER_STUCK_TIER1_MS = 1_500L
    private const val WEATHER_STUCK_TIER2_MS = 4_000L
    private const val WEATHER_SLOW_REPORT_MS = 500L
    private const val RADAR_STUCK_MS = 2_500L

    private val url: String = BuildConfig.DIAG_LOG_URL
    private val token: String = BuildConfig.DIAG_LOG_TOKEN
    val enabled: Boolean = url.isNotEmpty()

    val sessionId: String =
        if (!enabled) ""
        else ByteArray(4).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    var lastStatus by mutableStateOf("")
        private set

    private data class Event(
        val uptimeMs: Long,
        val wallMs: Long,
        val thread: String,
        val tag: String,
        val msg: String,
    )

    private val lock = Any()
    private val ring = ArrayDeque<Event>(RING_CAP)
    @Volatile private var installed = false
    @Volatile private var foreground = false
    @Volatile private var activePage = "init"
    @Volatile private var weatherState = "init"
    @Volatile private var radarState = "init"
    @Volatile private var weatherSurfaceVis = "init"
    @Volatile private var radarSurfaceVis = "init"
    @Volatile private var eventsSinceFlush = 0

    // Weather resume visual-freeze watchdog state
    @Volatile private var weatherWaitStartMs = 0L
    @Volatile private var weatherWaitReason = ""
    @Volatile private var weatherWaitTier = 0

    // Radar resume visual-freeze watchdog state
    @Volatile private var radarWaitStartMs = 0L
    @Volatile private var radarWaitReason = ""
    @Volatile private var radarWaitReported = false

    val waitingForWeather: Boolean
        get() = enabled && weatherWaitStartMs != 0L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val sender by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "wx-diag-net").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
    }
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun install(app: Application) {
        if (!enabled || installed) return
        installed = true
        log("app", "start session=$sessionId ver=${BuildConfig.VERSION_NAME} sdk=${Build.VERSION.SDK_INT} model=${Build.MANUFACTURER}/${Build.MODEL}")

        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                log("crash", "uncaught on ${thread.name}: ${throwable.javaClass.name}: ${throwable.message}")
                flush("crash_${throwable.javaClass.simpleName}", includeThreads = true, extraError = Log.getStackTraceString(throwable), syncTimeoutMs = 1_500L)
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(thread, throwable)
        }

        Thread(::watchdogLoop, "wx-watchdog").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
    }

    fun log(tag: String, msg: String) {
        if (!enabled) return
        val now = SystemClock.uptimeMillis()
        val wall = System.currentTimeMillis()
        val thr = Thread.currentThread().name
        synchronized(lock) {
            if (ring.size >= RING_CAP) ring.removeFirst()
            ring.addLast(Event(now, wall, thr, tag, msg))
            eventsSinceFlush++
        }
        Log.d(TAG, "[$tag] $msg")
    }

    fun setForeground(isForeground: Boolean, lifecycleEvent: String) {
        if (!enabled) return
        foreground = isForeground
        log("activity", "$lifecycleEvent fg=$isForeground page=$activePage")
        if (!isForeground) {
            weatherWaitStartMs = 0L
            radarWaitStartMs = 0L
            if (eventsSinceFlush > 0) flush("background_flush", includeThreads = false)
        }
    }

    fun onRoute(
        page: String,
        showSettings: Boolean,
        showSearch: Boolean,
        cityPage: Boolean,
        painted: Boolean,
        otherSurface: Boolean,
        cityMounted: Boolean,
        mapMounted: Boolean,
    ) {
        if (!enabled) return
        val prev = activePage
        val next = when {
            showSettings -> "Settings"
            showSearch -> "Places"
            else -> page
        }
        activePage = next
        log(
            "route",
            "$prev->$next cityPage=$cityPage painted=$painted otherSurf=$otherSurface mounted=(city=$cityMounted,map=$mapMounted)",
        )
        if (cityPage && prev != "Weather") {
            expectWeatherLive("from=$prev")
        } else if (!cityPage) {
            clearWeatherWait()
        }
        if (painted && prev != "Radar") {
            radarWaitStartMs = SystemClock.uptimeMillis()
            radarWaitReason = "from=$prev"
            radarWaitReported = false
        } else if (!painted) {
            radarWaitStartMs = 0L
        }
    }

    fun expectWeatherLive(reason: String) {
        if (!enabled) return
        weatherWaitStartMs = SystemClock.uptimeMillis()
        weatherWaitReason = reason
        weatherWaitTier = 0
        log("wx_wait", "expect_live reason=$reason wxState=$weatherState wxSurf=$weatherSurfaceVis radarSurf=$radarSurfaceVis")
    }

    fun clearWeatherWait() {
        weatherWaitStartMs = 0L
        weatherWaitTier = 0
    }

    fun markWeatherFrame(source: String) {
        if (!enabled) return
        val started = weatherWaitStartMs
        if (started == 0L) return
        weatherWaitStartMs = 0L
        weatherWaitTier = 0
        val ms = (SystemClock.uptimeMillis() - started).coerceAtLeast(0L)
        log("wx_wait", "live_ok src=$source latency=${ms}ms reason=$weatherWaitReason")
        if (ms >= WEATHER_SLOW_REPORT_MS) {
            flush("weather_resume_slow_${ms}ms", includeThreads = true)
        }
    }

    fun onWeatherState(state: String) {
        if (!enabled) return
        if (weatherState == state) return
        val prev = weatherState
        weatherState = state
        log("wx_state", "$prev->$state")
        if (state == "Live" && weatherWaitStartMs != 0L) {
            markWeatherFrame("state_live")
        }
    }

    fun onWeatherSurface(vis: String) {
        if (!enabled) return
        weatherSurfaceVis = vis
        log("wx_surf", vis)
    }

    fun onRadarState(state: String) {
        if (!enabled) return
        if (radarState == state) return
        val prev = radarState
        radarState = state
        log("rd_state", "$prev->$state")
        if (state == "Live" && radarWaitStartMs != 0L) {
            val ms = (SystemClock.uptimeMillis() - radarWaitStartMs).coerceAtLeast(0L)
            radarWaitStartMs = 0L
            log("rd_wait", "live_ok latency=${ms}ms reason=$radarWaitReason")
            if (ms >= 800L) flush("radar_resume_slow_${ms}ms", includeThreads = true)
        }
    }

    fun onRadarSurface(vis: String) {
        if (!enabled) return
        radarSurfaceVis = vis
        log("rd_surf", vis)
    }

    private fun watchdogLoop() {
        var pingPending = false
        var pingSentAt = 0L
        var stallTier = 0
        var lastPingAckAt = SystemClock.uptimeMillis()
        val pong = Runnable {
            lastPingAckAt = SystemClock.uptimeMillis()
            pingPending = false
        }

        while (true) {
            try {
                Thread.sleep(WATCHDOG_INTERVAL_MS)
            } catch (_: InterruptedException) {
                return
            }
            val now = SystemClock.uptimeMillis()

            // 1. Main-thread stall / deadlock detection
            if (!pingPending) {
                if (stallTier > 0) {
                    val totalMs = (lastPingAckAt - pingSentAt).coerceAtLeast(0L)
                    log("watchdog", "main_recovered after ${totalMs}ms page=$activePage")
                    if (totalMs >= 600L) {
                        flush("main_recovered_${totalMs}ms", includeThreads = false)
                    }
                    stallTier = 0
                }
                if (foreground) {
                    pingPending = true
                    pingSentAt = now
                    mainHandler.post(pong)
                }
            } else {
                val stallMs = now - pingSentAt
                val nextTier = when {
                    stallMs >= MAIN_STALL_TIER3_MS -> 3
                    stallMs >= MAIN_STALL_TIER2_MS -> 2
                    stallMs >= MAIN_STALL_TIER1_MS -> 1
                    else -> 0
                }
                if (nextTier > stallTier) {
                    stallTier = nextTier
                    log("watchdog", "MAIN_FREEZE stall=${stallMs}ms tier=$nextTier page=$activePage wxState=$weatherState rdState=$radarState")
                    flush("main_freeze_${stallMs}ms", includeThreads = true)
                }
            }

            // 2. Visual Weather resume freeze detection (even when Main Looper isn't blocked)
            val wxStart = weatherWaitStartMs
            if (foreground && wxStart != 0L) {
                val waitMs = now - wxStart
                val nextWxTier = when {
                    waitMs >= WEATHER_STUCK_TIER2_MS -> 2
                    waitMs >= WEATHER_STUCK_TIER1_MS -> 1
                    else -> 0
                }
                if (nextWxTier > weatherWaitTier) {
                    weatherWaitTier = nextWxTier
                    log("watchdog", "WEATHER_VISUAL_FREEZE wait=${waitMs}ms tier=$nextWxTier reason=$weatherWaitReason wxState=$weatherState wxSurf=$weatherSurfaceVis rdSurf=$radarSurfaceVis")
                    flush("weather_visual_freeze_${waitMs}ms", includeThreads = true)
                }
            }

            // 3. Visual Radar resume freeze detection
            val rdStart = radarWaitStartMs
            if (foreground && rdStart != 0L && !radarWaitReported) {
                val waitMs = now - rdStart
                if (waitMs >= RADAR_STUCK_MS) {
                    radarWaitReported = true
                    log("watchdog", "RADAR_VISUAL_FREEZE wait=${waitMs}ms reason=$radarWaitReason rdState=$radarState rdSurf=$radarSurfaceVis")
                    flush("radar_visual_freeze_${waitMs}ms", includeThreads = true)
                }
            }
        }
    }

    fun flush(reason: String, includeThreads: Boolean = true, extraError: String? = null, syncTimeoutMs: Long = 0L) {
        if (!enabled) return
        val payload = buildPayload(reason, includeThreads, extraError)
        val latch = if (syncTimeoutMs > 0L) CountDownLatch(1) else null
        if (reason == "manual_tap") {
            mainHandler.post { lastStatus = "Sending…" }
        }
        try {
            sender.execute {
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("Content-Type", "application/json; charset=utf-8")
                        .header("X-Diag-Token", token)
                        .header("User-Agent", "WX-Viewer-Diag/1.0")
                        .post(payload.toRequestBody(JSON_MEDIA))
                        .build()
                    http.newCall(req).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        val id = runCatching { JSONObject(body).optString("id", "") }.getOrDefault("")
                        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                        val status = if (res.isSuccessful) {
                            eventsSinceFlush = 0
                            "Sent ${if (id.isNotEmpty()) "#$id " else ""}($reason @ $stamp)"
                        } else {
                            "Send failed HTTP ${res.code} ($stamp)"
                        }
                        Log.i(TAG, status)
                        mainHandler.post { lastStatus = status }
                    }
                } catch (e: Exception) {
                    val msg = "Send error: ${e.javaClass.simpleName}: ${e.message}"
                    Log.w(TAG, msg)
                    mainHandler.post { lastStatus = msg }
                } finally {
                    latch?.countDown()
                }
            }
            if (latch != null) latch.await(syncTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            latch?.countDown()
        }
    }

    private fun buildPayload(reason: String, includeThreads: Boolean, extraError: String?): String {
        val eventsSnapshot = synchronized(lock) { ring.toList() }
        val rt = Runtime.getRuntime()
        val root = JSONObject().apply {
            put("session", sessionId)
            put("reason", reason)
            put("uptimeMs", SystemClock.uptimeMillis())
            put("foreground", foreground)
            put("activePage", activePage)
            put("weatherState", weatherState)
            put("radarState", radarState)
            put("weatherSurfaceVis", weatherSurfaceVis)
            put("radarSurfaceVis", radarSurfaceVis)
            put(
                "device",
                JSONObject().apply {
                    put("manufacturer", Build.MANUFACTURER)
                    put("model", Build.MODEL)
                    put("sdk", Build.VERSION.SDK_INT)
                    put("release", Build.VERSION.RELEASE)
                    put("versionName", BuildConfig.VERSION_NAME)
                    put("cpus", rt.availableProcessors())
                    put("heapUsedMb", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024))
                    put("heapMaxMb", rt.maxMemory() / (1024 * 1024))
                    put("nativeHeapMb", Debug.getNativeHeapAllocatedSize() / (1024 * 1024))
                },
            )
            if (extraError != null) put("error", extraError)

            val arr = JSONArray()
            var prevUptime = eventsSnapshot.firstOrNull()?.uptimeMs ?: 0L
            for (e in eventsSnapshot) {
                arr.put(
                    JSONObject().apply {
                        put("t", e.uptimeMs)
                        put("dt", e.uptimeMs - prevUptime)
                        put("thr", e.thread)
                        put("tag", e.tag)
                        put("msg", e.msg)
                    },
                )
                prevUptime = e.uptimeMs
            }
            put("events", arr)

            if (includeThreads) {
                val threadsObj = JSONObject()
                val all = Thread.getAllStackTraces()
                for ((thr, stack) in all) {
                    val name = thr.name
                    val interesting =
                        name == "main" ||
                            name.startsWith("river") ||
                            name == "paint" ||
                            name.contains("GL", ignoreCase = true) ||
                            name.contains("Map", ignoreCase = true) ||
                            name.contains("Render", ignoreCase = true) ||
                            name.startsWith("city") ||
                            name.startsWith("DefaultDispatcher") ||
                            stack.any {
                                it.className.startsWith("zone.disinfo.wx.") ||
                                    it.className.startsWith("org.maplibre.")
                            }
                    if (!interesting) continue
                    val frames = JSONArray()
                    for (frame in stack.take(40)) {
                        frames.put(frame.toString())
                    }
                    threadsObj.put("$name [${thr.state}]", frames)
                }
                put("threads", threadsObj)
            }
        }
        return root.toString()
    }

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
}
