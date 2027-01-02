package zone.disinfo.wx

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
import zone.disinfo.wx.location.needsName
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
    /**
     * When the app was last opened. Whoever keeps a time of its own on the page reads the clock anew for each: what was drawn before the app went out of sight
     * is on the glass again at once, and a wait for the next minute may have slept with the phone.
     */
    val openedAt: Long = System.currentTimeMillis(),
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

/** Of the live rain in the bundle of a place. [Refused]: the server is in trouble, and has enough to do without another request. */
internal enum class BundledRain { There, Lacking, Refused }

/** Warnings without an expiry stay until the next successful check replaces them. */
internal fun List<OfficialAlert>.unexpired(now: Long = System.currentTimeMillis()) = filter {
    it.expiresAt == null || it.expiresAt > now
}

class WxViewModel(application: Application) : AndroidViewModel(application) {
    companion object { internal const val VISIBLE_REFRESH_MILLIS = RefreshPace.EVERY_MILLIS }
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

    private var loadJob: Job? = null

    /** What an opening asks for, and what is still owed. */
    private val openings = Openings(SystemClock::elapsedRealtime)
    private val pace = openings.pace

    /** What the last request found of the network; null until it has looked. */
    private var askedOn: NetworkAvailability? = null

    /** Asks every few seconds for the rest of a forecast that the server is still making. */
    private var buildingJob: Job? = null

    /** The phone may have slept since the lines to the server were opened. */
    private var hasOldLines = false
    private var searchJob: Job? = null
    private var generation = 0
    private var rainGeneration = 0
    private var rainJob: Job? = null
    private var chipJob: Job? = null
    private var lastChipKey: Pair<String, List<Place>>? = null
    private var lastChipCompletedAt = 0L
    private var warningJob: Job? = null
    private var placeNameJob: Job? = null
    private var prefetchJob: Job? = null
    /** Set while a place removed from the screen can still be put back there by an undo. */
    private var removedSelection: String? = null
    private var lastNetworkAvailability: NetworkAvailability? = null

    init {
        Dresses.of(application).keep(initial.holidays)
        openings.owe(state.places)
        refresh()
        refreshChipTemperatures(isStart = true)
    }

