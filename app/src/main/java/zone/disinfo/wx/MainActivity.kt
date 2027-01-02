package zone.disinfo.wx

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.location.FixAtOpening
import zone.disinfo.wx.location.LocationAccess
import zone.disinfo.wx.ui.DAY_SKY_ALTITUDE
import zone.disinfo.wx.ui.WxApp
import zone.disinfo.wx.ui.WxTheme
import zone.disinfo.wx.ui.webSunAltitude
import zone.disinfo.wx.widget.WxWidget

/** Somebody who taps the button for it is content with Android's own last fix within this age. */
private const val RECENT_FIX_MILLIS = 15 * 60_000L

class MainActivity : ComponentActivity() {
    private val model: WxViewModel by viewModels()
    private var activeListener: LocationListener? = null
    private var pendingBackgroundRequest = false
    private var hadLocationPermission = false
    private var firstResume = true
    private var showBackgroundDisclosure by mutableStateOf(false)
    private var backgroundSettingsOption by mutableStateOf<String?>(null)
    private val handler = Handler(Looper.getMainLooper())
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results.values.any { it }) {
                if (pendingBackgroundRequest) continueBackgroundPermission() else locate()
            } else {
                pendingBackgroundRequest = false
                reportDenied(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    "Location permission is off. Saved places still work.",
                )
            }
        }
    private val backgroundPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            model.reloadSettings()
            zone.disinfo.wx.alerts.AlertScheduler.sync(this)
            if (granted) locate()
            else
                reportDenied(
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                    "Background location is off, so alerts won't follow you. Saved places still work.",
                )
        }
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted)
                model.updateSettings(
                    model.state.settings.copy(
                        alerts = model.state.settings.alerts.copy(enabled = true)
                    )
                )
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingBackgroundRequest =
            savedInstanceState?.getBoolean("pending_background_request") ?: false
        hadLocationPermission = LocationAccess.foregroundGranted(this)
        enableEdgeToEdge()
        setContent {
            WxApp(
                model,
                onLocate = ::requestLocation,
                onEnableNotifications = ::enableNotifications,
                onEnableBackgroundLocation = ::enableBackgroundLocation,
            )
            if (showBackgroundDisclosure || backgroundSettingsOption != null) {
                val state = model.state
                val place = state.place
                val sunUp =
                    place == null ||
                        webSunAltitude(System.currentTimeMillis(), place.lat, place.lon) > DAY_SKY_ALTITUDE
                WxTheme(state.settings.themeMode, sunUp) {
                    if (showBackgroundDisclosure) {
                        val server = state.settings.serverUrl
                        AlertDialog(
                            onDismissRequest = { showBackgroundDisclosure = false },
                            title = { Text("Update your location in the background?") },
                            text = {
                                Text(
                                    "WX Viewer can get your current position during scheduled alert checks, even when the app is closed. Coordinates are sent to $server for weather and alerts. Approximate location is supported. Checks run every 15 minutes or later when Android allows, and may reuse a device fix up to 30 minutes old. There is no continuous tracking service. Saved-place alerts work without this permission."
                                )
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        showBackgroundDisclosure = false
                                        confirmBackgroundLocation()
                                    }
                                ) {
                                    Text("Continue")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showBackgroundDisclosure = false }) {
                                    Text("Not now")
                                }
                            },
                        )
                    }
                    backgroundSettingsOption?.let { option ->
                        AlertDialog(
                            onDismissRequest = { backgroundSettingsOption = null },
                            title = { Text("Allow location when the app is closed") },
                            text = {
                                Text(
                                    "In Android settings, open Permissions → Location and choose “$option”. You may keep approximate location. Moving-location alerts stay paused until this is allowed. You can decline and keep using saved places or foreground-only location."
                                )
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        backgroundSettingsOption = null
                                        LocationAccess.openAppSettings(this@MainActivity)
                                    }
                                ) {
                                    Text("Open Android settings")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { backgroundSettingsOption = null }) {
                                    Text("Not now")
                                }
                            },
                        )
                    }
                }
            }
        }
        if (savedInstanceState == null)
            intent.getStringExtra("place_id")?.let(model::openNotification)
    }

    override fun onStart() {
        super.onStart()
        WxDiag.setForeground(true, "onStart")
        // Here and not in onResume, which also comes after a dialog or the shade of the notifications.
        model.opened()
    }

    override fun onResume() {
        super.onResume()
        WxDiag.setForeground(true, "onResume")
        // WxApplication.onCreate and WxViewModel.init already loaded settings and synced alerts
        // milliseconds before the very first onResume; only reconcile on subsequent returns.
        if (firstResume) {
            firstResume = false
        } else {
            model.reloadSettings()
            zone.disinfo.wx.alerts.AlertScheduler.sync(this)
        }
        val allowed = LocationAccess.foregroundGranted(this)
        val newlyAllowed = allowed && !hadLocationPermission
        hadLocationPermission = allowed
        if (!allowed || activeListener != null || pendingBackgroundRequest) return
        // Back from Android settings: finish the request that sent the person there.
        if (newlyAllowed && model.state.locationNeedsSettings) locate()
        else if (model.state.settings.locationEnabled) renewFix()
    }

    /** "Here" is where the phone is now, and not where it was when the app was last open. */
    private fun renewFix() {
        val known =
            try {
                val manager = getSystemService(LOCATION_SERVICE) as LocationManager
                // A phone without one of them still has the fix of the other.
                listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                    .filter { it in manager.allProviders }
                    .mapNotNull { manager.getLastKnownLocation(it) }
                    .maxByOrNull { it.time }
            } catch (_: SecurityException) {
                // The permission has just gone.
                null
            }
        val does = FixAtOpening.of(model.state.settings.currentPlace?.updatedAt, known?.time, System.currentTimeMillis())
        if (does.takesKnown && known != null)
            model.locationRefreshed(known.latitude, known.longitude, known.time)
        if (does.asks) locate(quiet = true, isThrifty = does.isThrifty)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("place_id")?.let(model::openNotification)
    }

    private fun enableNotifications() {
        if (
            Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else
            model.updateSettings(
                model.state.settings.copy(alerts = model.state.settings.alerts.copy(enabled = true))
            )
    }

    private fun enableBackgroundLocation() {
        showBackgroundDisclosure = true
    }

    private fun confirmBackgroundLocation() {
        model.reloadSettings()
        model.updateSettings(
            model.state.settings.copy(
                backgroundLocationEnabled = true,
                locationEnabled = true,
            )
        )
        pendingBackgroundRequest = true
        if (!LocationAccess.foregroundGranted(this)) {
            // Foreground and background access must never be requested together.
            locationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                )
            )
        } else continueBackgroundPermission()
    }

    private fun continueBackgroundPermission() {
        pendingBackgroundRequest = false
        if (!LocationAccess.foregroundGranted(this)) {
            model.reportLocationError(
                "Allow foreground location first to set up moving-location alerts"
            )
            return
        }
        if (LocationAccess.backgroundGranted(this)) {
            model.reloadSettings()
            zone.disinfo.wx.alerts.AlertScheduler.sync(this)
            locate()
            return
        }
        if (Build.VERSION.SDK_INT == 29) {
            backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else if (Build.VERSION.SDK_INT >= 30) {
            backgroundSettingsOption = packageManager.backgroundPermissionOptionLabel.toString()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pending_background_request", pendingBackgroundRequest)
        super.onSaveInstanceState(outState)
    }

    private fun requestLocation() {
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            locationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                )
            )
        } else locate()
    }

    /** Once Android says no rationale is due after a refusal, asking again shows nothing. */
    private fun reportDenied(permission: String, message: String) {
        val blocked = !shouldShowRequestPermissionRationale(permission)
        model.reportLocationError(
            if (blocked) "$message You can allow it in Android settings." else message,
            needsSettings = blocked,
        )
    }

    /** A [quiet] request renews the saved position without showing progress or problems. [isThrifty]: see [FixAtOpening]. */
    @Suppress("DEPRECATION")
    private fun locate(quiet: Boolean = false, isThrifty: Boolean = false) {
        cancelLocation()
        if (!quiet) model.setLocating(true)
        fun failed(message: String) {
            if (!quiet) model.reportLocationError(message)
        }
        fun received(location: Location) =
            if (quiet)
                model.locationRefreshed(location.latitude, location.longitude, location.time)
            else model.locationReceived(location.latitude, location.longitude, location.time)
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        try {
            val providers =
                listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter {
                    manager.isProviderEnabled(it)
                }
            if (providers.isEmpty()) {
                failed("Turn on device location, then try again")
                return
            }
            // A quiet request comes only when the last one is known to be too old.
            val recent =
                if (quiet) null
                else providers
                    .mapNotNull { manager.getLastKnownLocation(it) }
                    .filter { System.currentTimeMillis() - it.time in 0..RECENT_FIX_MILLIS }
                    .maxByOrNull { it.time }
            if (recent != null) {
                received(recent)
                return
            }
            val listener =
                object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        cancelLocation()
                        received(location)
                    }

                    override fun onProviderEnabled(provider: String) = Unit

                    override fun onProviderDisabled(provider: String) = Unit

                    @Deprecated("Deprecated by Android")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) =
                        Unit
                }
            activeListener = listener
            val asked = providers.filter { isThrifty && it == LocationManager.NETWORK_PROVIDER }.ifEmpty { providers }
            asked.forEach { manager.requestSingleUpdate(it, listener, Looper.getMainLooper()) }
            handler.postDelayed(
                {
                    if (activeListener != null) {
                        cancelLocation()
                        failed("Couldn't find your position. Try outdoors, or search for a place.")
                    }
                },
                25_000,
            )
        } catch (_: SecurityException) {
            cancelLocation()
            failed("Location permission is off. Enable it to refresh your position.")
        } catch (_: Exception) {
            cancelLocation()
            failed("Location is unavailable. You can still search for a place.")
        }
    }

    private fun cancelLocation() {
        activeListener?.let { listener ->
            runCatching {
                (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
            }
        }
        activeListener = null
        handler.removeCallbacksAndMessages(null)
    }

    override fun onPause() {
        WxDiag.log("activity", "onPause")
        super.onPause()
    }

    override fun onStop() {
        WxDiag.setForeground(false, "onStop")
        // A turn of the phone only exchanges the glass.
        if (!isChangingConfigurations) model.left()
        // A foreground request must not become an unbounded background subscription.
        if (activeListener != null) {
            cancelLocation()
            model.setLocating(false)
        }
        // Place, units, theme and server may all have changed while the app was open.
        WxWidget.update(this, model.state.place?.id)
        super.onStop()
    }

    override fun onDestroy() {
        cancelLocation()
        super.onDestroy()
    }
}
