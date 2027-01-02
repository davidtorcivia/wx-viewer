package zone.disinfo.wx.macrobenchmark

import android.content.ComponentName
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import android.os.Trace
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import java.io.File
import java.util.regex.Pattern
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Same release-like target, values, gestures and compilation mode in every A/B/A leg. */
@RunWith(AndroidJUnit4::class)
class WeatherPerformanceBenchmark {
    @get:Rule val benchmark = MacrobenchmarkRule()
    private val iterations = 3
    private val target = "zone.disinfo.wx"
    private val loadedHeroMs = mutableListOf<Double>()

    @Before
    fun configure() {
        // Animated canvases must not make accessibility queries wait for global quiescence.
        Configurator.getInstance().waitForIdleTimeout = 0
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }

    @Test
    fun cachedColdStartup() {
        benchmark.measureRepeated(
            packageName = target,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.Full(),
            iterations = iterations,
            startupMode = StartupMode.COLD,
            setupBlock = { seedFixture() },
        ) {
            val start = SystemClock.elapsedRealtimeNanos()
            startWeather()
            awaitLoadedHero()
            loadedHeroMs += (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
        }
        writeJson(
            "loaded-hero-observed.json",
            JSONObject()
                .put("metric", "launchToLoadedHeroObservedMs")
                .put(
                    "definition",
                    "Start intent through the moment the whole weather page says of itself that it is 68 degrees now; includes observation overhead",
                )
                .put("compilation", "Full AOT")
                .put("runs", JSONArray(loadedHeroMs)),
        )
    }

    /** What a finger does on the page of the weather: it turns the hours, opens the facts of one of them, and looks at the days. */
    @Test
    fun weatherHoursDetailsAndTenDays() =
        benchmark.measureRepeated(
            packageName = target,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Full(),
            iterations = iterations,
            setupBlock = { prepareWeather() },
        ) {
            repeat(3) { turnHours(forward = true) }
            repeat(2) { turnHours(forward = false) }
            turnHours(forward = true)
            traced("WxBench/back_to_now") {
                awaitObject(By.text("Now")) { it.visibleBounds.centerY() > device.displayHeight * .75 }.click()
                awaitLoadedHero()
            }
            traced("WxBench/details") {
                awaitObject(By.text("Details")).click()
                awaitObject(By.text("Close")).click()
                until("the sheet of Details to be gone") { !device.hasObject(By.text("Close")) }
            }
            traced("WxBench/tab/Ten days") {
                pages.openTab("Ten days")
                awaitObject(By.descStartsWith("Today, "))
            }
            repeat(2) { swipePage(up = true) }
            repeat(2) { swipePage(up = false) }
            pages.openTab("Weather")
            awaitLoadedHero()
        }

    @Test
    fun repeatedTabsAndPlumeScrub() =
        benchmark.measureRepeated(
            packageName = target,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Full(),
            iterations = iterations,
            setupBlock = { prepareWeather() },
        ) {
            repeat(2) {
                // Through the painted map, which stands before the plain radar.
                traced("WxBench/tab/Radar") { pages.openPlainRadar() }
                val timeline = awaitObject(By.desc("Radar frame time"))
                // Synthetic MRMS timeline exercises playback state/clock and control work, but
                // intentionally does not claim to measure live tile downloads or wind payloads.
                SystemClock.sleep(2_500)
                val r = timeline.visibleBounds
                device.click(r.left + r.width() / 4, r.centerY())
                device.click(r.left + r.width() * 3 / 4, r.centerY())
                device.findObject(By.desc("Play animation"))?.click()
                SystemClock.sleep(1_000)
                traced("WxBench/tab/Plumes") {
                    pages.openTab("Plumes")
                    until("the river of the temperature") { river()?.contains("°") == true }
                }
                scrubRiver()
                openAllCharts()
                val plume = scrollTo(By.descContains("Temperature ensemble plume"), heightDp = 250f)
                scrub(plume)
                awaitObject(By.text("Close")).click()
                until("the charts to be gone") { !device.hasObject(By.text("REFS")) }
                traced("WxBench/tab/Weather") {
                    pages.openTab("Weather")
                    awaitLoadedHero()
                }
            }
        }

    @Test
    fun minifiedMainActivitySettingsAndAlertsSmoke() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun start(className: String) {
            instrumentation.context.startActivity(
                Intent()
                    .setComponent(ComponentName(target, className))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        }
        fun hero(place: String, value: String) =
            until("the loaded hero $value after minified startup") { pages.saysNow(place, value) }
        fun chosen(label: String) =
            until("the kept setting $label to be the chosen one") {
                generateSequence(device.findObject(By.text(label))) { it.parent }.take(3)
                    .any { it.isChecked || it.isSelected }
            }
        fun choose(label: String) {
            awaitObject(By.text(label)).click()
            until("the choice of $label to shut its sheet") { !device.hasObject(By.text(label)) }
        }
        fun openDark() = awaitObject(By.textStartsWith("The page turns dark")).click()
        /** The first word of the sentence that can be chosen is the temperature, and it holds no text of its own. */
        fun openTemperature() {
            until("the temperature in the sentence of the settings") {
                device.findObject(By.textStartsWith("It is ").clickable(false))
                    ?.findObjects(By.clickable(true))
                    ?.minWithOrNull(compareBy({ it.visibleBounds.top }, { it.visibleBounds.left }))
                    ?.click() != null
            }
        }
        var smokeFailure: Throwable? = null
        try {
            device.executeShellCommand("am force-stop $target")
            start("zone.disinfo.wx.benchmark.BenchmarkFixtureActivity")
            awaitObject(By.text("Benchmark fixture ready"))
            start("zone.disinfo.wx.MainActivity")
            hero("Bozeman", "68°")
            pages.openPlainRadar()
            awaitObject(By.desc("Radar frame time"))
            pages.openTab("Plumes")
            until("the river of the temperature") { river()?.contains("°") == true }
            openAllCharts()
            awaitObject(By.descContains("Temperature ensemble plume"))
            awaitObject(By.text("Close")).click()
            until("the charts to be gone") { !device.hasObject(By.text("REFS")) }
            pages.openTab("Weather")
            hero("Bozeman", "68°")
            awaitObject(By.desc("Settings")).click()
            openTemperature()
            choose("Celsius")
            openDark()
            choose("Always")
            awaitObject(By.text("Close")).click()
            device.executeShellCommand("am force-stop $target")
            start("zone.disinfo.wx.MainActivity")
            hero("Bozeman", "20°")
            awaitObject(By.desc("Settings")).click()
            awaitObject(By.textStartsWith("It is 20°C in Bozeman"))
            awaitObject(By.text("The page turns dark always."))
            openTemperature()
            chosen("Celsius")
            choose("Celsius")
            openDark()
            chosen("Always")
            choose("Always")
            device.takeScreenshot(File(outputDirectory(), "minified-smoke-settings-dark.png"))
            awaitObject(By.text("Close")).click()
            pages.openTab("Alerts")
            awaitObject(By.text("Alerts are off.")) { it.visibleBounds.centerY() < device.displayHeight / 2 }
            awaitObject(By.text("All alerts")).click()
            awaitObject(By.text("Weather notifications"))
            device.takeScreenshot(File(outputDirectory(), "minified-smoke-alerts.png"))
        } catch (failure: Throwable) {
            smokeFailure = failure
            runCatching { captureFailure(device, "minified-smoke-failure") }
                .exceptionOrNull()
                ?.let(failure::addSuppressed)
            throw failure
        } finally {
            try {
                start("zone.disinfo.wx.benchmark.BenchmarkFixtureActivity")
                awaitObject(By.text("Benchmark fixture ready"))
                device.pressHome()
            } catch (cleanupFailure: Throwable) {
                runCatching { captureFailure(device, "minified-smoke-cleanup-failure") }
                    .exceptionOrNull()
                    ?.let(cleanupFailure::addSuppressed)
                val primary = smokeFailure
                if (primary != null) primary.addSuppressed(cleanupFailure) else throw cleanupFailure
            }
        }
    }

    private fun MacrobenchmarkScope.seedFixture() {
        killProcess()
        startActivityAndWait(
            Intent()
                .setComponent(
                    ComponentName(
                        target,
                        "zone.disinfo.wx.benchmark.BenchmarkFixtureActivity",
                    )
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        awaitObject(By.text("Benchmark fixture ready"))
    }

    private fun MacrobenchmarkScope.prepareWeather() {
        seedFixture()
        startWeather()
        awaitLoadedHero()
    }

    private fun MacrobenchmarkScope.startWeather() =
        startActivityAndWait(
            Intent()
                .setComponent(ComponentName(target, "zone.disinfo.wx.MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val pages = PageSteps(device, ::until)

    private fun until(what: String, seen: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 15_000
        do {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
            // Pages move, and what was read of them a moment ago can be gone. Then it is read anew.
            val matched = try { seen() } catch (_: StaleObjectException) { false }
            if (matched) return
            SystemClock.sleep(25)
        } while (SystemClock.elapsedRealtime() < end)
        error("Required benchmark UI is missing: $what")
    }

    /** The loading shell says no degrees, so it is no result. */
    private fun awaitLoadedHero() =
        until("the cached 68-degree hero of Bozeman") { pages.saysNow("Bozeman", "68°") }

    private fun awaitObject(selector: BySelector, matches: (UiObject2) -> Boolean = { true }): UiObject2 {
        var found: UiObject2? = null
        until("$selector") {
            found = device.findObjects(selector).firstOrNull { it.visibleBounds.height() > 0 && matches(it) }
            found != null
        }
        return requireNotNull(found)
    }

    /** One stroke over the picture, held before it lifts, so that it is a stroke and not a throw. The hour must change with it. */
    private fun turnHours(forward: Boolean) {
        val before = pages.weatherOf("Bozeman")
        val y = (device.displayHeight * .45).toInt()
        val right = Point((device.displayWidth * .85).toInt(), y)
        val left = Point((device.displayWidth * .15).toInt(), y)
        val (from, to) = if (forward) right to left else left to right
        gestureSegment("hours_turn", "Weather", if (forward) "forward" else "back") {
            check(device.swipe(arrayOf(from, to, to, to), 20)) { "The stroke could not be made" }
        }
        var last: String? = null
        until("another hour than \"$before\", and at rest, after a stroke") {
            val now = pages.weatherOf("Bozeman")
            (now != null && now != before && now == last).also { last = now }
        }
    }

    /** What the river of the plumes says of the hour that is read: its name, the degrees, and from where to where they may go. */
    private fun river() = pages.state { it.contentDescription?.toString() == "Hour" }

    /** A finger goes along the hours of the river and back. What is read must change each time. */
    private fun scrubRiver() {
        // A quick finger beside the line of the hours turns to the next river. So a tap lays the line down first. The last
        // stroke ends elsewhere than the tap, for the page keeps the hour and the second visit must see it change as well.
        val b = awaitObject(By.desc("Hour")).visibleBounds
        val y = b.top + b.height() / 2
        val quarter = Point(b.left + b.width() / 4, y)
        val middle = Point(b.centerX(), y)
        val threeQuarters = Point(b.right - b.width() / 4, y)
        var read = river()
        fun changed(what: String) {
            until("another hour than \"$read\" after $what") { river().let { it != null && it != read } }
            read = river()
        }
        check(device.click(quarter.x, quarter.y))
        changed("a tap on the river")
        for ((from, to, direction) in listOf(Triple(quarter, threeQuarters, "forward"), Triple(threeQuarters, middle, "reverse"))) {
            gestureSegment("held_scrub", "river", direction) {
                check(device.swipe(arrayOf(from, from, from, to, to), 25)) { "The river could not be stroked" }
            }
            changed(direction)
        }
    }

    private fun openAllCharts() =
        traced("WxBench/all_charts") {
            awaitObject(By.text("All charts")).click()
            until("the heading and the model of all charts") {
                device.hasObject(By.text("REFS")) &&
                    device.findObjects(By.text("Plumes")).any {
                        it.visibleBounds.height() > 0 && it.visibleBounds.centerY() < device.displayHeight / 2
                    }
            }
        }

    private fun MacrobenchmarkScope.scrollTo(
        selector: BySelector,
        heightDp: Float = 0f,
        heightPx: Int? = null,
    ): UiObject2 =
        traced("WxBench/seek/full_plume") {
            val density =
                InstrumentationRegistry.getInstrumentation()
                    .context
                    .resources
                    .displayMetrics
                    .density
            val targetTop = (device.displayHeight * .30).toInt()
            val attempts = JSONArray()
            var direction = -1
            var priorFingerprint: String? = null
            var stalled = 0
            val proof =
                JSONObject()
                    .put("selector", selector.toString())
                    .put("startElapsedRealtimeNanos", SystemClock.elapsedRealtimeNanos())
                    .put("attempts", attempts)
            try {
                repeat(16) { attempt ->
                    val node = device.findObject(selector)
                    val state = JSONObject().put("attempt", attempt)
                    attempts.put(state)
                    if (node != null) {
                        val b = node.visibleBounds
                        val fullHeight = heightPx ?: (heightDp * density).roundToInt()
                        val viewport = scrollViewport(node)
                        val readout = plumeTimeNear(b, viewport)
                        state
                            .put("bounds", b.toShortString())
                            .put("viewport", viewport.toShortString())
                            .put("expectedHeight", fullHeight)
                            .put("readout", readout)
                        if (
                            b.height() >= fullHeight - 3 &&
                                viewport.contains(b) &&
                                readout != null
                        ) {
                            proof.put("result", "passed")
                            return@traced node
                        }
                        val delta =
                            (targetTop - b.top).coerceIn(
                                -device.displayHeight / 3,
                                device.displayHeight / 3,
                            )
                        state.put("scrollDelta", delta)
                        if (delta != 0) scrollPageBy(delta, selector.toString())
                    } else {
                        val plots = device.findObjects(By.descContains("ensemble plume"))
                        val plotDescriptions = plots.map { it.contentDescription }
                        val labels =
                            device
                                .findObjects(By.clazz("android.widget.TextView"))
                                .filter {
                                    it.visibleBounds.centerY() in
                                        device.displayHeight / 5..device.displayHeight * 4 / 5
                                }
                                .take(8)
                                .map { "${it.text}:${it.visibleBounds.toShortString()}" }
                        val fingerprint =
                            plots.joinToString {
                                "${it.contentDescription}:${it.visibleBounds.toShortString()}"
                            } + labels.joinToString()
                        stalled = if (fingerprint == priorFingerprint) stalled + 1 else 0
                        priorFingerprint = fingerprint
                        // The fixed dry fixture puts Temperature before precipitation/wind.
                        // A restored later section must be searched upward, not pushed to the end.
                        if (
                            plotDescriptions.any {
                                it.startsWith("Total Precipitation ensemble plume") ||
                                    it.startsWith("3-Hour Precipitation ensemble plume") ||
                                    it.startsWith("10m Wind Speed ensemble plume")
                            }
                        )
                            direction = 1
                        else if (stalled >= 2) {
                            direction = -direction
                            stalled = 0
                        }
                        state
                            .put("visiblePlots", JSONArray(plotDescriptions))
                            .put("visibleLabels", JSONArray(labels))
                            .put("searchDirection", direction)
                        scrollPageBy(direction * device.displayHeight / 3, selector.toString())
                    }
                    SystemClock.sleep(100)
                }
                proof.put("result", "failed")
                captureFailure(device, "chart-not-visible")
                error("Complete chart did not enter viewport: $selector")
            } finally {
                proof.put("endElapsedRealtimeNanos", SystemClock.elapsedRealtimeNanos())
                File(outputDirectory(), "chart-seeks.jsonl").appendText(proof.toString() + "\n")
            }
        }

    private fun scrollViewport(node: UiObject2): Rect {
        var ancestor = node.parent
        while (ancestor != null) {
            if (ancestor.isScrollable) return ancestor.visibleBounds
            ancestor = ancestor.parent
        }
        error("Chart has no accessible scrolling viewport")
    }

    private fun MacrobenchmarkScope.plumeTimeNear(chart: Rect, viewport: Rect): String? {
        val time = Pattern.compile("(?i)(mon|tue|wed|thu|fri|sat|sun)\\s+\\d{1,2}:\\d{2}\\s*[ap]m")
        return device
            .findObjects(By.text(time))
            .filter {
                val readout = it.visibleBounds
                viewport.contains(readout) &&
                    readout.height() > 0 &&
                    readout.bottom <= chart.top + 40 &&
                    chart.top - readout.bottom < 350
            }
            .maxByOrNull { it.visibleBounds.bottom }
            ?.text
    }

    private fun MacrobenchmarkScope.scrollPageBy(delta: Int, selector: String) {
        val x = (device.displayWidth / 50).coerceAtLeast(2)
        val start = Point(x, (device.displayHeight * .60).toInt())
        val end = Point(x, start.y + delta)
        gestureSegment("seek_scroll", selector, if (delta < 0) "up" else "down") {
            check(device.swipe(arrayOf(start, end, end, end), 20)) { "Page swipe injection failed" }
        }
    }

    private fun MacrobenchmarkScope.swipePage(up: Boolean) {
        val high = (device.displayHeight * .25).toInt()
        val low = (device.displayHeight * .8).toInt()
        // The finger rests before it lifts, so that nothing is flung. Where all ten days fit on the glass they stay where they are.
        val x = device.displayWidth / 2
        val start = Point(x, if (up) low else high)
        val end = Point(x, if (up) high else low)
        gestureSegment("vertical_scroll", "Ten days", if (up) "up" else "down") {
            check(device.swipe(arrayOf(start, end, end, end), 20)) { "Page swipe injection failed" }
        }
    }

    private fun MacrobenchmarkScope.scrub(node: UiObject2) {
        var b = node.visibleBounds
        val chartSelector = By.descContains(node.contentDescription.substringBefore("."))
        fun pathFor(b: Rect): List<Point> =
            listOf(
                Point(b.left + b.width() / 5, b.centerY()),
                Point(b.right - b.width() / 5, b.centerY()),
            )
        fun gesture(points: List<Point>, direction: String) {
            val first = points.first()
            // Two stationary segments are >=240ms in UIAutomator2.3 (24×5ms each),
            // activating the baseline180ms recognizer before identical reversals.
            val motion =
                listOf(first, first, first) +
                    points.drop(1) +
                    points.asReversed().drop(1) +
                    points.drop(1)
            gestureSegment("held_scrub", "full_plume", direction) {
                check(device.swipe(motion.toTypedArray(), 25)) { "Chart gesture injection failed" }
            }
        }
        fun current(): String? = plumeTimeNear(b, scrollViewport(awaitObject(chartSelector)))
        fun observed(previous: String?): String {
            val deadline = SystemClock.elapsedRealtime() + 2_000
            do {
                val value = current()
                if (value != null && value != previous) return value
                SystemClock.sleep(25)
            } while (SystemClock.elapsedRealtime() < deadline)
            error(
                "Held gesture did not change selected chart time: previous=$previous current=${current()} bounds=$b"
            )
        }
        val path = pathFor(b)
        val proof =
            JSONObject()
                .put("probe", "plume visible timestamp")
                .put("bounds", b.toShortString())
                .put("path", JSONArray(path.map { "${it.x},${it.y}" }))
        try {
            val before = current()
            proof.put("before", before)
            gesture(path, "forward")
            val first = observed(before)
            proof.put("first", first)
            b = scrollTo(chartSelector, heightPx = b.height()).visibleBounds
            val reversePath = pathFor(b).asReversed()
            proof
                .put("reverseBounds", b.toShortString())
                .put("reversePath", JSONArray(reversePath.map { "${it.x},${it.y}" }))
            gesture(reversePath, "reverse")
            val second = observed(first)
            proof.put("second", second)
            check(first != second) {
                "Chart time did not change across opposite held drags: $first"
            }
            appendSelectionProof(proof.put("result", "passed"))
        } catch (failure: Throwable) {
            proof
                .put("result", "failed")
                .put("current", current())
                .put("failure", failure.toString())
            appendSelectionProof(proof)
            captureFailure(device, "scrub-selection-failure")
            throw failure
        }
    }

    private inline fun <T> traced(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }

    private inline fun <T> gestureSegment(
        kind: String,
        selector: String,
        direction: String,
        block: () -> T,
    ): T {
        val start = SystemClock.elapsedRealtimeNanos()
        try {
            val label =
                if (kind == "held_scrub") "$kind/$selector/$direction" else "$kind/$direction"
            return traced("WxBench/$label") { block() }
        } finally {
            val end = SystemClock.elapsedRealtimeNanos()
            // These delimit input injection, not input-to-present latency or frame ACKs.
            File(outputDirectory(), "gesture-segments.jsonl")
                .appendText(
                    JSONObject()
                        .put("kind", kind)
                        .put("selector", selector)
                        .put("direction", direction)
                        .put("startElapsedRealtimeNanos", start)
                        .put("endElapsedRealtimeNanos", end)
                        .toString() + "\n"
                )
        }
    }

    private fun appendSelectionProof(proof: JSONObject) {
        File(outputDirectory(), "scrub-selections.jsonl").appendText(proof.toString() + "\n")
    }

    private fun captureFailure(device: UiDevice, name: String) {
        val uniqueName = "$name-${SystemClock.elapsedRealtime()}"
        device.takeScreenshot(File(outputDirectory(), "$uniqueName.png"))
        device.dumpWindowHierarchy(File(outputDirectory(), "$uniqueName.xml"))
    }

    private fun outputDirectory(): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val supplied = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        val directory =
            supplied?.let(::File)
                ?: instrumentation.context.externalMediaDirs.firstOrNull { it != null }
                ?: error("Benchmark output directory is unavailable")
        check(directory.exists() || directory.mkdirs())
        return directory
    }

    private fun writeJson(name: String, data: JSONObject) {
        File(outputDirectory(), name).writeText(data.toString(2))
    }
}
