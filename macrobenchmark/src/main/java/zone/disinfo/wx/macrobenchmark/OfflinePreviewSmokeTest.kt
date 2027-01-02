package zone.disinfo.wx.macrobenchmark

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Separate from measured A/B/A. Runs against the actual fixture-free minified preview APK. */
@RunWith(AndroidJUnit4::class)
class OfflinePreviewSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val context = instrumentation.context
    private val device = UiDevice.getInstance(instrumentation)
    private val target = "zone.disinfo.wx"

    @Test
    fun actualColdProcessRestoresCachedAppAcrossNetworkFlap() {
        assumeTrue(args.getString("wxOfflinePreview") == "true")
        check(shell("getprop ro.kernel.qemu") == "1") {
            "Radio changes are restricted to the disposable emulator"
        }
        Configurator.getInstance().waitForIdleTimeout = 0
        instrumentation.setInTouchMode(true)
        val app = context.packageManager.getApplicationInfo(target, 0)
        check(app.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            "Smoke target must be non-debuggable preview"
        }
        @Suppress("DEPRECATION")
        val activities =
            context.packageManager
                .getPackageInfo(target, PackageManager.GET_ACTIVITIES)
                .activities
                .orEmpty()
        check(activities.none { it.name.contains("BenchmarkFixture") }) {
            "Fixture entrypoint leaked into preview"
        }
        val firstName = args.getString("wxFirstPlace") ?: "Bozeman"
        val secondName = args.getString("wxSecondPlace") ?: "Boston"
        val firstTemperature = args.getString("wxFirstTemperature") ?: "68°"
        val secondTemperature = args.getString("wxSecondTemperature") ?: "55°"
        val seedPid = requireNotNull(args.getString("wxSeedPid")).trim().toInt()
        val radios =
            mapOf(
                "airplane" to shell("settings get global airplane_mode_on"),
                "wifi" to shell("settings get global wifi_on"),
                "data" to shell("settings get global mobile_data"),
            )
        val proof =
            JSONObject()
                .put("target", target)
                .put("seedPid", seedPid)
                .put("debuggable", false)
                .put("fixtureEntryPointPresent", false)
                .put("originalEmulatorRadios", JSONObject(radios))
        val pids = JSONArray()
        try {
            setOffline()
            val firstPid = coldStart(firstName, firstTemperature)
            check(firstPid != seedPid) { "Target did not leave the seed process" }
            pids.put(firstPid)
            screenshot("offline-preview-weather-first-place")
            choosePlace(firstName, secondName)
            awaitNow(secondName, secondTemperature)
            screenshot("offline-preview-weather-second-place")
            choosePlace(secondName, firstName)
            awaitNow(firstName, firstTemperature)
            pages.openTab("Plumes")
            // The saved runs as the river of the page, which says its hour and degrees, and in full behind All charts.
            await("the saved river of the temperature") {
                pages.state { it.contentDescription?.toString() == "Hour" }?.contains(Regex("\\d+°")) == true
            }
            screenshot("offline-preview-plumes")
            await(By.text("All charts")).click()
            await(By.descContains("Temperature ensemble plume"))
            screenshot("offline-preview-plumes-all-charts")
            close(By.descContains("Temperature ensemble plume"))
            // The painted map says itself that it is offline; the saved picture is that of the plain radar behind it.
            pages.openPaintedMap()
            await(By.descStartsWith("Offline"))
            screenshot("offline-preview-painted-map")
            pages.openPlainRadar()
            val map = await(By.descContains("Last viewed area only. Alerts are not saved."))
            check(map.visibleBounds.height() > device.displayHeight / 3)
            await(By.textContains("Last viewed area"))
            screenshot("offline-preview-radar")
            pages.openTab("Weather")
            awaitNow(firstName, firstTemperature)
            await(By.desc("Settings")).click()
            await(By.text("Settings")) { it.visibleBounds.centerY() < device.displayHeight / 4 }
            // Its first sentence tells the saved weather in the chosen units.
            await(By.textContains(firstTemperature)) { it.text.contains(firstName) }
            screenshot("offline-preview-settings")
            close(By.textStartsWith("The page turns dark"))
            pages.openTab("Alerts")
            await(By.text("All alerts")).click()
            await(By.text("Weather notifications"))
            screenshot("offline-preview-alerts")
            close(By.text("Weather notifications"))
            pages.openTab("Weather")
            awaitNow(firstName, firstTemperature)

            // A real Android connectivity transition, not a mocked repository flag.
            shell("cmd connectivity airplane-mode disable")
            shell("svc wifi enable")
            shell("svc data enable")
            awaitNetwork(online = true)
            SystemClock.sleep(500)
            awaitNow(firstName, firstTemperature)
            setOffline()
            val secondPid = coldStart(firstName, firstTemperature)
            check(secondPid != firstPid) { "Second cold launch reused the prior process" }
            pids.put(secondPid)
            pages.openPlainRadar()
            await(By.descContains("Last viewed area only. Alerts are not saved."))
            screenshot("offline-preview-radar-after-network-flap")
            proof
                .put("coldProcessIds", pids)
                .put("networkFlapVerified", true)
                .put("result", "passed")
        } catch (failure: Throwable) {
            proof
                .put("coldProcessIds", pids)
                .put("result", "failed")
                .put("failure", failure.toString())
            runCatching {
                screenshot("offline-preview-failure")
                device.dumpWindowHierarchy(File(output(), "offline-preview-failure.xml"))
            }
            throw failure
        } finally {
            // These commands affect only the test emulator, never the host's networking.
            shell(
                "cmd connectivity airplane-mode ${if (radios["airplane"] == "1") "enable" else "disable"}"
            )
            shell(
                "svc wifi ${if (radios["wifi"] == "1" || radios["wifi"] == "2") "enable" else "disable"}"
            )
            shell("svc data ${if (radios["data"] == "1") "enable" else "disable"}")
            proof.put(
                "restoredEmulatorRadios",
                JSONObject(
                    mapOf(
                        "airplane" to shell("settings get global airplane_mode_on"),
                        "wifi" to shell("settings get global wifi_on"),
                        "data" to shell("settings get global mobile_data"),
                    )
                ),
            )
            File(output(), "offline-preview-proof.json").writeText(proof.toString(2))
        }
    }

    private fun setOffline() {
        shell("cmd connectivity airplane-mode enable")
        shell("svc wifi disable")
        shell("svc data disable")
        awaitNetwork(online = false)
    }

    private fun awaitNetwork(online: Boolean) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val end = SystemClock.elapsedRealtime() + 15_000
        do {
            if ((manager.activeNetwork != null) == online) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < end)
        error("Expected actual Android network ${if (online) "present" else "absent"}")
    }

    private fun coldStart(place: String, temperature: String): Int {
        shell("am force-stop $target")
        check(shell("pidof $target").isEmpty()) { "Target process survived force-stop" }
        context.startActivity(
            Intent()
                .setComponent(ComponentName(target, "zone.disinfo.wx.MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        awaitNow(place, temperature)
        return shell("pidof $target").split(' ').first().toInt()
    }

    /** The painted map is the slowest to open of all pages, and on this emulator a processor draws it. */
    private val pages = PageSteps(device) { what, seen -> await(what, 20_000, seen) }

    private fun awaitNow(place: String, temperature: String) =
        await("the saved weather of $place, $temperature") { pages.saysNow(place, temperature) }

    private fun await(selector: BySelector, matches: (UiObject2) -> Boolean = { true }): UiObject2 {
        var found: UiObject2? = null
        await("$selector") {
            found = device.findObjects(selector).firstOrNull { it.visibleBounds.height() > 0 && matches(it) }
            found != null
        }
        return requireNotNull(found)
    }

    private fun await(what: String, timeoutMs: Long = 5_000, seen: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        do {
            // The pages move: what was read of them a moment ago can be gone. Then it is read anew, and the time goes on.
            if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.clearCache()
            val matched = try { seen() } catch (_: StaleObjectException) { false }
            if (matched) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < end)
        error("Missing in the cached preview within $timeoutMs ms: $what")
    }

    /** The name of the place at the head of the page opens the wall of all places, and a print on it opens its place. */
    private fun choosePlace(open: String, other: String) {
        await(By.text(open)) { it.visibleBounds.centerY() < device.displayHeight / 4 }.click()
        pages.press("the print of $other", By.text(other), rests = By.text("Your places"), under = true)
    }

    /** Shuts what was opened last, which holds [what], and waits until it is gone: before that it would take the next tap. */
    private fun close(what: BySelector) {
        await(By.text("Close")).click()
        await("$what to be gone", 5_000) { !device.hasObject(what) }
    }

    private fun shell(command: String) = device.executeShellCommand(command).trim()

    private fun output(): File {
        val directory =
            args.getString("additionalTestOutputDir")?.let(::File)
                ?: context.externalMediaDirs.firstOrNull { it != null }
                ?: error("No smoke output directory")
        check(directory.exists() || directory.mkdirs())
        return directory
    }

    private fun screenshot(name: String) {
        SystemClock.sleep(150)
        check(device.takeScreenshot(File(output(), "$name.png")))
    }
}
