package zone.disinfo.wx

import android.app.Application
import androidx.core.content.res.ResourcesCompat
import androidx.work.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import zone.disinfo.wx.alerts.AlertScheduler
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.press.AssetStock
import zone.disinfo.wx.data.DisplayCache
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.data.WeatherRepository
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.map.MapLibrary
import zone.disinfo.wx.map.land.LandStyle
import zone.disinfo.wx.map.screen.MapOfferWarmCache
import zone.disinfo.wx.sheet.Sheets
import zone.disinfo.wx.sheet.press.SheetGrain
import zone.disinfo.wx.ui.city.Numeral
import zone.disinfo.wx.ui.city.PaperFibres
import zone.disinfo.wx.ui.city.SeenPictures
import zone.disinfo.wx.ui.city.pageStory

class WxApplication : Application(), Configuration.Provider {
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        WxDiag.install(this)
        DisplayCache.initialize(this)
        val app = this
        val density = resources.displayMetrics.density
        // Stage 1 (immediate, off-Main): only assets needed to render frame 1 cleanly.
        warmupScope.launch {
            launch { runCatching { PaperFibres.load(app, density) } }
            launch { runCatching { Numeral.of(app) } }
            launch { runCatching { ResourcesCompat.getFont(app, R.font.texturina) } }
            val settings = runCatching { SettingsStore(app).load() }.getOrNull()
            if (settings != null) {
                val active = settings.currentPlace?.takeIf { settings.locationEnabled }
                    ?: settings.places.firstOrNull()
                if (active != null) {
                    launch {
                        val repo = WeatherRepository(app, settings.serverUrl)
                        val cached = runCatching { repo.cachedForecast(active) }.getOrNull()
                        val sky = runCatching {
                            pageStory(
                                active,
                                cached?.forecast,
                                null,
                                emptyList(),
                                settings.displayUnits,
                                System.currentTimeMillis(),
                            ).sky
                        }.getOrNull()
                        if (sky != null) runCatching { SeenPictures.of(app).preload(active, sky) }
                    }
                }
            }

            // Stage 2 (post-frame): keep SQLite/WorkManager/disk grain/Radar warmup off the critical first-frame window.
            delay(450)
            launch { runCatching { WeatherRepository.startCacheMigration(app) } }
            launch { runCatching { AlertScheduler.sync(app) } }
            launch { runCatching { AssetStock(app).prepare() } }
            launch { runCatching { SheetGrain.prepare(app) } }
            launch { runCatching { LandStyle.read(app) } }
            // Only the library: the map sets up its store itself, on the main thread, when it opens.
            launch { runCatching { MapLibrary.load() } }
            if (settings != null) {
                val active = settings.currentPlace?.takeIf { settings.locationEnabled }
                    ?: settings.places.firstOrNull()
                val allPlaces = listOfNotNull(settings.currentPlace?.takeIf { settings.locationEnabled }) + settings.places
                launch { runCatching { Cities.of(app).look(active, allPlaces) } }
                launch { runCatching { Sheets.of(app).look(active, allPlaces) } }
                if (active != null) {
                    val repo = WeatherRepository(app, settings.serverUrl)
                    launch { runCatching { repo.cachedHistory(active) } }
                    launch { runCatching { MapOfferWarmCache.warm(settings.serverUrl, active.lat, active.lon) } }
                }
            }
        }
    }
}