    private fun refreshChipTemperatures(force: Boolean = false, isStart: Boolean = false) {
        if (state.clearingCache) return
        val server = state.settings.serverUrl
        val places = state.places
        val chipKey = server to places
        if (!force && lastChipKey.let { it != null && it.first == server && areSamePlaces(it.second, places) }) {
            if (chipJob?.isActive == true) return
            if (System.currentTimeMillis() - lastChipCompletedAt in 0..15_000L && !openings.isOwed(places, state.place?.id)) return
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
            fun isCurrent() = state.settings.serverUrl == server && areSamePlaces(state.places, places)
            if (!isCurrent()) return@launch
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
                // One of a moment ago keeps what was said of it: it does not turn into a saved one and back with every opening.
                placeTemperatureLabels = snapshots.mapValues { (id, saved) ->
                    if (saved != null && saved.ageMillis < VISIBLE_REFRESH_MILLIS && id in state.placeTemperatureLabels) state.placeTemperatureLabels[id]
                    else saved?.forecast?.temperatureLabel(true)
                } +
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
            val asked = HashSet<String>()
            fun due() = openings.due(places.filter { it.id !in asked }, state.place?.id) { snapshots[it.id]?.ageMillis }
            // In painted mode, saved-place chips sit inside PlacesRoom rather than on the weather
            // page's top bar, so wait briefly for the active place's bundle & pack to land first.
            if (due().isNotEmpty() && state.settings.paintedMap != false) {
                // Once the city stands, only the request of the active place goes first.
                if (isStart) delay(2_500) else withTimeoutOrNull(2_500) { loadJob?.join() }
            }
            while (isCurrent()) {
                // Looked up anew for each two: somebody may have gone on to one of them, and the one that was left still owes its temperature.
                val batch = due().take(2).ifEmpty { break }
                batch.mapTo(asked) { it.id }
                val readings = coroutineScope {
                    batch
                        .map { place ->
                            async {
                                val reading =
                                    try {
                                        repository.forecast(place, pollBuilding = false).let {
                                            it.currentTemperature() to it.temperatureLabel(false)
                                        }.also { openings.told(place.id) }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        openings.failed(place.id)
                                        cached[place.id] to "saved"
                                    }
                                Triple(place.id, reading.first, reading.second)
                            }
                        }
                        .awaitAll()
                }
                if (isCurrent())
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
        if (state.selectedPlaceId == id) askForOpening() else selectPlace(id)
    }

    /**
     * Somebody has come back to the app, after a second or a night, on whatever page. Called before its first picture. All is asked for at once, however young
     * it is; what is there stays until the answer comes. The very first start asks in init, and a turn of the phone is no opening.
     */
    fun opened() {
        val away = openings.comeBack(state.places) ?: return
        if (away >= WeatherHttpClient.CONNECTION_MINUTES * 60_000) hasOldLines = true
        // What the network was when the app was left says nothing of now.
        lastNetworkAvailability = null
        state = state.copy(openedAt = System.currentTimeMillis(), airReport = state.airReport.whileItHolds())
        showWarnings(state.warnings)
        // A worker may have found another position meanwhile; the weather of the former one is not asked for first.
        adopt(store.load())
        askForOpening()
    }

    /** The app is out of sight, and not only turned: nothing goes on asking. A single request that is on its way may still end, for the widget and the next opening. */
    fun left() {
        openings.leave(isBuilding = buildingJob?.isActive == true)
        buildingJob?.cancel()
        chipJob?.cancel()
    }

    private fun askForOpening() {
        if (!openings.needsRequest(state.place?.let { Wanted(state.settings.serverUrl, it) })) {
            refreshChipTemperatures()
            return
        }
        refresh()
        refreshChipTemperatures(force = true)
    }

    fun selectPlace(id: String) {
        if (state.places.none { it.id == id }) return
        removedSelection = null
        if (state.selectedPlaceId == id && (state.forecast != null || state.loading)) return
        state = state.withoutWeather().copy(selectedPlaceId = id, error = null)
        refresh()
    }

    fun refresh() {
        pace.startAfresh()
        loadWeather(userInitiated = false)
    }

    /** Pulls and accessibility retries share the selected place's existing in-flight work. */
    fun refreshFromGesture() {
        pace.startAfresh()
        loadWeather(userInitiated = true)
    }

    private fun loadWeather(userInitiated: Boolean, isRound: Boolean = false) {
        if (state.clearingCache) return
        val place = state.place ?: run {
            generation++
            rainGeneration++
            loadJob?.cancel()
            rainJob?.cancel()
            openings.ask(null)
            state = state.copy(loading = false, refreshing = false)
            return
        }
        Cities.of(getApplication()).look(place, state.places)
        Sheets.of(getApplication()).look(place, state.places)
        val target = Wanted(state.settings.serverUrl, place)
        if (userInitiated && openings.isAsked(target) && loadJob?.isActive == true) {
            if (!state.refreshing) {
                state = state.copy(refreshing = true, refreshRevision = state.refreshRevision + 1)
            }
            return
        }
        val token = ++generation
        loadJob?.cancel()
        openings.ask(target)
        askedOn = null
        val dropsLines = hasOldLines
        hasOldLines = false
        // The rain of the former request ends here, and this one owns its own from the first moment on. It asks for it
        // only when it is known that the bundle does not bring it.
        val bundled = CompletableDeferred<BundledRain>()
        refreshRain(bundled)
        val activeRainRequest = rainJob
        val repository = WeatherRepository(getApplication(), target.server)
        val hot = repository.peekCachedForecast(place)
        // Of two of one age the one on the page stays: it may have a newer observation already.
        val retainedForecast =
            younger(
                state.forecast?.takeIf {
                    System.currentTimeMillis() - it.fetchedAt in 0..DisplayCache.MAX_AGE_MILLIS
                },
                hot?.forecast,
            )
        state =
            state.copy(
                forecast = retainedForecast,
                cached = retainedForecast != null,
                loading = true,
                refreshing = userInitiated,
                refreshRevision = state.refreshRevision + if (userInitiated) 1 else 0,
                error = null,
            )
        var isAnswered = false
        var isBusy = false
        fun publish(answer: Forecast) {
            if (token != generation) return
            isAnswered = true
            publishForecast(place.id, answer)
        }
        /** The server is still making the rest, and [job] asks for it every few seconds: only as long as somebody sees the app. */
        fun waitFor(answer: Forecast, job: Job?) {
            if (token != generation || !answer.building && !answer.dailyBuilding) return
            if (openings.waitsForRest()) buildingJob = job else job?.cancel()
        }
        fun unanswered(error: Exception) {
            if (token != generation) return
            state =
                state.copy(
                    loading = false,
                    cached = state.forecast != null,
                    error =
                        if (state.forecast != null) "Update unavailable"
                        else error.message ?: "The weather server couldn't be reached",
                )
        }
        loadJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val saved =
                        hot
                            ?: withContext(Dispatchers.IO) {
                                repository.cachedForecast(place)
                            }
                    if (token != generation) return@coroutineScope
                    val kept = younger(state.forecast, saved?.forecast)
                    if (kept !== state.forecast) state = state.copy(forecast = kept, cached = true)
                    launch {
                        val savedHistory = repository.cachedHistory(place)
                        if (token == generation && state.history == null && savedHistory != null) {
                            state = state.copy(history = savedHistory)
                        }
                    }
                    val availability =
                        withContext(Dispatchers.IO) {
                            if (dropsLines) runCatching { WeatherHttpClient.dropIdleConnections() }
                            NetworkConnectivity.status(getApplication())
                        }
                    if (token != generation) return@coroutineScope
                    askedOn = availability
                    state = state.copy(networkAvailability = availability)
                    launch { activeRainRequest?.join() }
                    if (availability == NetworkAvailability.OFFLINE) {
                        bundled.complete(BundledRain.Lacking)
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
                        } catch (unreached: WeatherUnreachableException) {
                            // The single requests would meet the same silence. All is asked for again in some seconds.
                            bundled.complete(BundledRain.Lacking)
                            if (token == generation) state = state.copy(warningsUnavailable = true)
                            unanswered(unreached)
                            return@coroutineScope
                        } catch (refused: Exception) {
                            val status = (refused as? WeatherHttpException)?.statusCode
                            if (!pace.mayAskSingly(status)) {
                                isBusy = status == RefreshPace.BUSY
                                bundled.complete(BundledRain.Refused)
                                if (token == generation) state = state.copy(warningsUnavailable = true)
                                unanswered(refused)
                                return@coroutineScope
                            }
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
                        bundled.complete(if (bundle.nowcast != null) BundledRain.There else BundledRain.Lacking)
                        val fc = bundle.forecast
                        if (fc != null) {
                            publish(fc)
                            WxWidget.update(getApplication(), place.id)
                            if (fc.building || fc.dailyBuilding) {
                                // Not begun yet, so that nothing goes out if nobody waits for it.
                                val rest = launch(start = CoroutineStart.LAZY) {
                                    try {
                                        val finished =
                                            repository.forecast(
                                                place,
                                                pollBuilding = true,
                                                onUpdate = ::publish,
                                            )
                                        if (token == generation) {
                                            publish(finished)
                                            WxWidget.update(getApplication(), place.id)
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {}
                                }
                                waitFor(fc, rest)
                                rest.start()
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
                                            onUpdate = { publish(it); waitFor(it, coroutineContext[Job]) },
                                        )
                                    if (token == generation) {
                                        publish(result)
                                        WxWidget.update(getApplication(), place.id)
                                        state = state.copy(loading = false)
                                        prefetchPlumes(target.server, result.station)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    unanswered(e)
                                }
                            }
                        }
                        return@coroutineScope
                    }
                    // Legacy fallback for custom servers without /api/place-bundle.
                    bundled.complete(BundledRain.Lacking)
                    launch {
                        try {
                            val result =
                                repository.forecast(
                                    place,
                                    onUpdate = { publish(it); waitFor(it, coroutineContext[Job]) },
                                )
                            if (token == generation) {
                                publish(result)
                                // Someone may have left the app before this arrived.
                                WxWidget.update(getApplication(), place.id)
                                state = state.copy(loading = false)
                                prefetchPlumes(target.server, result.station)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            unanswered(e)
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
                            val air = AirRepository.report(target.server, place, anew = !isRound)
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
                if (token == generation) {
                    state = state.copy(loading = false, refreshing = false, airReport = state.airReport.whileItHolds())
                    if (isAnswered) {
                        val isBack = pace.hasFailed
                        pace.answer()
                        // The others were asked in vain at the same time as this one.
                        if (isBack) askForgiven()
                    } else pace.fail(isWorthSoon = askedOn != NetworkAvailability.OFFLINE && !isBusy)
                }
            }
        }
        // However it ends, even before it began: the rain is then asked for on its own, and waits no longer.
        loadJob?.invokeOnCompletion { bundled.complete(BundledRain.Lacking) }
    }

    private fun askForgiven() {
        openings.forgive()
        if (openings.isInFront) refreshChipTemperatures(force = true)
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

    /**
     * As long as the app is in front, on any page: the weather of the place shown is asked for whenever it is due. The opening itself has asked already.
     * [RefreshPace] says when; here it is only waited for.
     */
    internal suspend fun keepWeatherNew() = coroutineScope {
        // Those of an opening stop when another place is chosen meanwhile, and are still wanted.
        if (openings.isOwed(state.places, state.place?.id)) refreshChipTemperatures()
        while (true) {
            pace.awaitDue()
            // Apart from this loop: a slow temperature of another place does not hold up the next try for this one.
            launch(start = CoroutineStart.UNDISPATCHED) { refreshVisibleWeather() }
            if (!pace.isBusy) delay(RefreshPace.SOON_MILLIS.first())
        }
    }

    /** Only called by the visible app; a manual pull can adopt this same request. */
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
            if (pace.waitMillis() == 0L || visibleWeatherRefreshDelayMillis() == 0L) {
                if (openings.isAsked(Wanted(state.settings.serverUrl, place)) && loadJob?.isActive == true) {
                    loadJob?.join()
                } else {
                    loadWeather(userInitiated = false, isRound = !pace.hasFailed)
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

    private fun publishForecast(placeId: String, answer: Forecast) {
        openings.told(placeId)
        if (state.forecast === answer && !state.cached) return
        val forecast = answer.orFuller(state.forecast)
        val isKept = forecast !== answer
        val temp = forecast.currentTemperature()
        val label = forecast.temperatureLabel(isKept && answer.observation == null)
        state =
            state.copy(
                forecast = forecast,
                // Kept because the answer is not whole yet, it goes on saying its age.
                cached = isKept,
                placeTemperatureLabels = state.placeTemperatureLabels + (placeId to label),
                placeTemperatures = state.placeTemperatures + (placeId to temp),
            )
    }

    /** Called only while the screen is started; no background connectivity polling or fetches. */
    fun onNetworkChanged(availability: NetworkAvailability) {
        val previous = lastNetworkAvailability ?: state.networkAvailability
        lastNetworkAvailability = availability
        state = state.copy(networkAvailability = availability)
        // A request that is on its way looks at the network itself, and is not sent off a second time.
        if (availability != NetworkAvailability.OFFLINE && loadJob?.isActive == true && askedOn != NetworkAvailability.OFFLINE) return
        if (RefreshPace.isWorthAsking(previous, availability, askedOn.takeIf { pace.hasFailed })) {
            refresh()
            askForgiven()
        }
    }

    /** Continues across Settings dismissal; saved places and alert choices stay intact. */
    fun clearDownloadedData() {
        if (state.clearingCache) return
        state = state.copy(clearingCache = true, cacheClearStatus = null, loading = false, refreshing = false)
        pace.hold()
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
                // Nothing is there any more, so it is due at once.
                pace.forget()
            }
        }
    }

    /** [bundled]: what became of the rain in the bundle of the place, as soon as that is known. Only where it is [BundledRain.Lacking] is it asked for. */
    internal fun refreshRain(bundled: Deferred<BundledRain>? = null): Int {
        rainJob?.cancel()
        val token = ++rainGeneration
        val place = state.place ?: return token
        val server = state.settings.serverUrl
        fun failed(isOffline: Boolean) {
            if (token != rainGeneration) return
            val kept = state.rainNowcast.whileItHolds()
            state = state.copy(rainNowcast = kept, rainStatus = rainTrouble(kept, isOffline))
        }
        rainJob = viewModelScope.launch {
            when (bundled?.await()) {
                BundledRain.There -> return@launch
                BundledRain.Refused -> {
                    failed(isOffline = false)
                    return@launch
                }
                else -> Unit
            }
            try {
                if (
                    withContext(Dispatchers.IO) {
                        NetworkConnectivity.status(getApplication()) == NetworkAvailability.OFFLINE
                    }
                ) {
                    failed(isOffline = true)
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
                failed(isOffline = false)
            }
        }
        return token
    }

    /** As long as the app is in front: the rain of the place shown, two minutes after each answer. */
    internal suspend fun keepRainNew() {
        var requested = -1
        try {
            while (true) {
                // An opening has asked with the whole bundle; a second request beside it would only cost.
                requested = if (rainJob?.isActive == true) rainGeneration else refreshRain()
                awaitRainRefresh(requested)
                delay(RainRequestCache.MIN_INTERVAL_MILLIS)
            }
        } finally {
            pauseRain(requested)
        }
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
    }

    /** The one place settings reach the screen, so its weather always follows the place shown. */
    private fun adopt(next: AppSettings) {
        val previous = state.settings
        if (next == previous) return
        val before = state.place
        val placesBefore = state.places
        state = state.copy(settings = next)
        Dresses.of(getApplication()).keep(next.holidays)
        val after = state.place
        if (next.places != previous.places) {
            Cities.of(getApplication()).look(after, state.places)
            Sheets.of(getApplication()).look(after, state.places)
        }
        state = state.copy(selectedPlaceId = after?.id.orEmpty())
        val serverChanged = next.serverUrl != previous.serverUrl
        if (serverChanged || !areSamePlaces(placesBefore, state.places)) refreshChipTemperatures()
        if (serverChanged) {
            searchJob?.cancel()
            state =
                state.copy(searching = false, searchResults = emptyList(), searchError = null)
        }
        val moved =
            before?.id != after?.id || before != null && after != null && !isSamePlace(before, after)
        // A fix a few metres on keeps its weather, and the request that is on its way for it; the next one goes out with the new point.
        if (serverChanged || moved) {
            state = state.withoutWeather()
            refresh()
        }
        val fix = next.currentPlace
        if (fix != null && fix.updatedAt != previous.currentPlace?.updatedAt && needsName(fix, namedAt)) nameCurrentPlace()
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
        else if (generation == requests && !state.loading) refresh()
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

    /** Where the current position was when the server last gave its name. */
    private var namedAt: Place? = null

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
                    namedAt = place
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
