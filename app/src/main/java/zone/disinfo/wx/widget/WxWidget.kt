package zone.disinfo.wx.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import zone.disinfo.wx.MainActivity
import zone.disinfo.wx.R
import zone.disinfo.wx.alerts.AlertScheduler
import zone.disinfo.wx.data.CachedForecast
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.data.ThemeMode
import zone.disinfo.wx.data.WeatherRepository
import zone.disinfo.wx.ui.DAY_SKY_ALTITUDE
import zone.disinfo.wx.ui.city.DayPart
import zone.disinfo.wx.ui.city.SeenPictures
import zone.disinfo.wx.ui.city.pageStory
import zone.disinfo.wx.ui.paintedMapWanted
import zone.disinfo.wx.ui.rooms.roomStill
import zone.disinfo.wx.ui.webSunAltitude

/**
 * Weather for the place the app last showed. The system redraws it every half hour, and a redraw
 * that finds an old forecast asks WorkManager for a new one, so it needs neither alerts nor the app.
 */
class WxWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        holdWhile(update(context))

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        options: Bundle,
    ) = holdWhile(update(context))

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(REFRESH_WORK)
    }

    /** Keeps the process alive until the drawing is delivered. */
    private fun holdWhile(job: Job) {
        val pending = goAsync() ?: return
        job.invokeOnCompletion { pending.finish() }
    }

    companion object {
        private const val REFRESH_WORK = "wx-widget-refresh"
        private const val REFRESH_AFTER = 45 * 60_000L
        private const val PREFS = "wx_widget"
        private const val PLACE = "place_id"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val drawing = Mutex()

        /**
         * Redraws every placed widget from saved data; returns at once and does nothing without one.
         * Pass the place the app is showing so the widget follows it.
         */
        fun update(context: Context, placeId: String? = null): Job {
            val app = context.applicationContext
            return scope.launch {
                try {
                    if (placeId != null)
                        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putString(PLACE, placeId)
                            .apply()
                    if (redraw(app)) requestRefresh(app)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A launcher or system-service failure must not take the app down with it.
                }
            }
        }

        private fun placedIds(context: Context): IntArray =
            AppWidgetManager.getInstance(context)
                ?.getAppWidgetIds(ComponentName(context, WxWidget::class.java)) ?: IntArray(0)

        internal fun isPlaced(context: Context): Boolean = placedIds(context).isNotEmpty()

        internal fun place(context: Context) =
            widgetPlace(
                SettingsStore(context).load(),
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PLACE, null),
            )

        /** Returns whether a placed widget is short of recent weather. */
        internal suspend fun redraw(context: Context): Boolean =
            drawing.withLock {
                val ids = placedIds(context)
                if (ids.isEmpty()) return false
                val settings = SettingsStore(context).load()
                val place = place(context)
                val cached: CachedForecast? =
                    place?.let { WeatherRepository(context, settings.serverUrl).cachedForecast(it) }
                val now = System.currentTimeMillis()
                val content = widgetContent(place, cached, settings.displayUnits, now)
                val nightMode =
                    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                        Configuration.UI_MODE_NIGHT_YES
                val sunUp = place == null || webSunAltitude(now, place.lat, place.lon) > DAY_SKY_ALTITUDE
                val dark =
                    when (settings.themeMode) {
                        ThemeMode.SYSTEM -> nightMode
                        ThemeMode.DARK -> true
                        ThemeMode.LIGHT -> false
                        ThemeMode.SKY -> !sunUp
                    }
                val backdrop =
                    if (place != null && paintedMapWanted(settings)) {
                        runCatching {
                            val sky = pageStory(place, cached?.forecast, null, emptyList(), settings.displayUnits, now).sky
                            SeenPictures.of(context).takeWidgetBackdrop(place.lat, place.lon, DayPart.of(sky, 0.0), sky.weather(0.0))
                                ?: withTimeoutOrNull(1_500L) { roomStill(context, place, sky) }
                        }.getOrNull()
                    } else null
                try {
                    val renderer = WidgetRenderer(context, content, place?.id, backdrop)
                    val manager = AppWidgetManager.getInstance(context)
                    for (id in ids)
                        manager.updateAppWidget(
                            id,
                            renderer.views(
                                manager.getAppWidgetOptions(id),
                                dark,
                                followsSystem = settings.themeMode == ThemeMode.SYSTEM,
                            ),
                        )
                } finally {
                    backdrop?.recycle()
                }
                place != null && (cached == null || cached.ageMillis >= REFRESH_AFTER)
            }

        private fun requestRefresh(context: Context) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    REFRESH_WORK,
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
                        .setConstraints(
                            Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                .build()
                        )
                        .build(),
                )
        }
    }
}

