package zone.disinfo.wx

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import zone.disinfo.wx.alerts.AlertScheduler
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.data.*
import zone.disinfo.wx.dress.Dresses
import zone.disinfo.wx.location.UNNAMED_CURRENT_PLACE
import zone.disinfo.wx.location.currentPlace
import zone.disinfo.wx.location.isSamePlace
import zone.disinfo.wx.sheet.Sheets
import zone.disinfo.wx.ui.city.SeenPictures
import zone.disinfo.wx.widget.WxWidget

/** Screen state is immutable; a cancelled request can never repaint a newer place. */
data class WxState(
    val settings: AppSettings,
    val selectedPlaceId: String,
    val forecast: Forecast? = null,
    val history: WeatherHistory? = null,
    val warnings: List<OfficialAlert> = emptyList(),
    val rainNowcast: RainNowcast? = null,
    val rainStatus: String? = null,
    val airReport: AirReport? = null,
    val precipTypes: List<PrecipTypeHour> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val refreshRevision: Int = 0,
    val cached: Boolean = false,
    val error: String? = null,
    val searching: Boolean = false,
    val searchResults: List<Place> = emptyList(),
    val searchError: String? = null,
    val locating: Boolean = false,
    /** Kept apart from [error] so every screen with a location control can explain a failure. */
    val locationError: String? = null,
    /** Android will not show the permission dialog again; only its settings page can grant it. */
    val locationNeedsSettings: Boolean = false,
    /** The last warnings request failed, so an empty list is not an all-clear. */
    val warningsUnavailable: Boolean = false,
    val permissionRevision: Int = 0,
    val notificationNavigation: Int = 0,
    val placeTemperatures: Map<String, Double?> = emptyMap(),
    val placeTemperatureLabels: Map<String, String?> = emptyMap(),
    val networkAvailability: NetworkAvailability = NetworkAvailability.UNKNOWN,
    val clearingCache: Boolean = false,
    val cacheClearStatus: String? = null,
) {
    val places: List<Place> =
        listOfNotNull(settings.currentPlace?.takeIf { settings.locationEnabled }) + settings.places

    val place: Place? = places.firstOrNull { it.id == selectedPlaceId } ?: places.firstOrNull()

    /** For a move to somewhere else: none of the old place's weather may appear under the new name. */
    internal fun withoutWeather() =
        copy(
            forecast = null,
            history = null,
            warnings = emptyList(),
            warningsUnavailable = false,
            rainNowcast = null,
            rainStatus = null,
            airReport = null,
            precipTypes = emptyList(),
        )
}

/** Warnings without an expiry stay until the next successful check replaces them. */
internal fun List<OfficialAlert>.unexpired(now: Long = System.currentTimeMillis()) = filter {
    it.expiresAt == null || it.expiresAt > now
}

class WxViewModel(application: Application) : AndroidViewModel(application) {
    companion object { internal const val VISIBLE_REFRESH_MILLIS = 5 * 60_000L }
    private val store = SettingsStore(application)
    private val initial = store.load()
    var state by
        mutableStateOf(
            WxState(
                initial,
                initial.currentPlace?.takeIf { initial.locationEnabled }?.id
                    ?: initial.places.firstOrNull()?.id.orEmpty(),
            )
        )
        private set

    private data class LoadTarget(val server: String, val id: String, val lat: Double, val lon: Double)

    private var loadJob: Job? = null
    private var loadTarget: LoadTarget? = null
    private var searchJob: Job? = null
    private var generation = 0
    private var rainGeneration = 0
    private var rainJob: Job? = null
    private var chipJob: Job? = null
    private var lastChipKey: Pair<String, List<String>>? = null
    private var lastChipCompletedAt = 0L
    private var warningJob: Job? = null
    private var placeNameJob: Job? = null
    private var prefetchJob: Job? = null
    /** Set while a place removed from the screen can still be put back there by an undo. */
    private var removedSelection: String? = null
    private var lastNetworkAvailability: NetworkAvailability? = null

    init {
        Dresses.of(application).keep(initial.holidays)
        refresh()
        refreshChipTemperatures()
    }

