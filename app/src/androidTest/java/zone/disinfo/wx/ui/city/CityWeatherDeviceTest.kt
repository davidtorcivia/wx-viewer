package zone.disinfo.wx.ui.city

import android.accessibilityservice.AccessibilityService
import android.app.UiAutomation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import zone.disinfo.wx.MainActivity
import zone.disinfo.wx.WxViewModel
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.DisplayCache
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.SettingsStore
import zone.disinfo.wx.data.WeatherRepository
import zone.disinfo.wx.data.forecastCacheKey
import zone.disinfo.wx.deviceArtifactDirectory
import zone.disinfo.wx.forecastFixture
import zone.disinfo.wx.resetDisplayFixtureCaches

/**
 * The app itself, opened at a place that has a city: its living picture, the page around it, and the ways to other pages and back. The forecast is made up and lies there as the last
 * one of a server that does not exist, so no network is needed. The page is touched as a finger touches it and read where TalkBack reads it; every wait is for a state, never for a time.
 * In the press lane.
 */
@RunWith(AndroidJUnit4::class)
class CityWeatherDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val glass: UiAutomation get() = instrumentation.uiAutomation

    private val server = "https://city-page-e2e.invalid"
    private val boston = Place("city-page-boston", "Boston, MA", 42.355, -71.07)
    /** Another city. */
    private val far = Place("city-page-far", "Los Angeles, CA", 34.052, -118.244)
    /** No city is near: it has the page of its land. */
    private val desert = Place("city-page-desert", "Marfa, TX", 30.309, -104.021)
    private var before: AppSettings? = null
    private var scale = ""

    @get:Rule
    val test = TestName()

    @Before
    fun onlyInThePressLane() {
        assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")
        upright()
        scale = shell("settings get global animator_duration_scale")
        shell("settings put global animator_duration_scale 1")
        before = SettingsStore(context).load()
        SettingsStore(context).save(AppSettings(serverUrl = server, places = listOf(boston, far, desert), paintedMap = true))
        // The page shows once that it can be turned; here nobody but the finger turns it.
        context.getSharedPreferences("city_page", Context.MODE_PRIVATE).edit().putBoolean("nodded", true).commit()
        DisplayCache.initialize(context)
        resetDisplayFixtureCaches()
    }

    @After
    fun asBefore() {
        val settings = before ?: return
        // Let go before it stands upright, it stays as it lies.
        upright()
        glass.setRotation(UiAutomation.ROTATION_UNFREEZE)
        shell("settings put global animator_duration_scale ${scale.toFloatOrNull() ?: 1}")
        SettingsStore(context).save(settings)
        resetDisplayFixtureCaches()
    }

    /** Holds the glass upright. Left to its sensor, the emulator once lay on its side through a whole test, and then the last of Ten days hangs beyond the edge.
     * A test before this one that lets the glass go may have it turn a moment later, so once is not enough: it must stay upright for a while. */
    private fun upright() {
        var still = 0
        await("the glass does not stand upright") {
            still = if (rotation() == Surface.ROTATION_0) still + 1 else 0
            if (still <= 1) glass.setRotation(UiAutomation.ROTATION_FREEZE_0)
            still > STILL
        }
    }

    private fun rotation() = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation

    // What the tests do

    @Test
    fun aFingerTurnsTheHoursOfBostonAndThenItsDays() = app {
        val now = saysNow()
        assertTrue("no temperature in: $now", '°' in now || "degrees" in now)
        printed()
        look("now")
        val wide = room().width()
        val high = room().height()
        stroke(wide * .8f, high * .5f, wide * .25f, high * .5f)
        await("the page does not turn") { stop() > 0 }
        val at = rested()
        assertNotEquals("another hour says the same", now, saysNow())
        look("turned")
        stroke(wide * .25f, high * .5f, wide * .8f, high * .5f)
        await("it does not turn back") { rested() < at }
        // The far end of the strip is the last day; from there one stroke is one day.
        press(TEN)
        val days = days()
        press(days.last())
        // While Ten days goes the hours are not there yet.
        await("the last day is not reached") { hours()?.rangeInfo?.let { it.current == it.max } == true }
        val last = rested()
        Thread.sleep(1500)
        look("last-day")
        stroke(wide * .3f, high * .5f, wide * .75f, high * .5f)
        await("the day before does not come") { rested() == last - 1 }
        press(NOW)
        await("Now does not lead back") { rested() == 0 }
        assertTrue("the page of Now says ${saysNow()}", saysNow().isNotEmpty())
    }

    @Test
    fun detailsAndTenDaysOpenAndClose() = app {
        val wide = room().width()
        val high = room().height()
        saysNow()
        stroke(wide * .7f, high * .5f, wide * .7f, high * .15f)
        await("a stroke up does not open Details, or its word does not say Close") { isDetails(true) }
        look("details")
        glass.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        await("Back does not close Details, or its word still says Close") { isDetails(false) }
        assertEquals("Back has left the hour", 0, rested())

        press(DETAILS)
        await("the word does not open Details") { isDetails(true) }
        press(CLOSE)
        await("its Close does not close Details") { isDetails(false) }

        press(TEN)
        val days = days()
        assertTrue("only $days", days.size in 7..10)
        assertEquals("a day hangs there twice", days.size, days.distinct().size)
        printed()
        Thread.sleep(3000)
        look("ten-days")
        // The foot stays, and its first word leads back.
        press(WEATHER)
        await("Weather does not close Ten days") { hours() != null }
        press(TEN)
        days()
        glass.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        await("Back does not close Ten days") { hours() != null }
        assertEquals(0, rested())
    }

    @Test
    fun fromRadarOnePageComesBackAndAnotherCityHasItsOwn() = app { app ->
        saysNow()
        printed()
        stroke(room().width() * .8f, room().height() * .5f, room().width() * .3f, room().height() * .5f)
        await("the page does not turn") { stop() > 0 }
        val at = rested()
        press("Radar")
        // Now the map has the chip.
        await("the painted map does not come") { hours() == null && find { it.contentDescription?.toString()?.startsWith("Sources, other maps") == true } != null }
        look("radar")
        glass.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        await("Back does not lead home from Radar") { hours() != null }
        assertEquals("the hour that was looked at", at, rested())
        // Its press was only resting, so the log tells of no first picture. But its window is a new one, and has a picture only if the press gave it one.
        await("the city is not printed again", 180) { isPrinted(app) }
        look("back-from-radar")
        app.moveToState(Lifecycle.State.CREATED)
        app.moveToState(Lifecycle.State.RESUMED)
        await("the city is not printed again after the app was out of sight", 180) { isPrinted(app) }
        assertEquals("the hour that was looked at", at, rested())
        look("back-from-the-background")
        val back = prints()

        goTo(far.name.substringBefore(','))
        await("Los Angeles is not printed") { prints() > back }
        called = far.name.substringBefore(',')
        assertTrue("Los Angeles says nothing", saysNow().isNotEmpty())
        assertEquals("another place does not begin at Now", 0, rested())
        look("another-place")
        goTo("Boston")
        called = "Boston"
        await("Boston does not come back") { hours() != null }
        assertTrue("Boston says nothing", saysNow().isNotEmpty())
    }

    /** Nobody waits for the press a second time: a copy of what it printed is there with the page. */
    @Test
    fun whatWasPrintedOnceIsThereAtOnceTheNextTime() {
        fun remembered() = shell("logcat -d -T ${begun / 1000}.${(begun % 1000).toString().padStart(3, '0')} -s SeenPicture:I").lines().count { "a remembered picture" in it }
        val folder = File(context.cacheDir, "seen").also { it.deleteRecursively() }
        app {
            saysNow()
            printed()
            await("no copy of the print is kept", 180) { folder.walk().any { it.isFile && !it.name.endsWith(".new") } }
        }
        app {
            await("the page does not begin with it") { remembered() > 0 }
            saysNow()
            look("remembered")
            printed()
        }
    }

    /** Far from every city: the same page round the land of the place, with the same doors. */
    @Test
    fun aPlaceWithoutACityHasItsLandAndAllThatACityHas() = app {
        saysNow()
        printed()
        val prints = prints()
        goTo(desert.name.substringBefore(','))
        called = desert.name.substringBefore(',')
        val now = saysNow()
        assertTrue("no temperature in: $now", '°' in now || "degrees" in now)
        printed(prints)
        look("land")
        val wide = room().width()
        val high = room().height()
        stroke(wide * .8f, high * .5f, wide * .25f, high * .5f)
        await("the page does not turn") { stop() > 0 }
        rested()
        assertNotEquals("another hour says the same", now, saysNow())
        look("land-turned")
        press(TEN)
        val days = days()
        assertTrue("only $days", days.size in 7..10)
        Thread.sleep(3000)
        look("land-days")
        press(days.last())
        await("the last day is not reached") { hours()?.rangeInfo?.let { it.current == it.max } == true }
        press(NOW)
        await("Now does not lead back") { rested() == 0 }
        press(DETAILS)
        await("the word does not open Details") { isDetails(true) }
        press(CLOSE)
        await("its Close does not close Details") { isDetails(false) }
        goTo("Boston")
        called = "Boston"
        saysNow()
    }

    @Test
    fun withoutAForecastThereIsThePictureAndThePhoneMayTurn() = app(isTold = false) { app ->
        await("no page") { page() != null }
        printed()
        // Nobody answers: the page says so, invents nothing, and offers to try again.
        var says = emptyList<String>()
        await("it does not say that there is no forecast") {
            // Read down to the foot, or what must not be there could be missed.
            says = everything()
            says.containsAll(listOf("Boston", "Try again", "Radar", "Plumes", "Alerts"))
        }
        assertTrue("a temperature that nobody forecast: $says", says.none { Regex("-?\\d+°").containsMatchIn(it) })
        // One hour of which nothing is known: nothing to turn, no value, and no way to what would be empty.
        val page = checkNotNull(page())
        assertNull("hours that nobody forecast", page.rangeInfo)
        assertEquals("more than anybody knows", "Now.", AccessibilityNodeInfoCompat.wrap(page).stateDescription?.toString())
        assertEquals("ways to nothing", emptyList<String>(), says.filter { it == DETAILS || it == TEN })
        look("no-forecast")
        // The turned page is a new one, and asks again: then there is a forecast, and hours to turn. While the first asking still runs, for the warnings or the rain, it would only wait for that.
        val asking = asking(app)
        await("the first asking does not end", 90) { !asking.isActive }
        save(boston)
        assertTrue("the glass does not turn", glass.setRotation(UiAutomation.ROTATION_FREEZE_90))
        await("the page does not turn with the phone", 60) { context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && hours() != null && room().let { it.width() > it.height() && it.width() < it.height() * 3 } }
        val now = saysNow()
        assertTrue("no temperature in: $now", '°' in now || "degrees" in now)
        printed(1)
        Thread.sleep(1500)
        look("sideways")
        for (sign in listOf("Boston", "Settings", "Radar", "Plumes", "Alerts")) assertTrue("$sign is not on the glass", find { it.isCalled(sign) } != null)
        // The bar of the phone stands at the side now, and no door of the page may lie under it: Close once did, and led Home.
        press(DETAILS)
        await("the word does not open Details on a phone on its side") { isDetails(true) }
        look("sideways-details")
        press(CLOSE)
        await("its Close does not close Details on a phone on its side") { isDetails(false) }
    }

    // The app

    private fun save(vararg places: Place) = runBlocking {
        val body = forecastFixture(instrumentation.context).toString().toByteArray()
        for (p in places) DisplayCache.write("forecast", forecastCacheKey(server, p), body)
        WeatherRepository.clearMemoryCache()
    }

    private fun app(isTold: Boolean = true, what: (ActivityScenario<MainActivity>) -> Unit) {
        if (isTold) save(boston, far, desert)
        // The log is not wiped: the lane reads the times of all tests out of it at the end.
        begun = System.currentTimeMillis()
        ActivityScenario.launch(MainActivity::class.java).use { app ->
            try {
                // The launcher stands upright whatever the glass does; only now can one see how the app lies.
                upright()
                what(app)
            } catch (e: Throwable) {
                runCatching(::tell).onFailure { Log.i(TAG, "cannot tell more: $it") }
                throw e
            }
        }
    }

    /** All that the app asks for the place at once; the page may say long before its end that there is no forecast. */
    private fun asking(app: ActivityScenario<MainActivity>): Job {
        var job: Job? = null
        app.onActivity {
            job = WxViewModel::class.java.getDeclaredField("loadJob").run {
                isAccessible = true
                get(ViewModelProvider(it)[WxViewModel::class.java]) as Job?
            }
        }
        return checkNotNull(job)
    }

    // The page, as TalkBack finds it

    private fun find(isIt: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? = nodes().firstOrNull(isIt)

    private fun all(isIt: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> = nodes().filter(isIt).toList()

    /**
     * What is on the glass now, and never what was there a moment ago. This connection keeps what it has read until the page tells that it has changed, and Compose tells it only to services
     * that people have switched on, which are switched off while a test is connected. So a word deep in the page can stay the old one here. Most likely that is why Close was once still read
     * after Details had been shut; it was seen in a model of the connection, not on the device.
     */
    private fun nodes(): Sequence<AccessibilityNodeInfo> = sequence {
        val canForget = Build.VERSION.SDK_INT >= 34
        if (canForget) glass.clearCache()
        suspend fun SequenceScope<AccessibilityNodeInfo>.search(node: AccessibilityNodeInfo) {
            if (!canForget && !node.refresh()) return
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { search(it) }
        }
        glass.rootInActiveWindow?.let { search(it) }
    }

    private fun AccessibilityNodeInfo.isCalled(name: String) = text?.toString() == name || contentDescription?.toString() == name

    private fun everything() = nodes().mapNotNull { (it.text ?: it.contentDescription)?.toString() }.toList()

    /** Whether Details is open, or shut, with its facts and with its word in the foot. What is asked for is always there, so a glass with nothing on it is neither. */
    private fun isDetails(open: Boolean): Boolean = everything().let { (if (open) CLOSE else DETAILS) in it && (if (open) DETAILS else CLOSE) !in it && ("Wind" in it) == open }

    /** The page of Boston; the name in the row of places is a text. The old page has nothing that is called so. */
    private fun page(): AccessibilityNodeInfo? = find { it.contentDescription?.toString() == called }

    /** Whose page is looked for. */
    private var called = "Boston"

    /** The hours of the page, one thing with a value. As long as there is no forecast it has none. */
    private fun hours(): AccessibilityNodeInfo? = find { it.rangeInfo != null && it.contentDescription?.toString() == called }

    private fun stop(): Int = hours()?.rangeInfo?.current?.toInt() ?: -1

    /** The number of the stop when the page has come to rest. */
    private fun rested(): Int {
        var last = -1
        var same = 0
        await("the page does not rest") {
            val at = stop()
            same = if (at >= 0 && at == last) same + 1 else 0
            last = at
            same >= 6
        }
        return last
    }

    /** What the page says of the hour that it stands at, as one sentence. */
    private fun saysNow(): String {
        var says = ""
        await("the page says nothing", 90) {
            says = hours()?.let { AccessibilityNodeInfoCompat.wrap(it).stateDescription?.toString() }.orEmpty()
            says.isNotEmpty()
        }
        return says
    }

    private fun room(): Rect = Rect().also { room ->
        // Between two activities there is none.
        await("nothing is on the glass") { glass.rootInActiveWindow?.getBoundsInScreen(room) != null }
    }

    /** What the phone leaves to the page: all but its bar with Back and Home, which lies below, or at one side when it is turned. */
    private fun clear(): Rect {
        if (Build.VERSION.SDK_INT < 30) return room()
        val window = context.getSystemService(WindowManager::class.java).maximumWindowMetrics
        val bars = window.windowInsets.getInsets(WindowInsets.Type.navigationBars())
        return Rect(window.bounds).apply { left += bars.left; right -= bars.right; bottom -= bars.bottom }
    }

    /** What the prints of Ten days are called, from today on. */
    private fun days(): List<String> {
        var days = emptyList<String>()
        await("Ten days does not open") {
            days = all { it.isClickable && it.contentDescription?.contains("high") == true }.map { it.contentDescription.toString() }
            days.isNotEmpty()
        }
        return days
    }

    /** The name of the place opens all places; there [name] is touched. */
    private fun goTo(name: String) {
        // The print is called so too, for those who cannot see it; only at the head it is written.
        press(called) { it.text?.toString() == called }
        await("the wall of places does not open") { find { it.isCalled("Arrange the wall") } != null || find { it.isCalled(name) } != null }
        press(name)
    }

    private fun press(name: String, isIt: (AccessibilityNodeInfo) -> Boolean = { it.isCalled(name) }) {
        var room = Rect()
        await("$name is not on the page") {
            // In the foot the words are parts of their links.
            val found = find { isIt(it) && it.isVisibleToUser }
            found?.getBoundsInScreen(room)
            found != null && !room.isEmpty
        }
        // A sheet that is still on its way is touched where it rests, and never on the bar of the phone: there lies Home.
        val clear = clear()
        var same = 0
        await("$name does not come to rest clear of the bar of the phone") {
            val was = Rect(room)
            Thread.sleep(200)
            find { isIt(it) && it.isVisibleToUser }?.getBoundsInScreen(room)
            same = if (room == was) same + 1 else 0
            same >= 2 && clear.contains(room.centerX(), room.centerY())
        }
        stroke(room.exactCenterX(), room.exactCenterY(), room.exactCenterX(), room.exactCenterY())
    }

    // The press tells in the log what it has printed

    private var begun = 0L

    /** Only what the log holds from this app's start on: it is a ring, so lines of before may go while one waits. */
    private fun prints() = shell("logcat -d -T ${begun / 1000}.${(begun % 1000).toString().padStart(3, '0')} -s CityPress:I SheetPress:I").lines().count { "the first picture after" in it || " lives after " in it }

    /** Whether the window of the print has a picture, and one of many colours. */
    private fun isPrinted(app: ActivityScenario<MainActivity>): Boolean {
        var window: SurfaceView? = null
        app.onActivity {
            fun all(v: View): List<View> = listOf(v) + (v as? ViewGroup)?.children?.flatMap(::all)?.toList().orEmpty()
            window = all(it.window.decorView).filterIsInstance<SurfaceView>().firstOrNull { w -> w.isShown && w.holder.surface.isValid && w.width > 0 }
        }
        val from = window ?: return false
        val copy = Bitmap.createBitmap(from.width / 4, from.height / 4, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        // The window may go between the two lines; then the next asking finds the one that came after it.
        runCatching { PixelCopy.request(from, copy, { result = it; done.countDown() }, Handler(Looper.getMainLooper())) }.onFailure { return false }
        if (!done.await(10, TimeUnit.SECONDS) || result != PixelCopy.SUCCESS) return false
        val dots = IntArray(copy.width * copy.height).also { copy.getPixels(it, 0, copy.width, 0, 0, copy.width, copy.height) }
        return dots.distinct().size > 50
    }

    private fun printed(more: Int = 0) = await("the press does not print", 180) { prints() > more }

    // Fingers, pictures and waiting

    private fun stroke(x: Float, y: Float, toX: Float, toY: Float) {
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let {
            it.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue("the finger does not reach the glass", glass.injectInputEvent(it, true))
            it.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, x, y)
        if (x != toX || y != toY) for (i in 1..14) {
            Thread.sleep(14)
            touch(MotionEvent.ACTION_MOVE, x + (toX - x) * i / 14, y + (toY - y) * i / 14)
        }
        touch(MotionEvent.ACTION_UP, toX, toY)
    }

    private fun look(name: String): Bitmap? {
        val b = glass.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        File(deviceArtifactDirectory(context), "page-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    // What a failed test leaves behind. Often only the log of the lane can be read, so it is all in there; the lane prints the small picture

    private fun tell() {
        val name = "failed-${test.methodName}"
        look(name)?.let { b ->
            val small = Bitmap.createScaledBitmap(b, SMALL, b.height * SMALL / b.width, true)
            File(deviceArtifactDirectory(context), "page-$name.jpg").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 60, it) }
        }
        fun say(what: String, all: () -> Any?) = Log.i(TAG, "${test.methodName}, $what: ${runCatching(all).getOrElse { it }}".take(LINE))
        // A word that is in one of these two and not in the other is most likely a fault of the reading, not of the page.
        say("on the page as it is read here") { everything() }
        say("on the page as the page itself has it", ::itself)
        say("the glass") { "turned by ${rotation() * 90} degrees, page ${room()}" }
        say("hours") { page()?.let { "${it.rangeInfo?.run { "$min to $max at $current" }}, ${AccessibilityNodeInfoCompat.wrap(it).stateDescription}" } }
    }

    /** The sheets that stand on the page, each with its place, and all its words: straight from the page and not by way of a connection. */
    private fun itself(): String {
        var says = "the app does not answer"
        val asked = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            says = runCatching {
                fun compose(v: View): List<ViewRootForTest> = if (v is ViewRootForTest) listOf(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { compose(g.getChildAt(it)) } }.orEmpty()
                fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).joinToString { activity ->
                    val nodes = compose(activity.window.decorView).flatMap { all(it.semanticsOwner.unmergedRootSemanticsNode) }
                    val sheets = nodes.mapNotNull { n -> n.config.getOrNull(SemanticsProperties.PaneTitle)?.let { "$it at ${n.boundsInRoot}" } }
                    "sheets $sheets, words ${nodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }}"
                }
            }.getOrElse { "$it" }
            asked.countDown()
        }
        asked.await(10, TimeUnit.SECONDS)
        return says
    }

    private fun await(what: String, seconds: Long = 60, test: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (!test()) {
            if (SystemClock.uptimeMillis() > end) throw AssertionError(what)
            Thread.sleep(100)
        }
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(glass.executeShellCommand(command)).use { String(it.readBytes()).trim() }

    private companion object {
        const val TAG = "CityWeatherDeviceTest"
        const val NOW = "Now"
        const val DETAILS = "Details"
        const val TEN = "Ten days"
        const val WEATHER = "Weather"
        /** The word of Details while it is open. */
        const val CLOSE = "Close"
        /** So many letters fit into one line of Android's log, and so many dots wide is the picture in the log of the lane. */
        const val LINE = 3500
        const val SMALL = 300
        /** So often the glass is found upright, a tenth of a second apart, before a test believes it. */
        const val STILL = 15
    }
}
