package zone.disinfo.wx.macrobenchmark

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.SystemClock
import android.os.Bundle
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import java.io.File
import java.util.regex.Pattern
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real live data and native map in the same R8-minified, fixture-free APK delivered to users. */
@RunWith(AndroidJUnit4::class)
class RadarLayersPreviewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val context = instrumentation.context
    private val device = UiDevice.getInstance(instrumentation)
    private val target = "zone.disinfo.wx"
    private val layers = listOf("Temperature", "Dew point", "Wind", "Wind gusts", "Clouds",
        "Precip total", "Snow total", "Radar", "Satellite", "Radar + satellite")
    private val menuItems = By.text(Pattern.compile(layers.filter { it != "Radar" }
        .joinToString("|", "^(", ")$") { Pattern.quote(it) }))
    // Shard only the independent layer/range sweeps. Keep the full catalog above for
    // menu detection and the cross-layer interruption stress on shard zero.
    private val shardCount = args.getString("wxLayerShardCount", "1").toInt().also { require(it in 1..5) }
    private val shardIndex = args.getString("wxLayerShardIndex", "0").toInt().also { require(it in 0 until shardCount) }
    private val shardLayers = layers.filterIndexed { index, _ -> index % shardCount == shardIndex }
    private val results = JSONArray()

    @Test
    fun allLiveLayersRangesInteractionsAndLifecycle() {
        assumeTrue(args.getString("wxRadarLayersPreview") == "true")
        check(shell("getprop ro.kernel.qemu") == "1") { "Disposable emulator required" }
        check(context.packageManager.getApplicationInfo(target, 0).flags and
            ApplicationInfo.FLAG_DEBUGGABLE == 0) { "Actual non-debuggable preview required" }
        Configurator.getInstance().waitForIdleTimeout = 0
        instrumentation.setInTouchMode(true)
        val failures = mutableListOf<String>()
        try {
            coldStart()
            for (layer in shardLayers) {
                try {
                    select(layer)
                    // Both accumulations intentionally start at 36h, as in production.
                    val ranges = if (layer in listOf("Precip total", "Snow total")) 2 else 3
                    repeat(ranges) { range ->
                        settle(layer, range)
                        val playback = verifyFrameProgress(layer, range)
                        if (range == 0) {
                            check(device.findObject(By.desc("Zoom in")) == null &&
                                device.findObject(By.desc("Zoom out")) == null) {
                                "The clean radar controls must not reintroduce zoom buttons"
                            }
                            // Native double-tap zoom, followed by a real camera pan.
                            val map = await(By.descStartsWith("Interactive weather map"))
                            val center = map.visibleBounds
                            device.click(center.centerX(), center.centerY())
                            device.click(center.centerX(), center.centerY())
                            SystemClock.sleep(750)
                            device.findObject(By.desc("Close"))?.click()
                            // User map tap, popup dismissal, and camera movement.
                            device.click(device.displayWidth / 2, device.displayHeight / 2)
                            await(By.desc("Close")).click()
                            freshAccessibility()
                            device.swipe(device.displayWidth / 2, device.displayHeight / 2,
                                device.displayWidth / 2 + 70, device.displayHeight / 2 + 45, 18)
                            await(By.desc("Collapse radar legend")).click()
                            await(By.desc("Expand radar legend")).click()
                            device.findObject(By.desc("Pause animation"))?.click()
                            device.findObject(By.desc("Play animation"))?.click()
                            await(By.desc("Animation speed")).click()
                            val foregroundPid = shell("pidof $target")
                            device.pressHome()
                            SystemClock.sleep(400)
                            launch()
                            assertAlive()
                            check(shell("pidof $target") == foregroundPid) {
                                "Background/resume restarted the $layer process"
                            }
                            awaitSelected(layer)
                        }
                        screenshot("${slug(layer)}-$range")
                        results.put(JSONObject().put("layer", layer).put("rangeIndex", range)
                            .put("range", label(await(By.desc("Time range"))))
                            .put("playback", playback)
                            .put("result", "passed").put("pid", shell("pidof $target")))
                        instrumentation.sendStatus(0, Bundle().apply {
                            putString("wxRadarLayer", "$layer ${label(await(By.desc("Time range")))}: passed")
                        })
                        await(By.desc("Time range")).click()
                    }
                } catch (failure: Throwable) {
                    failures += "$layer: $failure"
                    results.put(JSONObject().put("layer", layer).put("result", "failed")
                        .put("failure", failure.toString()))
                    screenshot("${slug(layer)}-failure", requireRadar = false)
                    File(output(), "${slug(layer)}-logcat.txt").writeText(shell("logcat -d -t 1500"))
                    reportFailure(failure, "${slug(layer)}-failure")
                    // A crashing saved field must not prevent independent coverage of the rest.
                    shell("pm clear $target")
                    coldStart()
                } finally { saveProof(failures) }
            }
            if (shardIndex == 0) {
                // Do not wait for one layer's asynchronous grid work before replacing it.
                repeat(2) { for (layer in layers) select(layer) }
                select("Temperature")
                settle("Temperature", 99)
                // The door of the painted map names the layer, so what a restart must still know of itself is the range.
                repeat(4) { if (label(await(By.desc("Time range"))) != "36h") await(By.desc("Time range")).click() }
                await(By.desc("Time range")) { label(it) == "36h" }
                val before = shell("pidof $target")
                coldStart("Temperature")
                await(By.desc("Time range")) { label(it) == "36h" }
                settle("Temperature", 100)
                check(shell("pidof $target") != before) { "Cold restart reused the same process" }
                results.put(JSONObject().put("rapidSwitches", layers.size * 2)
                    .put("coldRestart", true).put("result", "passed"))
            }
        } finally { saveProof(failures) }
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }


    /** Every encoded compositor frame is inspected on the host, including the transitions
     * hidden by the isolated screenshots in the existing functional sweep. */
    @Test
    fun allLayersContinuousNativeFrames() {
        assumeTrue(args.getString("wxRadarContinuityPreview") == "true")
        check(shell("getprop ro.kernel.qemu") == "1") { "Disposable emulator required" }
        check(context.packageManager.getApplicationInfo(target, 0).flags and
            ApplicationInfo.FLAG_DEBUGGABLE == 0) { "Actual non-debuggable preview required" }
        check(context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES) {
            "Native continuity must exercise actual dark-theme map rendering"
        }
        check(device.displayWidth == requireNotNull(args.getString("wxCaptureWidth")).toInt() &&
            device.displayHeight == requireNotNull(args.getString("wxCaptureHeight")).toInt()) {
            "Physical capture dimensions did not match the configured acquisition profile"
        }
        check(context.resources.displayMetrics.densityDpi == requireNotNull(args.getString("wxCaptureDensity")).toInt()) {
            "Physical capture density did not match the configured acquisition profile"
        }
        val fontScale = args.getString("wxFontScale", "1.0").toFloat()
        check(abs(shell("settings get system font_scale").toFloat() - fontScale) < .01f) {
            "Expected real Android font scale $fontScale"
        }
        Configurator.getInstance().waitForIdleTimeout = 0
        instrumentation.setInTouchMode(true)
        val failures = mutableListOf<String>()
        coldStart()
        for (layer in shardLayers) {
            try {
                select(layer)
                // Model fields use the hourly range. Observed radar/satellite exercise their
                // real native image/tile paths, including any available nowcast transitions.
                val range = if (layer in listOf("Radar", "Satellite", "Radar + satellite")) "Recent" else "36h"
                repeat(4) {
                    if (label(await(By.desc("Time range"))) != range) await(By.desc("Time range")).click()
                }
                check(label(await(By.desc("Time range"))) == range)
                repeat(3) {
                    if (label(await(By.desc("Animation speed"))) != "1×") await(By.desc("Animation speed")).click()
                }
                check(label(await(By.desc("Animation speed"))) == "1×")
                settle(layer, 101)
                check(verifyFrameProgress(layer, 101).getBoolean("animated")) {
                    "Continuous evidence needs a genuinely multi-frame $layer/$range"
                }
                // Maximise unobstructed map area at both font scales. Region is measured from
                // actual control bounds rather than a hard-coded crop that could include text.
                device.findObject(By.desc("Collapse radar legend"))?.click()
                SystemClock.sleep(500)
                val map = await(By.descStartsWith("Interactive weather map")).visibleBounds
                val topControls = await(By.res("radar_top_controls")).visibleBounds
                val transport = await(By.res("radar_transport")).visibleBounds
                val scale = await(By.res("radar_distance_scale")).visibleBounds
                val region = Rect(map.left + map.width() / 12,
                    maxOf(map.top + map.height() / 8, topControls.bottom + 16,
                        (device.findObject(By.res("radar_saved_timestamp"))?.visibleBounds?.bottom ?: map.top) + 16),
                    map.right - map.width() / 12, minOf(transport.top, scale.top) - 16)
                check(region.width() >= 300 && region.height() >= 180) {
                    "Insufficient unobstructed native map pixels at font $fontScale: $region"
                }
                val prefix = "continuity-${slug(layer)}"
                check(device.takeScreenshot(File(output(), "$prefix-before.png")))
                val recording = NativeRadarRecording(device, output(), prefix, layer, fontScale, region)
                try {
                    fun stamp() = label(await(By.res("radar_frame_stamp")))
                    fun hold(milliseconds: Long) {
                        val deadline = SystemClock.elapsedRealtime() + milliseconds
                        var previous = ""
                        do {
                            assertAlive()
                            val current = stamp()
                            if (current != previous) { recording.mark("frame_stamp", current); previous = current }
                            SystemClock.sleep(80)
                        } while (SystemClock.elapsedRealtime() < deadline)
                    }
                    fun seek(fraction: Float) {
                        recording.mark("scrub_start", stamp(), fraction)
                        val track = await(By.res("radar_slider_track")).visibleBounds
                        check(device.click(track.left + (track.width() * fraction).toInt(), track.centerY()))
                        await(By.desc("Play animation"))
                        retryFreshUi("first physical seek to $fraction") {
                            continuitySeekFraction()?.let { if (abs(it - fraction) <= .03f) true else null }
                        }
                        recording.mark("seek_selected", stamp(), fraction)
                        // Selection intent is immediate. Completion is the actual painted
                        // target; keep recording the retained old frame during decode/upload.
                        retryFreshUi("selected native frame finishes painting", timeoutMs = 90_000) {
                            check(device.findObject(By.desc("Play animation")) != null &&
                                device.findObject(By.desc("Pause animation")) == null) {
                                "Playback resumed during the selected frame load"
                            }
                            if (device.findObject(By.res("radar_frame_loading")) == null) true else null
                        }
                        recording.mark("scrub_end", stamp(), fraction)
                        hold(900)
                    }
                    hold(1_000)
                    repeat(2) { round ->
                        recording.mark("play_start", stamp())
                        await(By.desc("Play animation")) { it.isEnabled }.click()
                        await(By.desc("Pause animation"))
                        val initialStamp = stamp()
                        hold(6_000)
                        check(stamp() != initialStamp) { "$layer did not advance during recorded playback" }
                        // First physical seek while playing must pause on the requested frame.
                        seek(if (round == 0) .80f else .15f)
                        recording.mark("play_end", stamp())
                        seek(if (round == 0) .20f else .70f)
                    }
                    // Explicit pause/resume cycles are recorded independently of scrub-to-pause.
                    recording.mark("play_start", stamp())
                    await(By.desc("Play animation")) { it.isEnabled }.click()
                    await(By.desc("Pause animation"))
                    hold(3_000)
                    await(By.desc("Pause animation")).click()
                    recording.mark("play_end", stamp())
                    hold(1_000)
                    recording.complete()
                } catch (failure: Throwable) {
                    recording.failed(failure)
                    throw failure
                } finally { recording.close() }
                check(device.takeScreenshot(File(output(), "$prefix-after.png")))
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("wxRadarContinuity", "$layer fontScale=$fontScale: video captured; host pixel analysis required")
                })
            } catch (failure: Throwable) {
                failures += "$layer: $failure"
                screenshot("continuity-${slug(layer)}-failure", requireRadar = false)
                reportFailure(failure, "continuity-${slug(layer)}-failure")
                // Keep independent layer coverage even when baseline playback/coverage fails.
                coldStart()
            }
        }
        File(output(), "continuity-capture-proof.json").writeText(JSONObject()
            .put("fontScale", fontScale.toDouble()).put("shardIndex", shardIndex)
            .put("shardCount", shardCount).put("failures", JSONArray(failures))
            .put("layers", JSONArray(shardLayers)).toString(2))
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }

    private fun continuitySeekFraction(): Float? {
        fun visit(node: android.view.accessibility.AccessibilityNodeInfo?): Float? {
            if (node == null) return null
            if (node.isVisibleToUser && node.viewIdResourceName == "radar_scrubber") {
                node.rangeInfo?.let { if (it.max > it.min) return (it.current - it.min) / (it.max - it.min) }
                return node.stateDescription?.toString()?.substringBefore(" percent")?.toFloatOrNull()?.div(100f)
            }
            for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
            return null
        }
        return visit(instrumentation.uiAutomation.rootInActiveWindow)
    }

    @Test
    fun allLayersRemainResponsiveOffline() {
        assumeTrue(args.getString("wxRadarLayersOffline") == "true")
        check(shell("getprop ro.kernel.qemu") == "1") { "Disposable emulator required" }
        check(context.packageManager.getApplicationInfo(target, 0).flags and
            ApplicationInfo.FLAG_DEBUGGABLE == 0) { "Actual non-debuggable preview required" }
        Configurator.getInstance().waitForIdleTimeout = 0
        val radios = mapOf("airplane" to shell("settings get global airplane_mode_on"),
            "wifi" to shell("settings get global wifi_on"),
            "data" to shell("settings get global mobile_data"))
        val failures = mutableListOf<String>()
        try {
            shell("cmd connectivity airplane-mode enable")
            shell("svc wifi disable")
            shell("svc data disable")
            SystemClock.sleep(1_000)
            coldStart()
            for (layer in shardLayers) {
                select(layer)
                val ranges = if (layer in listOf("Precip total", "Snow total")) 2 else 3
                repeat(ranges) { range ->
                    SystemClock.sleep(700)
                    assertAlive()
                    val status = device.findObjects(By.textContains("Offline")) +
                        device.findObjects(By.text("OFFLINE")) +
                        device.findObjects(By.textContains("Saved")) +
                        device.findObjects(By.textContains("unavailable")) +
                        device.findObjects(By.text("Unavailable"))
                    check(status.isNotEmpty()) { "Offline $layer must show explicit offline/saved/unavailable status" }
                    check(!await(By.desc("Play animation")).isEnabled) { "Offline $layer playback must be disabled" }
                    screenshot("offline-${slug(layer)}-$range")
                    results.put(JSONObject().put("layer", layer).put("rangeIndex", range)
                        .put("range", label(await(By.desc("Time range"))))
                        .put("offline", true).put("result", "passed"))
                    instrumentation.sendStatus(0, Bundle().apply {
                        putString("wxRadarLayer", "offline $layer ${label(await(By.desc("Time range")))}: passed")
                    })
                    await(By.desc("Time range")).click()
                }
            }
            coldStart()
            assertAlive()
        } catch (failure: Throwable) {
            failures += failure.toString()
            screenshot("offline-failure", requireRadar = false)
            reportFailure(failure, "offline-failure")
            throw failure
        } finally {
            shell("cmd connectivity airplane-mode ${if(radios["airplane"] == "1") "enable" else "disable"}")
            shell("svc wifi ${if(radios["wifi"] in listOf("1", "2")) "enable" else "disable"}")
            shell("svc data ${if(radios["data"] == "1") "enable" else "disable"}")
            saveProof(failures)
        }
    }

    private fun settle(layer: String, range: Int) {
        awaitSelected(layer)
        // Hold the initial observed/model frame before playback can race into a forecast.
        device.findObject(By.desc("Pause animation"))?.click()
        // A selected menu is not proof of a loaded layer. Require loading to finish and
        // a native map to survive long enough for grid decoding and asynchronous labels.
        val end = SystemClock.elapsedRealtime() + 90_000
        do {
            assertAlive()
            val unavailable = device.findObjects(By.textContains("unavailable"))
            check(unavailable.isEmpty()) { "$layer/$range unavailable: ${unavailable.map { it.text }}" }
            if (device.findObjects(By.text("Loading…")).isEmpty()) break
            SystemClock.sleep(200)
        } while (SystemClock.elapsedRealtime() < end)
        check(device.findObjects(By.text("Loading…")).isEmpty()) { "$layer metadata timed out" }
        device.findObject(By.desc("Pause animation"))?.click()
        SystemClock.sleep(5_000)
        assertAlive()
        check(device.findObjects(By.textContains("unavailable")).isEmpty()) { "$layer tiles unavailable" }
        check(device.findObjects(By.descContains("Last viewed area only. Alerts are not saved.")).isEmpty()) {
            "$layer still shows a saved fallback rather than live imagery"
        }
    }

    private fun verifyFrameProgress(layer: String, range: Int): JSONObject {
        fun stamp() = await(By.res("radar_frame_stamp")).text
        val initial = requireNotNull(stamp())
        val play = await(By.desc("Play animation"))
        if (!play.isEnabled) {
            // RTMA Now can honestly have only one observed frame.
            SystemClock.sleep(800)
            check(stamp() == initial) { "$layer/$range advanced with playback disabled" }
            return JSONObject().put("animated", false).put("heldStamp", initial)
        }
        play.click()
        await(By.desc("Pause animation"))
        val unique = linkedSetOf(initial)
        val series = JSONArray().put(initial)
        var previous = initial
        var changedAt = SystemClock.elapsedRealtime()
        val started = changedAt
        do {
            assertAlive()
            val current = requireNotNull(stamp())
            if (current != previous) {
                previous = current
                changedAt = SystemClock.elapsedRealtime()
                unique += current
                series.put(current)
            }
            if (unique.size >= 3) break
            check(SystemClock.elapsedRealtime() - changedAt < if (unique.size == 1) 90_000 else 25_000) {
                "$layer/$range froze during live playback: $series"
            }
            SystemClock.sleep(200)
        } while (SystemClock.elapsedRealtime() - started < 120_000)
        check(unique.size >= 3) { "$layer/$range never sustained frame advancement: $series" }
        await(By.desc("Pause animation")).click()
        await(By.desc("Play animation"))
        return JSONObject().put("animated", true).put("uniqueStamps", unique.size).put("series", series)
    }

    private fun select(label: String) {
        retryFreshUi("expand radar legend") {
            device.findObject(By.desc("Expand radar legend"))?.click()
            true
        }
        val selected = retryFreshUi("open radar layer menu") {
            val chooser = device.findObject(By.res("radar_overlay")) ?: return@retryFreshUi null
            val current = label(chooser)
            chooser.click()
            current
        }
        // Wait for an entry that cannot be the existing selected chip or the bottom tab.
        // A menu that fits the screen is not marked scrollable.
        await(By.text(layers.first { it != label && it != selected && it != "Radar" }))
        var scrolled = false
        retryFreshUi("select radar layer $label") {
            val choice = device.findObjects(By.text(label)).firstOrNull {
                it.visibleBounds.height() > 0 && it.contentDescription != "Choose radar layer" &&
                    it.visibleBounds.centerY() < device.displayHeight * .85
            }
            if (choice != null) {
                choice.click()
                true
            } else {
                if (!scrolled && device.hasObject(By.scrollable(true))) {
                    val menu = UiScrollable(UiSelector().scrollable(true)).setAsVerticalList()
                    check(menu.scrollIntoView(UiSelector().text(label))) { "Missing layer menu item $label" }
                    scrolled = true
                }
                null
            }
        }
        retryFreshUi("radar layer menu closed with $label selected", timeoutMs = 5_000) {
            // Dismissal invalidates UiObject2 instances between enumeration and inspection.
            // Retry the entire observation on stale data; never count a stale node as absent.
            val visibleItems = device.findObjects(menuItems)
                .count { it.contentDescription != "Choose radar layer" }
            val chooser = device.findObject(By.res("radar_overlay"))
            if (visibleItems <= 1 && chooser != null && label(chooser) == label) true else null
        }
    }

    private fun awaitSelected(expected: String) = await(By.res("radar_overlay")) {
        label(it) == expected
    }

    private fun label(node: UiObject2): String {
        node.text?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        // Compose exposes explicit descriptions as sibling leaves beside the visible Text.
        // Read text from the nearest clickable control, never from the entire screen.
        var control = node
        if (!control.isClickable && !control.contentDescription.isNullOrEmpty()) {
            var ancestor = control.parent
            while (ancestor != null) {
                if (ancestor.isClickable) { control = ancestor; break }
                ancestor = ancestor.parent
            }
        }
        return control.findObjects(By.text(Pattern.compile(".*\\S.*")))
            .mapNotNull { it.text?.trim()?.takeIf(String::isNotEmpty) }.distinct().joinToString(" ")
    }

    private val pages = PageSteps(device) { what, seen -> retryFreshUi(what) { if (seen()) Unit else null } }
    /** Every start opens on the weather; the plain radar lies behind the painted map, where a person chooses its [layer]. */
    private fun coldStart(layer: String = "Radar") {
        shell("am force-stop $target")
        launch()
        try {
            pages.openPlainRadar(layer)
            awaitSelected(layer)
        } catch (failure: Throwable) {
            // Artifacts are not always at hand: what stood on the glass goes into the log of the lane.
            runCatching { screenshot("cold-start-failed", requireRadar = false) }
            reportFailure(failure, "cold-start-failed")
            throw failure
        }
    }
    private fun launch() {
        context.startActivity(Intent().setComponent(ComponentName(target, "zone.disinfo.wx.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await(By.pkg(target))
    }
    private fun freshAccessibility() {
        // Live map/Compose redraws can leave UiAutomator's cached tree behind the pixels.
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.clearCache()
    }
    private fun assertAlive() {
        freshAccessibility()
        check(shell("pidof $target").isNotEmpty()) { "Preview process crashed" }
        check(device.currentPackageName == target) { "Preview left foreground: ${device.currentPackageName}" }
    }
    private fun await(selector: BySelector, matches: (UiObject2) -> Boolean = { true }): UiObject2 {
        return retryFreshUi("preview UI $selector") {
            device.findObjects(selector).firstOrNull { it.visibleBounds.height() > 0 && matches(it) }
        }
    }
    private fun <T : Any> retryFreshUi(
        description: String,
        timeoutMs: Long = 20_000,
        query: () -> T?,
    ): T {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        var staleReads = 0
        do {
            freshAccessibility()
            try {
                query()?.let { return it }
            } catch (_: StaleObjectException) {
                // Only an invalidated accessibility snapshot is retryable. Keep the original
                // deadline and reacquire every node on the next pass; do not mask assertions.
                staleReads++
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < end)
        error("Timed out waiting for $description after ${timeoutMs}ms; " +
            "stale accessibility reads=$staleReads; pid=${shell("pidof $target")}")
    }
    private fun shell(command: String) = device.executeShellCommand(command).trim()
    private fun slug(label: String) = label.lowercase().replace(Regex("[^a-z]+"), "-")
    private fun output(): File = File(requireNotNull(args.getString("additionalTestOutputDir")))
        .also { check(it.exists() || it.mkdirs()) }
    private fun screenshot(name: String, requireRadar: Boolean = true) {
        // Activity/accessibility focus can precede the first compositor frame after Home.
        SystemClock.sleep(500)
        freshAccessibility()
        if (requireRadar) {
            assertAlive()
            await(By.desc("Time range"))
        }
        SystemClock.sleep(150)
        device.takeScreenshot(File(output(), "$name.png"))
        device.dumpWindowHierarchy(File(output(), "$name.xml"))
    }
    private fun reportFailure(failure: Throwable, imageName: String) {
        emitDiagnostic("wxRadarFailure", failure.toString())
        emitDiagnostic("wxRadarHierarchy", runCatching {
            File(output(), "$imageName.xml").readText()
        }.getOrElse { "Hierarchy unavailable: $it" })
        emitDiagnostic("wxRadarLogcat", runCatching {
            shell("logcat -d -t 180").takeLast(48_000)
        }.getOrElse { "Logcat unavailable: $it" })
    }
    private fun emitDiagnostic(key: String, value: String) {
        // A missing hierarchy or oversized transaction must not suppress the other evidence.
        val parts = value.chunked(6_000).ifEmpty { listOf("") }
        parts.forEachIndexed { index, part ->
            runCatching {
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("${key}Part", "${index + 1}/${parts.size}")
                    putString(key, part)
                })
            }
        }
    }
    private fun saveProof(failures: List<String>) {
        File(output(), "radar-layers-proof.json").writeText(JSONObject()
            .put("minifiedPreview", true).put("liveServer", "https://sref.disinfo.zone")
            .put("shardIndex", shardIndex).put("shardCount", shardCount)
            .put("results", results).put("failures", JSONArray(failures)).toString(2))
    }
}
