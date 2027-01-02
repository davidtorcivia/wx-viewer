package zone.disinfo.wx.alerts

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Visible, user-started and bounded data-fetch session; no alarms or location requests. */
class RainWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchJob: Job? = null
    private var deadline = 0L
    private var sessionId: String? = null
    private var launchId: String? = null
    private var foregroundStarted = false
    private var activeStorm: ActiveStorm? = null
    private var stormSeenAt = 0L
    /**
     * Without it the CPU sleeps in a pocket and a two-minute wait takes as long as it likes. Alarms
     * are no cheaper substitute: Doze spaces them about nine minutes apart. The cost is bounded by
     * the session, one hour at most.
     */
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var preferences: SharedPreferences
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        val owner = sessionId
        if (owner != null)
            scope.launch {
                RainWatchController.sessionBlocker(this@RainWatchService, owner)?.let(::finish)
            }
    }

    override fun onCreate() {
        super.onCreate()
        val admitted = RainWatchController.serviceCreated()
        launchId = admitted?.id
        if (admitted != null) {
            deadline = admitted.expiresAtElapsed
            // Fulfil Android's foreground-start contract before token checks, Binder
            // permission lookups or any asynchronous work, including a pending Stop.
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification("Starting rain watch…"),
                    if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    else 0,
                )
                foregroundStarted = true
                RainWatchController.foregroundReady(admitted.id)
            } catch (_: Exception) {
                RainWatchController.finished(
                    "Android could not start rain watch; check notification settings",
                    admitted.id,
                )
                stopSelf()
            }
        }
        preferences = getSharedPreferences("wx_settings_v1", MODE_PRIVATE)
        preferences.registerOnSharedPreferenceChangeListener(settingsListener)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            RainWatchController.stop(this)
            finish("Rain watch stopped")
            return START_NOT_STICKY
        }
        if (watchJob != null) return START_NOT_STICKY
        val token = intent?.getStringExtra("session_token")
        if (
            !foregroundStarted ||
                intent?.action != ACTION_START ||
                !RainWatchController.consumeStartToken(token)
        ) {
            sessionId = token
            finish("Open the app to start a new rain watch")
            return START_NOT_STICKY
        }
        sessionId = token
        RainWatchController.sessionBlocker(this, sessionId)?.let {
            finish(it)
            return START_NOT_STICKY
        }
        deadline =
            RainWatchController.expiresElapsedRealtime(requireNotNull(sessionId))
                ?: run {
                    finish("Rain watch stopped")
                    return START_NOT_STICKY
                }
        // Hold the wake lock only during active network checks (up to 95s), releasing between polls
        // so the CPU can sleep during the 2–5 minute wait instead of burning battery for an hour.
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wx:rain-watch")
                .apply { setReferenceCounted(false) }
        // Single exact deadline timer (settingsListener already reacts immediately to opt-outs).
        scope.launch {
            val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            if (remaining > 0L) delay(remaining)
            finish("Rain watch finished after one hour")
        }
        watchJob = scope.launch {
            val engine =
                WeatherAlertEngine(this@RainWatchService) {
                    !scope.isActive || !RainWatchController.isSessionActive(sessionId)
                }
            try {
                while (isActive && SystemClock.elapsedRealtime() < deadline) {
                    RainWatchController.sessionBlocker(this@RainWatchService, sessionId)?.let {
                        finish(it)
                        return@launch
                    }
                    val report =
                        try {
                            wakeLock?.acquire(95_000L)
                            engine.check(precipitationOnly = true)
                        } finally {
                            wakeLock?.let { if (it.isHeld) it.release() }
                        }
                    RainWatchController.sessionBlocker(this@RainWatchService, sessionId)?.let {
                        finish(it)
                        return@launch
                    }
                    if (report.outsideRadar) {
                        finish("Rain watch stopped: no live radar for your alert places")
                        return@launch
                    }
                    val interval =
                        if (report.allTargetsDry) AdaptiveRainCadence.WATCH_DRY_MILLIS
                        else AdaptiveRainCadence.WATCH_ACTIVE_MILLIS
                    val storm = report.activeStorm
                    if (storm != null) {
                        val sameSpell = activeStorm?.placeName == storm.placeName && activeStorm?.raining == storm.raining
                        if (!sameSpell) stormSeenAt = System.currentTimeMillis()
                        activeStorm = storm
                    } else {
                        activeStorm = null
                        stormSeenAt = 0L
                    }
                    val summary =
                        if (report.allTargetsDry)
                            "Dry two-hour outlook; checking about every 5 minutes"
                        else if (report.failures > 0)
                            "Live data unavailable; retrying about every 2 minutes"
                        else if (storm != null)
                            stormDetail(storm, System.currentTimeMillis())
                        else "Watching live precipitation about every 2 minutes"
                    RainWatchController.update(summary + ". " + report.summary, sessionId)
                    updateNotification(summary, storm)
                    // Honor the endpoint's two-minute cooldown after completion, not
                    // just from request start. Slow requests never cause catch-up bursts.
                    delay(interval)
                }
                finish("Rain watch finished after one hour")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                finish("Rain watch stopped after an unexpected error; open the app to restart")
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 dataSync quota callback: stop immediately rather than waiting on any request. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        finish("Android ended rain watch at its background service limit")
    }

    private fun stormLabel(storm: ActiveStorm): String {
        val kind = storm.kind?.label ?: "rain"
        return when (storm.peak) {
            "heavy" -> "Heavy $kind"
            "light" -> "Light $kind"
            else -> kind.replaceFirstChar { it.uppercase() }
        }
    }

    private fun stormDetail(storm: ActiveStorm, now: Long): String {
        val what = stormLabel(storm)
        fun mins(until: Long) = ceil((until - now).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(1)
        val start = storm.startMillis
        val end = storm.endMillis
        return when {
            !storm.raining && start != null && start > now ->
                "$what in ${mins(start)} min at ${storm.placeName}" + (end?.let { ", clears in ${mins(it)} min" }.orEmpty())
            end != null && end > now -> "$what at ${storm.placeName} · clears in ${mins(end)} min"
            else -> "$what active at ${storm.placeName}"
        }
    }

    private fun notification(summary: String, storm: ActiveStorm? = null): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent()
                    .setClassName(this, "zone.disinfo.wx.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val stop =
            PendingIntent.getService(
                this,
                1,
                Intent(this, RainWatchService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val now = System.currentTimeMillis()
        val minutes =
            ((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 59_999) / 60_000
        if (storm != null) {
            val what = stormLabel(storm)
            val target = if (!storm.raining) storm.startMillis else storm.endMillis
            val eta = target?.takeIf { it > now }?.let { ceil((it - now) / 60_000.0).toInt().coerceAtLeast(1) }
            val title = when {
                !storm.raining && eta != null -> "$what in $eta min · ${storm.placeName}"
                storm.raining && eta != null -> "$what · clears in $eta min · ${storm.placeName}"
                else -> "$what · ${storm.placeName}"
            }
            val channel =
                if (AlertScheduler.channelEnabled(this, AlertScheduler.STORM_LIVE_CHANNEL))
                    AlertScheduler.STORM_LIVE_CHANNEL
                else AlertScheduler.WATCH_CHANNEL
            val builder = NotificationCompat.Builder(this, channel)
                .setSmallIcon(zone.disinfo.wx.R.drawable.ic_stat_weather)
                .setContentTitle(title)
                .setContentText(summary)
                .setSubText("Rain watch · ${minutes}m left")
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            if (target != null && target > now) {
                builder.setWhen(target).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                val origin = stormSeenAt.takeIf { it in 1 until target } ?: storm.scanMillis
                val totalSec = ((target - origin) / 1_000L).toInt().coerceIn(60, 7200)
                val elapsedSec = ((now - origin) / 1_000L).toInt().coerceIn(0, totalSec)
                builder.setProgress(totalSec, elapsedSec, false)
            }
            return builder.build()
        }
        return NotificationCompat.Builder(this, AlertScheduler.WATCH_CHANNEL)
            .setSmallIcon(zone.disinfo.wx.R.drawable.ic_stat_weather)
            .setContentTitle("Rain watch · up to $minutes min left")
            .setContentText(summary)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        "$summary. Keeps checking with the screen off, using some battery."
                    )
            )
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    @Suppress("MissingPermission")
    private fun updateNotification(summary: String, storm: ActiveStorm? = null) {
        if (
            RainWatchController.isSessionActive(sessionId) &&
                AlertScheduler.notificationPermissionGranted(this)
        ) {
            runCatching {
                NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification(summary, storm))
            }
        }
    }

    private fun finish(reason: String) {
        RainWatchController.finished(reason, sessionId ?: launchId)
        scope.cancel()
        wakeLock?.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        preferences.unregisterOnSharedPreferenceChangeListener(settingsListener)
        scope.cancel()
        wakeLock?.release()
        RainWatchController.finished("Rain watch stopped", sessionId ?: launchId)
        RainWatchController.serviceDestroyed(launchId)
        super.onDestroy()
    }

    companion object {
        internal const val ACTION_START = "zone.disinfo.wx.RAIN_WATCH_START"
        internal const val ACTION_STOP = "zone.disinfo.wx.RAIN_WATCH_STOP"
        internal const val NOTIFICATION_ID = 4102
    }
}