/** One forecast for the widget's place. It uses the saved position and never asks for a new one. */
class WidgetRefreshWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!WxWidget.isPlaced(applicationContext)) return Result.success()
        val place = WxWidget.place(applicationContext) ?: return Result.success()
        val server = SettingsStore(applicationContext).load().serverUrl
        return try {
            WeatherRepository(applicationContext, server).forecast(place)
            WxWidget.redraw(applicationContext)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The next half-hourly redraw asks again, so there is no need to keep trying here.
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

internal class WidgetRenderer(
    private val context: Context,
    private val content: WidgetContent,
    private val placeId: String?,
    private val backdrop: Bitmap? = null,
) {
    private val painter = WidgetPainter(context)

    fun views(options: Bundle, dark: Boolean, followsSystem: Boolean): RemoteViews {
        // From Android 12 the launcher picks between a light and a dark picture by itself.
        // At night both themes paint the same sky.
        val sunlit = content.sky?.let { it.sunAltitude > DAY_SKY_ALTITUDE } ?: true
        val themes =
            if (Build.VERSION.SDK_INT >= 31 && followsSystem && sunlit) listOf(false, true)
            else listOf(dark)
        val sizes = sizes(options)
        // The system rejects an update whose pictures together exceed one and a half screens.
        val screen = context.resources.displayMetrics.let { it.widthPixels * it.heightPixels }
        val budget = (screen * 1.2f / (sizes.size * themes.size)).toInt()
        val views =
            sizes.map { size ->
                val pictures =
                    themes.map { painter.paint(content, size.width, size.height, it, budget, backdrop) }
                view(pictures)
            }
        return when {
            views.size == 1 -> views.single()
            Build.VERSION.SDK_INT >= 31 -> RemoteViews(sizes.zip(views).toMap())
            else -> RemoteViews(views[0], views[1])
        }
    }

    private fun view(pictures: List<Bitmap>): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_weather).apply {
            val image = android.R.id.background
            if (Build.VERSION.SDK_INT >= 31 && pictures.size == 2)
                setIcon(
                    image,
                    "setImageIcon",
                    Icon.createWithBitmap(pictures[0]),
                    Icon.createWithBitmap(pictures[1]),
                )
            else setImageViewBitmap(image, pictures.single())
            setContentDescription(image, content.description)
            setOnClickPendingIntent(image, open())
        }

    private fun open(): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java)
                // Its own data URI, so it never shares extras with a notification's intent.
                .setData(Uri.parse("wx://widget"))
                .putExtra(AlertScheduler.PLACE_ID, placeId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val MAX_SIZES = 4

        /** Landscape then portrait when the launcher reports only a range. */
        internal fun sizes(options: Bundle): List<SizeF> {
            if (Build.VERSION.SDK_INT >= 31) {
                @Suppress("DEPRECATION")
                val exact =
                    options
                        .getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                        .orEmpty()
                        .filter { it.width >= 1 && it.height >= 1 }
                        .distinct()
                        .take(MAX_SIZES)
                if (exact.isNotEmpty()) return exact
            }
            fun dp(key: String, fallback: Int) =
                options.getInt(key).takeIf { it > 0 }?.toFloat() ?: fallback.toFloat()
            val minWidth = dp(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            val minHeight = dp(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            val maxWidth = dp(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth.toInt())
            val maxHeight = dp(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight.toInt())
            return listOf(SizeF(maxWidth, minHeight), SizeF(minWidth, maxHeight)).distinct()
        }
    }
}
