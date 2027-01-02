package zone.disinfo.wx.alerts

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainNotification
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.RainNowcastRepository
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.data.WeatherHttpException
import zone.disinfo.wx.data.WeatherRepository
import zone.disinfo.wx.data.normalizeServerUrl
import zone.disinfo.wx.location.BackgroundLocation
import zone.disinfo.wx.location.LocationAccess

/** Shared fetch, freshness, opt-out checks, durable dedupe and notification publication. */
internal class WeatherAlertEngine(
    context: Context,
    private val stopped: () -> Boolean = { false },
) {
    private val applicationContext = context.applicationContext
    private val isStopped: Boolean
        get() = stopped()

    suspend fun check(precipitationOnly: Boolean = false): AlertCheckResult =
        withContext(Dispatchers.IO) {
            // WorkManager and the user-started watch must never race durable notification records.
            executionMutex.withLock {
                withTimeoutOrNull(if (precipitationOnly) 90_000L else 8 * 60_000L) {
                    checkWeather(precipitationOnly)
                }
                    ?: AlertCheckResult(
                        failures = 1,
                        summary = "Weather check timed out; will try again",
                    )
            }
        }

    private suspend fun checkWeather(precipitationOnly: Boolean): AlertCheckResult {
        val store = SettingsStore(applicationContext)
        val status = AlertStatusStore(applicationContext)
        var initial = store.load()
        val now = System.currentTimeMillis()
        if (!AlertScheduler.isOptedIn(initial)) {
            status.save("Alerts are off", now)
            return AlertCheckResult(summary = status.summary())
        }
        if (!AlertScheduler.notificationPermissionGranted(applicationContext)) {
            status.save("Notifications are blocked in Android settings", now)
            return AlertCheckResult(summary = status.summary())
        }
        val quiet = AlertRules.quietNow(initial.alerts, now)
        if (quiet && (precipitationOnly || AlertType.OFFICIAL !in initial.alerts.types)) {
            status.save("Paused during quiet hours", now)
            return AlertCheckResult(summary = status.summary())
        }
        // Rain watch is a data-sync service, not a new location-tracking service.
        // It uses the existing permitted stored fix; ordinary scheduled checks retain
        // their established bounded background-location acquisition policy.
        val resolution =
            if (precipitationOnly) BackgroundLocation.Resolution(initial)
            else BackgroundLocation.resolve(applicationContext, store, initial)
        initial = resolution.settings
        val locationAllowed = AlertScheduler.locationPermissionGranted(applicationContext)
        val eligible = eligibleTargets(applicationContext, initial, System.currentTimeMillis())
        val here = eligible.firstOrNull { it.isCurrent }
        // Standing at a saved place, one alert says it all.
        val twin = AlertRules.savedTwin(eligible)
        val targets = if (twin == null) eligible else eligible.filterNot { it.isCurrent }
        if (targets.isEmpty()) {
            status.save(
                resolution.skipReason
                    ?: if (initial.alerts.currentLocationEnabled) {
                        if (!locationAllowed)
                            "Current-location alerts need foreground location permission"
                        else "Open the app to refresh your current location (valid for 6 hours)"
                    } else "No enabled saved places",
                now,
            )
            return AlertCheckResult(summary = status.summary())
        }
        val server = runCatching { normalizeServerUrl(initial.serverUrl) }.getOrNull()
        if (server == null) {
            status.save("Check the weather server URL", now)
            return AlertCheckResult(summary = status.summary())
        }
        val repository = WeatherRepository(applicationContext, server)
        val radarRepository = RainNowcastRepository(server)
        val ledger = AlertLedger(applicationContext)
        var records = ledger.read(now)
        ledger.write(records, now) // Bound persisted storage even when this pass sends nothing.
        var sent = 0
        var failures = 0
        var stale = 0
        var evaluated = 0
        val dryScans = mutableListOf<Long>()
        val radarCovered = mutableListOf<Place>()
        val radarMissing = mutableListOf<Place>()
        var activeStorm: ActiveStorm? = null
        // Four places at a time keeps large saved-place lists within the background
        // execution window and bounds both radio activity and request pressure.
        for (batch in targets.chunked(4)) {
            val checks = coroutineScope {
                batch
                    .map { place ->
                        async {
                            fetchCandidates(
                                place,
                                repository,
                                radarRepository,
                                store,
                                initial,
                                server,
                                precipitationOnly,
                                here = here.takeIf { place == twin },
                            )
                        }
                    }
                    .awaitAll()
            }
            for (check in checks) {
                val place = check.place
                failures += check.failures
                stale += check.stale
                evaluated += check.evaluated
                check.dryScan?.let(dryScans::add)
                if (check.radarDecision != null) radarCovered += place
                if (check.outsideRadar) radarMissing += place
                check.radarDecision?.let { d ->
                    val atNow = System.currentTimeMillis()
                    if (d.isFresh(atNow) && (d.raining || (d.startMillis != null && d.startMillis > atNow))) {
                        val candidate = ActiveStorm(
                            placeName = if (place.isCurrent) "Here" else place.name.substringBefore(','),
                            raining = d.raining,
                            kind = d.kind ?: if (d.snow) PrecipKind.SNOW else PrecipKind.RAIN,
                            peak = d.peak,
                            startMillis = d.startMillis,
                            endMillis = d.endMillis,
                            scanMillis = d.scanMillis,
                        )
                        val prev = activeStorm
                        if (prev == null || (candidate.raining && !prev.raining) || (!prev.raining && (candidate.startMillis ?: Long.MAX_VALUE) < (prev.startMillis ?: Long.MAX_VALUE))) {
                            activeStorm = candidate
                        }
                    }
                }
                // An alert sent for a saved place also counts for the current location standing in
                // it, so walking out of range does not send it again.
                val covered = if (place == twin) listOfNotNull(place, here) else listOf(place)
                var followed = records
                for (target in covered) {
                    check.radarDecision?.let {
                        followed =
                            RadarRainAlerts.reconcileSpell(
                                server,
                                target,
                                it,
                                followed,
                                System.currentTimeMillis(),
                            )
                    }
                    for (candidate in check.candidates) followed =
                        AlertDedupe.followSpell(server, candidate.copy(place = target), followed)
                }
                if (followed != records) {
                    if (ledger.write(followed, System.currentTimeMillis())) records = followed
                    else failures++
                }
                for (candidate in check.candidates) {
                    val sendAt = System.currentTimeMillis()
                    val latest = store.load()
                    if (
                        isStopped ||
                            !stillAllowed(latest, initial, place, server) ||
                            AlertRules.silenced(candidate, latest.alerts, sendAt) ||
                            !AlertDedupe.shouldSend(server, candidate, records, sendAt)
                    )
                        continue
                    val channel =
                        when {
                            candidate.type == AlertType.OFFICIAL -> AlertScheduler.OFFICIAL_CHANNEL
                            candidate.type in RadarRainAlerts.types -> AlertScheduler.RADAR_CHANNEL
                            else -> AlertScheduler.FORECAST_CHANNEL
                        }
                    if (!AlertScheduler.channelEnabled(applicationContext, channel)) continue
                    val sentFor =
                        covered.map {
                            AlertDedupe.record(server, candidate.copy(place = it), sendAt)
                        }
                    val updated = AlertDedupe.prune(sentFor + records, sendAt)
                    if (!ledger.write(updated, sendAt)) {
                        failures++
                        continue
                    }
                    // Recheck after persistence as an off switch or permission can change during
                    // I/O.
                    if (
                        isStopped ||
                            !stillAllowed(store.load(), initial, place, server) ||
                            !AlertDedupe.shouldSend(
                                server,
                                candidate,
                                records,
                                System.currentTimeMillis(),
                            )
                    ) {
                        ledger.write(records, sendAt)
                        continue
                    }
                    try {
                        publish(candidate, latest, channel)
                        records = updated
                        sent++
                    } catch (cancelled: CancellationException) {
                        ledger.write(records, sendAt)
                        throw cancelled
                    } catch (_: Exception) {
                        // A revoked runtime permission must never crash the worker or consume the
                        // event.
                        ledger.write(records, sendAt)
                        failures++
                    }
                }
            }
        }
        val currentSkipped = initial.alerts.currentLocationEnabled && here == null
        AlertStatusStore(applicationContext)
            .saveRadarCoverage(
                covered = radarCovered.map(AlertRules::targetKey).toSet(),
                uncovered = radarMissing.map(AlertRules::targetKey).toSet(),
            )
        val message = buildList {
            if (quiet) add("Quiet hours: only severe and extreme warnings")
            add(
                "Checked ${targets.size} place${if (targets.size == 1) "" else "s"}; $sent alert${if (sent == 1) "" else "s"} sent"
            )
            if (stale > 0)
                add(
                    "$stale forecast${if (stale == 1) "" else "s"} unavailable, building or too old"
                )
            if (radarMissing.isNotEmpty())
                add("No live radar for ${radarMissing.joinToString { it.name }}")
            if (failures > 0)
                add(
                    "$failures data or notification check${if (failures == 1) "" else "s"} failed; will try again"
                )
            if (currentSkipped)
                add(
                    resolution.skipReason
                        ?: "Current location skipped; open the app to refresh location and permission"
                )
            if (evaluated == 0 && failures == 0 && stale == 0 && radarMissing.isEmpty())
                add("Settings changed during check")
        }
            .joinToString(". ")
        status.save(message, System.currentTimeMillis())
        val latest = store.load()
        val allDry =
            failures == 0 &&
                stale == 0 &&
                !currentSkipped &&
                dryScans.size == targets.size &&
                targets.all { stillAllowed(latest, initial, it, server) } &&
                dryScans.all {
                    System.currentTimeMillis() - it in 0..RainNowcast.MAX_SCAN_AGE_MILLIS
                }
        return AlertCheckResult(
            failures = failures,
            allTargetsDry = allDry,
            dryScanMillis = if (allDry) dryScans.minOrNull() ?: 0 else 0,
            settingsSignature = AdaptiveRainCadence.signature(initial),
            outsideRadar = radarMissing.size == targets.size,
            summary = message,
            activeStorm = activeStorm,
        )
    }

    private data class PlaceCheck(
        val place: Place,
        val candidates: MutableList<AlertCandidate> = mutableListOf(),
        var failures: Int = 0,
        var stale: Int = 0,
        var evaluated: Int = 0,
        var radarDecision: RainNotification? = null,
        var dryScan: Long? = null,
        var outsideRadar: Boolean = false,
    )

    private suspend fun fetchCandidates(
        place: Place,
        repository: WeatherRepository,
        radarRepository: RainNowcastRepository,
        store: SettingsStore,
        initial: AppSettings,
        server: String,
        precipitationOnly: Boolean,
        here: Place?,
    ): PlaceCheck {
        val check = PlaceCheck(place)
        if (isStopped || !stillAllowed(store.load(), initial, place, server)) return check
        // Only official warnings can speak during quiet hours, so nothing else is worth fetching.
        val quiet = AlertRules.quietNow(initial.alerts, System.currentTimeMillis())
        // Rain watch looks often enough to keep the exact window, for the periodic check too.
        val radarSettings =
            if (precipitationOnly || RainWatchController.state.value.active) initial.alerts
            else RadarRainAlerts.scheduledWindow(initial.alerts)
        val completed =
            withTimeoutOrNull(45_000L) {
                // Run independent feeds concurrently over HTTP/2 while bounding each stage's budget
                // so a slow feed never starves another and total radio wake time drops up to 3x.
                val lock = Any()
                coroutineScope {
                    val officialJob =
                        if (!precipitationOnly && AlertType.OFFICIAL in initial.alerts.types) {
                            async {
                                try {
                                    val warned =
                                        withTimeoutOrNull(12_000L) {
                                            // A tornado polygon can end between the saved place and
                                            // the person near it, so warnings are always checked at both points.
                                            listOfNotNull(place, here).flatMap {
                                                AlertRules.warningCandidates(
                                                    it,
                                                    repository.officialAlerts(it),
                                                    initial.alerts,
                                                    System.currentTimeMillis(),
                                                )
                                            }
                                        }
                                    synchronized(lock) {
                                        if (warned == null) check.failures++
                                        else {
                                            check.candidates += warned.distinctBy { it.eventId }
                                            check.evaluated++
                                        }
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    synchronized(lock) { check.failures++ }
                                }
                            }
                        } else null

                    val radarJob =
                        if (!quiet && initial.alerts.types.any { it in RadarRainAlerts.types }) {
                            async {
                                if (isStopped || !stillAllowed(store.load(), initial, place, server)) return@async
                                try {
                                    val radarCompleted =
                                        withTimeoutOrNull(20_000L) radar@{
                                            val decision =
                                                radarRepository.fetchNotification(
                                                    place,
                                                    initial.alerts.radarLeadMinutes.coerceIn(5, 60),
                                                )
                                            synchronized(lock) { check.radarDecision = decision }
                                            if (isStopped || !stillAllowed(store.load(), initial, place, server))
                                                return@radar false
                                            // notify=false only gates onset alerts. It is not evidence of a
                                            // dry next two hours: inspect complete fresh radar samples as well.
                                            val nowcast = radarRepository.fetch(place, decision.scanMillis)
                                            val dryScan =
                                                if (AdaptiveRainCadence.isKnownDry(nowcast, decision, System.currentTimeMillis()))
                                                    minOf(nowcast.timeMillis, decision.scanMillis)
                                                else null
                                            val rainCandidates =
                                                if (decision.notify && !decision.raining)
                                                    RadarRainAlerts.candidates(
                                                        place,
                                                        nowcast,
                                                        decision,
                                                        radarSettings,
                                                        System.currentTimeMillis(),
                                                    )
                                                else emptyList()
                                            synchronized(lock) {
                                                if (dryScan != null) check.dryScan = dryScan
                                                check.candidates += rainCandidates
                                                check.evaluated++
                                            }
                                            true
                                        }
                                    if (radarCompleted != true) synchronized(lock) { check.failures++ }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: WeatherHttpException) {
                                    synchronized(lock) {
                                        // The server's answer for a point outside its radar, not an outage.
                                        if (error.statusCode == 400 || error.statusCode == 404)
                                            check.outsideRadar = true
                                        else check.failures++
                                    }
                                } catch (_: Exception) {
                                    synchronized(lock) { check.failures++ }
                                }
                            }
                        } else null

                    val forecastJob =
                        if (
                            !quiet &&
                                !precipitationOnly &&
                                initial.alerts.types.any {
                                    it != AlertType.OFFICIAL && it !in RadarRainAlerts.types
                                }
                        ) {
                            async {
                                if (isStopped || !stillAllowed(store.load(), initial, place, server)) return@async
                                try {
                                    val forecast =
                                        withTimeoutOrNull(12_000L) {
                                            repository.forecast(place, pollBuilding = false)
                                        }
                                    synchronized(lock) {
                                        if (forecast == null) check.failures++
                                        else if (AlertRules.forecastIsFresh(forecast, System.currentTimeMillis())) {
                                            check.candidates +=
                                                AlertRules.forecastCandidates(
                                                    place,
                                                    forecast,
                                                    initial.alerts,
                                                    System.currentTimeMillis(),
                                                )
                                            check.evaluated++
                                        } else check.stale++
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    synchronized(lock) { check.failures++ }
                                }
                            }
                        } else null

                    listOfNotNull(officialJob, radarJob, forecastJob).awaitAll()
                }
                true
            }
        if (completed != true) check.failures++
        return check
    }

    private fun stillAllowed(
        latest: AppSettings,
        initial: AppSettings,
        place: Place,
        server: String,
    ): Boolean {
        val now = System.currentTimeMillis()
        if (
            latest.alerts != initial.alerts ||
                !AlertScheduler.isOptedIn(latest) ||
                !AlertScheduler.notificationPermissionGranted(applicationContext)
        )
            return false
        if (runCatching { normalizeServerUrl(latest.serverUrl) }.getOrNull() != server) return false
        if (place.isCurrent) {
            if (latest.backgroundLocationEnabled != initial.backgroundLocationEnabled) return false
            if (
                latest.backgroundLocationEnabled &&
                    (!LocationAccess.backgroundGranted(applicationContext) ||
                        !LocationAccess.deviceLocationEnabled(applicationContext) ||
                        now - place.updatedAt !in 0..BackgroundLocation.MAX_FIX_AGE_MILLIS)
            )
                return false
        }
        return AlertRules.targets(
                latest,
                now,
                AlertScheduler.locationPermissionGranted(applicationContext),
            )
            .any {
                AlertRules.targetKey(it) == AlertRules.targetKey(place) &&
                    it.lat == place.lat &&
                    it.lon == place.lon
            }
    }

    @Suppress(
        "MissingPermission"
    ) // Permission is checked immediately before publication; revocation is also caught.
    private fun publish(candidate: AlertCandidate, settings: AppSettings, channel: String) {
        val place = candidate.place
        val uri =
            Uri.Builder()
                .scheme("wx")
                .authority("place")
                .appendPath(place.id)
                .appendQueryParameter("target", AlertRules.targetKey(place))
                .build()
        val intent =
            Intent()
                .setClassName(applicationContext, "zone.disinfo.wx.MainActivity")
                .setAction(Intent.ACTION_VIEW)
                .setData(uri)
                .putExtra(AlertScheduler.PLACE_ID, place.id)
                .putExtra("is_current", place.isCurrent)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // Android distinguishes this PendingIntent by its place-specific data URI, not extras.
        val pending =
            PendingIntent.getActivity(
                applicationContext,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val body =
            AlertText.body(
                candidate,
                settings.alerts,
                settings.displayUnits,
                System.currentTimeMillis(),
            )
        val notification =
            NotificationCompat.Builder(applicationContext, channel)
                .setSmallIcon(zone.disinfo.wx.R.drawable.ic_stat_weather)
                .setContentTitle(AlertText.title(candidate, settings.displayUnits))
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setCategory(
                    if (candidate.type == AlertType.OFFICIAL) NotificationCompat.CATEGORY_ALARM
                    else NotificationCompat.CATEGORY_RECOMMENDATION
                )
                .setPriority(
                    if (candidate.type == AlertType.OFFICIAL) NotificationCompat.PRIORITY_HIGH
                    else NotificationCompat.PRIORITY_DEFAULT
                )
                .setTimeoutAfter(
                    (candidate.expiresAt - System.currentTimeMillis()).coerceAtLeast(1)
                )
                .build()
        val tag =
            "wx-alert-" +
                AlertScheduler.fingerprint(
                    AlertRules.targetKey(place) +
                        candidate.type.name +
                        if (candidate.type == AlertType.OFFICIAL) candidate.eventId else ""
                )
        NotificationManagerCompat.from(applicationContext).notify(tag, 1, notification)
    }

    companion object {
        private val executionMutex = Mutex()

        /** No location request is made here; saved-place eligibility never needs GPS. */
        internal fun eligibleTargets(
            context: Context,
            settings: AppSettings,
            now: Long = System.currentTimeMillis(),
        ): List<Place> =
            AlertRules.targets(settings, now, AlertScheduler.locationPermissionGranted(context))
                .filter { place ->
                    !place.isCurrent ||
                        !settings.backgroundLocationEnabled ||
                        (LocationAccess.backgroundGranted(context) &&
                            LocationAccess.deviceLocationEnabled(context) &&
                            now - place.updatedAt in 0..BackgroundLocation.MAX_FIX_AGE_MILLIS)
                }
    }
}

internal data class ActiveStorm(
    val placeName: String,
    val raining: Boolean,
    val kind: PrecipKind?,
    val peak: String?,
    val startMillis: Long?,
    val endMillis: Long?,
    val scanMillis: Long,
)

internal data class AlertCheckResult(
    val failures: Int = 0,
    val allTargetsDry: Boolean = false,
    val dryScanMillis: Long = 0,
    val settingsSignature: String? = null,
    /** No target has live radar, so there is nothing for Rain watch to watch. */
    val outsideRadar: Boolean = false,
    val summary: String,
    /** Active or imminent radar precipitation for live ongoing storm countdown notifications. */
    val activeStorm: ActiveStorm? = null,
)