    private fun refreshChipTemperatures(force: Boolean = false) {
        if (state.clearingCache) return
        val server = state.settings.serverUrl
        val places = state.places
        val chipKey = server to places.map { "${it.id}:${it.lat}:${it.lon}" }
        if (!force && chipKey == lastChipKey) {
            if (chipJob?.isActive == true) return
            if (System.currentTimeMillis() - lastChipCompletedAt in 0..15_000L) return
        }
        chipJob?.cancel()
        lastChipKey = chipKey
        val selectedId = state.place?.id
        val repository = WeatherRepository(getApplication(), server)
        chipJob = viewModelScope.launch {
            // A stored forecast includes the complete hourly/daily JSON document. Never decode
            // each saved location on the main thread while first paint or navigation is pending.
            val snapshots =
                withContext(Dispatchers.IO) {
                    places.associate { place -> place.id to repository.cachedForecast(place) }
                }
            val cached = snapshots.mapValues { (_, snapshot) ->
                snapshot?.forecast?.let { it.currentTemperature() }
            }
            if (state.settings.serverUrl != server || state.places != places) return@launch
            val activeTemperature =
                state.forecast
                    ?.takeIf { state.place?.id == selectedId }
                    ?.let {
                        mapOf(
                            selectedId.orEmpty() to
                                (it.currentTemperature())
                        )
                    }
                    .orEmpty()
            state = state.copy(
                placeTemperatures = cached + activeTemperature,
                placeTemperatureLabels = snapshots.mapValues { it.value?.forecast?.temperatureLabel(true) } +
                    activeTemperature.keys.associateWith { state.forecast?.temperatureLabel(state.cached) },
            )
            if (
                withContext(Dispatchers.IO) {
                    NetworkConnectivity.status(getApplication()) == NetworkAvailability.OFFLINE
                }
            )
                return@launch
            // The selected location is already being fetched by refresh(). Its updates feed
            // the chip as well, avoiding a duplicate forecast request at every app launch.
            // Reordering or renaming places should not refetch every fresh chip forecast.
            val needsRefresh = places.filter { place ->
                place.id != selectedId &&
                    (snapshots[place.id]?.ageMillis ?: Long.MAX_VALUE) >= 5 * 60_000
            }
            // In painted mode, saved-place chips sit inside PlacesRoom rather than on the weather
            // page's top bar, so wait briefly for the active place's bundle & pack to land first.
            if (needsRefresh.isNotEmpty() && state.settings.paintedMap != false) delay(2_500)
            for (batch in needsRefresh.chunked(2)) {
                val readings = coroutineScope {
                    batch
                        .map { place ->
                            async {
                                val reading =
                                    try {
                                        repository.forecast(place, pollBuilding = false).let {
                                            it.currentTemperature() to it.temperatureLabel(false)
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        cached[place.id] to "saved"
                                    }
                                Triple(place.id, reading.first, reading.second)
                            }
                        }
                        .awaitAll()
                }
                if (state.settings.serverUrl == server && state.places == places)
                    state = state.copy(
                        placeTemperatures = state.placeTemperatures + readings.associate { it.first to it.second },
                        placeTemperatureLabels = state.placeTemperatureLabels + readings.associate { it.first to it.third },
                    )
            }
            if (lastChipKey == chipKey) lastChipCompletedAt = System.currentTimeMillis()
        }
    }

    fun openNotification(id: String) {
        state = state.copy(notificationNavigation = state.notificationNavigation + 1)
        if (state.selectedPlaceId == id) refresh() else selectPlace(id)
    }

    fun selectPlace(id: String) {
        if (state.places.none { it.id == id }) return
        removedSelection = null
        if (state.selectedPlaceId == id && (state.forecast != null || state.loading)) return
        state = state.withoutWeather().copy(selectedPlaceId = id, error = null)
        refresh()
    }

    fun refresh() = loadWeather(userInitiated = false)

    /** Pulls and accessibility retries share the selected place's existing in-flight work. */
    fun refreshFromGesture() = loadWeather(userInitiated = true)

    private fun loadWeather(userInitiated: Boolean) {
        if (state.clearingCache) return
        val place = state.place ?: run {
            generation++
            rainGeneration++
            loadJob?.cancel()
            rainJob?.cancel()
            loadTarget = null
            state = state.copy(loading = false, refreshing = false)
            return
        }
        Cities.of(getApplication()).look(place, state.places)
        Sheets.of(getApplication()).look(place, state.places)
        val target = LoadTarget(state.settings.serverUrl, place.id, place.lat, place.lon)
        if (userInitiated && loadTarget == target && loadJob?.isActive == true) {
            if (!state.refreshing) {
                state = state.copy(refreshing = true, refreshRevision = state.refreshRevision + 1)
            }
            return
        }
        val token = ++generation
        loadJob?.cancel()
        loadTarget = target
        // The rain of the former request ends here, and this one owns its own from the first moment on. It asks for it
        // only when it is known that the bundle does not bring it.
        val bundled = CompletableDeferred<Boolean>()
        refreshRain(bundled)
        val activeRainRequest = rainJob
        val repository = WeatherRepository(getApplication(), target.server)
        val hot = repository.peekCachedForecast(place)
        val retainedForecast =
            hot?.forecast
                ?: state.forecast?.takeIf {
                    System.currentTimeMillis() - it.fetchedAt in 0..DisplayCache.MAX_AGE_MILLIS
                }
        state =
            state.copy(
                forecast = retainedForecast,
                cached = hot != null || retainedForecast != null && state.cached,
                loading = true,
                refreshing = userInitiated,
                refreshRevision = state.refreshRevision + if (userInitiated) 1 else 0,
                error = null,
            )
        loadJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val cached =
                        hot
                            ?: withContext(Dispatchers.IO) {
                                repository.cachedForecast(place)
                            }
                    if (token != generation) return@coroutineScope
                    if (cached != null) {
                        state = state.copy(forecast = cached.forecast, cached = true)
                    }
                    launch {
                        val savedHistory = repository.cachedHistory(place)
                        if (token == generation && state.history == null && savedHistory != null) {
                            state = state.copy(history = savedHistory)
                        }
                    }
                    val availability =
                        withContext(Dispatchers.IO) {
                            NetworkConnectivity.status(getApplication())
                        }
                    if (token != generation) return@coroutineScope
                    state = state.copy(networkAvailability = availability)
                    launch { activeRainRequest?.join() }
                    if (availability == NetworkAvailability.OFFLINE) {
                        bundled.complete(false)
                        state =
                            state.copy(
                                loading = false,
                                cached = state.forecast != null,
                                warningsUnavailable = true,
                                error =
                                    if (state.forecast == null) "Offline · no saved forecast"
                                    else "Offline",
                            )
                        return@coroutineScope
                    }
                    // Single-shot gzipped HTTP/2 bundle (forecast + history + alerts + nowcast + air).
                    // Falls back automatically to legacy individual requests on 404 / older servers.
                    val bundle =
                        try {
                            repository.placeBundle(place)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    if (token != generation) return@coroutineScope
                    if (bundle != null) {
                        bundle.history?.let { state = state.copy(history = it) }
                        bundle.air?.let { state = state.copy(airReport = it) }
                        if (!bundle.alertsUnavailable && bundle.alerts != null) {
                            state = state.copy(warningsUnavailable = false)
                            showWarnings(bundle.alerts)
                        } else {
                            state = state.copy(warningsUnavailable = true)
                        }
                        if (bundle.nowcast != null) state = state.copy(rainNowcast = bundle.nowcast, rainStatus = null)
                        bundled.complete(bundle.nowcast != null)
                        val fc = bundle.forecast
                        if (fc != null) {
                            publishForecast(place.id, fc)
                            WxWidget.update(getApplication(), place.id)
                            if (fc.building || fc.dailyBuilding) {
                                launch {
                                    try {
                                        val finished =
                                            repository.forecast(
                                                place,
                                                pollBuilding = true,
                                                onUpdate = { partial ->
                                                    if (token == generation) publishForecast(place.id, partial)
                                                },
                                            )
                                        if (token == generation) {
                                            publishForecast(place.id, finished)
                                            WxWidget.update(getApplication(), place.id)
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {}
                                }
                            } else {
                                state = state.copy(loading = false)
                            }
                            prefetchPlumes(target.server, fc.station)
                        } else {
                            // Bundle succeeded but forecast section was null: fetch forecast directly.
                            launch {
                                try {
                                    val result =
                                        repository.forecast(
                                            place,
                                            onUpdate = { partial ->
                                                if (token == generation) publishForecast(place.id, partial)
                                            },
                                        )
                                    if (token == generation) {
                                        publishForecast(place.id, result)
                                        WxWidget.update(getApplication(), place.id)
                                        state = state.copy(loading = false)
                                        prefetchPlumes(target.server, result.station)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    if (token == generation)
                                        state =
                                            state.copy(
                                                loading = false,
                                                cached = state.forecast != null,
                                                error =
                                                    if (state.forecast != null) "Update unavailable"
                                                    else e.message ?: "The weather server couldn't be reached",
                                            )
                                }
                            }
                        }
                        return@coroutineScope
                    }
                    // Legacy fallback for custom servers without /api/place-bundle.
                    bundled.complete(false)
                    launch {
                        try {
                            val result =
                                repository.forecast(
                                    place,
                                    onUpdate = { partial ->
                                        if (token == generation) publishForecast(place.id, partial)
                                    },
                                )
                            if (token == generation) {
                                publishForecast(place.id, result)
                                // Someone may have left the app before this arrived.
                                WxWidget.update(getApplication(), place.id)
                                state = state.copy(loading = false)
                                prefetchPlumes(target.server, result.station)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (token == generation)
                                state =
                                    state.copy(
                                        loading = false,
                                        cached = state.forecast != null,
                                        error =
                                            if (state.forecast != null) "Update unavailable"
                                            else e.message ?: "The weather server couldn't be reached",
                                    )
                        }
                    }
                    launch {
                        try {
                            val history = repository.history(place)
                            if (token == generation) state = state.copy(history = history)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            /* Historical observations are optional. */
                        }
                    }
                    launch {
                        try {
                            val warnings = repository.officialAlerts(place)
                            if (token == generation) {
                                state = state.copy(warningsUnavailable = false)
                                showWarnings(warnings)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Never leave an empty list to pass for an all-clear.
                            if (token == generation) state = state.copy(warningsUnavailable = true)
                        }
                    }
                    launch {
                        try {
                            val air = AirRepository.report(target.server, place)
                            if (token == generation && air != null) state = state.copy(airReport = air)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            /* Air quality and pollen are optional. */
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (token == generation) {
                    state = state.copy(
                        cached = state.forecast != null,
                        error = if (state.forecast == null) "Weather unavailable" else "Update unavailable",
                    )
                }
            } finally {
                // Superseded place/server requests must never finish a newer refresh indicator.
                if (token == generation) state = state.copy(loading = false, refreshing = false)
            }
        }
        // However it ends, even before it began: the rain is then asked for on its own, and waits no longer.
        loadJob?.invokeOnCompletion { bundled.complete(false) }
    }

    /** Quietly prefetches the active place's REFS ensemble run after first paint so Plumes opens instantly. */
    private fun prefetchPlumes(server: String, station: ForecastStation?) {
        val id = station?.id?.takeIf { (station.km ?: Double.POSITIVE_INFINITY) <= 40.0 } ?: return
        val cycle = EnsembleCycle.latest()
        EnsembleRepository.peekPrecipitationTypes(server, id, cycle)?.let { cached ->
            if (state.precipTypes != cached) state = state.copy(precipTypes = cached)
        }
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(1_500)
            if (state.settings.serverUrl != server || state.clearingCache) return@launch
            try {
                EnsembleRepository.fetchAllRefs(server, id, cycle)
                val types = EnsembleRepository.peekPrecipitationTypes(server, id, cycle)
                if (types != null && state.settings.serverUrl == server && state.forecast?.station?.id == id) {
                    withContext(Dispatchers.Main.immediate) {
                        if (state.settings.serverUrl == server && state.forecast?.station?.id == id) {
                            state = state.copy(precipTypes = types)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        }
    }

    /** Each warning leaves the screen when it expires, whether or not a request succeeds again. */
    private fun showWarnings(warnings: List<OfficialAlert>) {
        val now = System.currentTimeMillis()
        val current = warnings.unexpired(now)
        state = state.copy(warnings = current)
        warningJob?.cancel()
        val next = current.mapNotNull { it.expiresAt }.minOrNull() ?: return
        warningJob = viewModelScope.launch {
            delay(next - now)
            showWarnings(state.warnings)
        }
    }

    /** Only called by the visible Weather page; a manual pull can adopt this same request. */
    internal suspend fun refreshVisibleWeather() {
        if (state.clearingCache) return
        val place = state.place ?: return
        var ownedJob: Job? = null
        var ownedChips: Job? = null
        try {
            // Re-age and refresh unselected readings too: their source/cache labels must not
            // remain frozen while the selected place receives visible-screen updates.
            refreshChipTemperatures()
            ownedChips = chipJob
            if (visibleWeatherRefreshDelayMillis() == 0L) {
                val target = LoadTarget(state.settings.serverUrl, place.id, place.lat, place.lon)
                if (loadTarget == target && loadJob?.isActive == true) {
                    loadJob?.join()
                } else {
                    loadWeather(userInitiated = false)
                    ownedJob = loadJob
                    ownedJob?.join()
                }
            }
            ownedChips?.join()
        } finally {
            // A later manual pull or replacement request owns its own lifetime. The chip
            // batch belongs to this visible pass and stops when its screen is no longer active.
            if (!currentCoroutineContext().isActive) {
                if (ownedJob != null && loadJob === ownedJob && !state.refreshing) ownedJob.cancel()
                if (ownedChips != null && chipJob === ownedChips) ownedChips.cancel()
            }
        }
    }

    internal fun visibleWeatherRefreshDelayMillis(): Long {
        if (state.loading) return VISIBLE_REFRESH_MILLIS
        val fetchedAt = state.forecast?.fetchedAt ?: return 0
        val age = (System.currentTimeMillis() - fetchedAt).coerceAtLeast(0)
        return (VISIBLE_REFRESH_MILLIS - age).coerceAtLeast(0)
    }

    private fun publishForecast(placeId: String, forecast: Forecast) {
        if (state.forecast === forecast && !state.cached) return
        val temp = forecast.currentTemperature()
        val label = forecast.temperatureLabel(false)
        state =
            state.copy(
                forecast = forecast,
                cached = false,
                placeTemperatureLabels = state.placeTemperatureLabels + (placeId to label),
                placeTemperatures = state.placeTemperatures + (placeId to temp),
            )
    }

    /** Called only while the screen is started; no background connectivity polling or fetches. */
    fun onNetworkChanged(availability: NetworkAvailability) {
        val previous = lastNetworkAvailability ?: state.networkAvailability
        lastNetworkAvailability = availability
        state = state.copy(networkAvailability = availability)
        if (previous == availability) return
        if (
            availability == NetworkAvailability.OFFLINE || previous == NetworkAvailability.OFFLINE
        ) {
            refresh()
            refreshChipTemperatures(force = true)
        }
    }

    /** Continues across Settings dismissal; saved places and alert choices stay intact. */
    fun clearDownloadedData() {
        if (state.clearingCache) return
        state = state.copy(clearingCache = true, cacheClearStatus = null, loading = false, refreshing = false)
        viewModelScope.launch {
            try {
                generation++
                rainGeneration++
                loadJob?.cancelAndJoin()
                chipJob?.cancelAndJoin()
                rainJob?.cancelAndJoin()
                DisplayCache.clear()
                Cities.of(getApplication()).clear()
                Sheets.of(getApplication()).clear()
                Dresses.of(getApplication()).clear()
                withContext(Dispatchers.IO) { SeenPictures.of(getApplication()).clear() }
                WeatherRepository.clearMemoryCache()
                EnsembleRepository.clearMemoryCache()
                AirRepository.clearMemoryCache()
                lastChipKey = null
                lastChipCompletedAt = 0L
                withContext(Dispatchers.IO) {
                    check(
                        getApplication<Application>()
                            .getSharedPreferences("wx_forecasts_v1", 0)
                            .edit()
                            .clear()
                            .commit()
                    ) {
                        "Couldn't clear saved forecasts"
                    }
                }
                val mapsCleared =
                    withTimeoutOrNull(10_000) {
                        clearRadarMapCache(getApplication())
                    } == true
                state =
                    state.withoutWeather().copy(
                        cached = false,
                        loading = false,
                        refreshing = false,
                        placeTemperatures = emptyMap(),
                        placeTemperatureLabels = emptyMap(),
                        error = "No saved forecast",
                    )
                check(mapsCleared) { "Weather cleared; map cache couldn't be cleared" }
                state = state.copy(cacheClearStatus = "Downloaded data cleared")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                state =
                    state.copy(cacheClearStatus = error.message ?: "Couldn't clear downloaded data")
            } finally {
                state = state.copy(clearingCache = false)
            }
        }
    }

    /** [bundled]: whether the rain came with the whole bundle of the place, as soon as that is known; then nobody asks for it again. */
    fun refreshRain(bundled: Deferred<Boolean>? = null): Int {
        rainJob?.cancel()
        val token = ++rainGeneration
        val place = state.place ?: return token
        val server = state.settings.serverUrl
        rainJob = viewModelScope.launch {
            if (bundled?.await() == true) return@launch
            try {
                if (
                    withContext(Dispatchers.IO) {
                        NetworkConnectivity.status(getApplication()) == NetworkAvailability.OFFLINE
                    }
                ) {
                    if (token == rainGeneration)
                        state =
                            state.copy(
                                rainNowcast = null,
                                rainStatus = "Live precipitation unavailable",
                            )
                    return@launch
                }
                val result = RainNowcastRepository(server).fetch(place)
                if (
                    token == rainGeneration &&
                        state.place?.id == place.id &&
                        state.settings.serverUrl == server
                ) {
                    state = state.copy(rainNowcast = result, rainStatus = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (token == rainGeneration)
                    state =
                        state.copy(
                            rainNowcast = null,
                            rainStatus =
                                "Live rain temporarily unavailable; showing model guidance",
                        )
            }
        }
        return token
    }

    /** Start the next visible-screen cooldown after this fetch has completed, not at dispatch. */
    suspend fun awaitRainRefresh(expectedGeneration: Int) {
        if (expectedGeneration == rainGeneration) rainJob?.join()
    }

    fun pauseRain(expectedGeneration: Int) {
        if (expectedGeneration != rainGeneration) return
        rainJob?.cancel()
        rainGeneration++
    }

    fun search(query: String) {
        searchJob?.cancel()
        if (query.trim().length < 2) {
            state = state.copy(searchResults = emptyList(), searching = false, searchError = null)
            return
        }
        state = state.copy(searching = true, searchError = null, searchResults = emptyList())
        val repository = WeatherRepository(getApplication(), state.settings.serverUrl)
        searchJob = viewModelScope.launch {
            delay(200)
            try {
                state =
                    state.copy(searchResults = repository.search(query.trim()), searching = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state =
                    state.copy(searching = false, searchError = e.message ?: "Search unavailable")
            }
        }
    }

    fun addPlace(place: Place) {
        val existing =
            state.settings.places.firstOrNull {
                kotlin.math.abs(it.lat - place.lat) < 0.001 &&
                    kotlin.math.abs(it.lon - place.lon) < 0.001
            }
        val saved = existing ?: place.copy(id = UUID.randomUUID().toString(), isCurrent = false)
        if (existing == null)
            updateSettings(state.settings.copy(places = state.settings.places + saved))
        selectPlace(saved.id)
    }

    fun removePlace(id: String) {
        val settings = state.settings
        val wasSelected = state.selectedPlaceId == id
        updateSettings(
            settings.copy(
                places = settings.places.filterNot { it.id == id },
                alerts =
                    settings.alerts.copy(enabledPlaceIds = settings.alerts.enabledPlaceIds - id),
            )
        )
        removedSelection = id.takeIf { wasSelected }
    }

    /** Undoes [removePlace]; [alertsEnabled] is the choice the place had before it was removed. */
    fun restorePlace(place: Place, index: Int, alertsEnabled: Boolean) {
        val settings = state.settings
        if (settings.places.any { it.id == place.id }) return
        val alerts = settings.alerts
        updateSettings(
            settings.copy(
                places =
                    settings.places.toMutableList().apply { add(index.coerceIn(0, size), place) },
                alerts =
                    if (alertsEnabled)
                        alerts.copy(enabledPlaceIds = alerts.enabledPlaceIds + place.id)
                    else alerts,
            )
        )
        if (removedSelection == place.id) selectPlace(place.id)
    }

    fun updateSettings(settings: AppSettings) {
        val saved =
            try {
                store.update { stored -> settings.keepingNewerFix(stored.currentPlace) }
            } catch (error: IllegalArgumentException) {
                state = state.copy(error = error.message ?: "These settings couldn't be saved")
                return
            }
        adopt(saved)
        AlertScheduler.sync(getApplication())
    }

    /** Reconcile choices and location fixes made while Android Settings or a worker was active. */
    fun reloadSettings() {
        state = state.copy(permissionRevision = state.permissionRevision + 1)
        showWarnings(state.warnings)
        adopt(store.load())
        if (state.settings.currentPlace?.name == UNNAMED_CURRENT_PLACE &&
            placeNameJob?.isActive != true) nameCurrentPlace()
        val stale =
            state.forecast?.let { System.currentTimeMillis() - it.fetchedAt > 5 * 60_000L } == true
        if (stale && !state.loading) refresh()
    }

    /** The one place settings reach the screen, so its weather always follows the place shown. */
    private fun adopt(next: AppSettings) {
        val previous = state.settings
        if (next == previous) return
        val before = state.place
        state = state.copy(settings = next)
        Dresses.of(getApplication()).keep(next.holidays)
        val after = state.place
        if (next.places != previous.places) {
            Cities.of(getApplication()).look(after, state.places)
            Sheets.of(getApplication()).look(after, state.places)
        }
        state = state.copy(selectedPlaceId = after?.id.orEmpty())
        val serverChanged = next.serverUrl != previous.serverUrl
        if (
            serverChanged ||
                next.places != previous.places ||
                next.currentPlace != previous.currentPlace ||
                next.locationEnabled != previous.locationEnabled
        )
            refreshChipTemperatures()
        if (serverChanged) {
            searchJob?.cancel()
            state =
                state.copy(searching = false, searchResults = emptyList(), searchError = null)
        }
        val moved =
            before?.id != after?.id || before != null && after != null && !isSamePlace(before, after)
        if (serverChanged || moved) state = state.withoutWeather()
        if (serverChanged || moved || before?.lat != after?.lat || before?.lon != after?.lon)
            refresh()
        val fix = next.currentPlace
        if (fix != null && fix.updatedAt != previous.currentPlace?.updatedAt) nameCurrentPlace()
    }

    fun setLocating(active: Boolean) {
        state =
            if (active)
                state.copy(locating = true, locationError = null, locationNeedsSettings = false)
            else state.copy(locating = false)
    }

    fun reportLocationError(message: String, needsSettings: Boolean = false) {
        state =
            state.copy(
                locating = false,
                locationError = message,
                locationNeedsSettings = needsSettings,
            )
    }

    /** A position the person asked for with a location button; it also becomes the place shown. */
    fun locationReceived(lat: Double, lon: Double, measuredAt: Long) {
        // Location may have been switched off while this fix was on its way.
        if (!state.locating) return
        val requests = generation
        saveFix(lat, lon, measuredAt)
        state = state.copy(locating = false)
        if (state.selectedPlaceId != "here") selectPlace("here")
        else if (generation == requests) refresh()
    }

    /** A position found quietly on return to the app. The place being read stays selected. */
    fun locationRefreshed(lat: Double, lon: Double, measuredAt: Long) {
        if (!state.settings.locationEnabled) return
        saveFix(lat, lon, measuredAt)
        // A missing permission is still missing; an earlier failed search is no longer true.
        if (!state.locationNeedsSettings) state = state.copy(locationError = null)
    }

    private fun saveFix(lat: Double, lon: Double, measuredAt: Long) {
        val fix = currentPlace(lat, lon, measuredAt, state.settings.currentPlace)
        updateSettings(state.settings.copy(locationEnabled = true, currentPlace = fix))
    }

    private fun nameCurrentPlace() {
        val place = state.settings.currentPlace?.takeIf { state.settings.locationEnabled } ?: return
        val server = state.settings.serverUrl
        placeNameJob?.cancel()
        placeNameJob = viewModelScope.launch {
            try {
                val name =
                    WeatherRepository(getApplication(), server)
                        .reverseGeocode(place.lat, place.lon)
                val latest = state.settings.currentPlace
                if (
                    !name.isNullOrBlank() &&
                        server == state.settings.serverUrl &&
                        latest?.updatedAt == place.updatedAt
                ) {
                    updateSettings(state.settings.copy(currentPlace = latest.copy(name = name)))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        }
    }

    fun disableLocation() {
        updateSettings(
            state.settings.copy(
                locationEnabled = false,
                backgroundLocationEnabled = false,
                currentPlace = null,
                alerts = state.settings.alerts.copy(currentLocationEnabled = false),
            )
        )
        state =
            state.copy(locating = false, locationError = null, locationNeedsSettings = false)
    }
}
