package zone.disinfo.wx.ui.city

import android.app.UiAutomation
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.MainActivity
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
    /** No city of the kit is near. */
    private val far = Place("city-page-far", "Marfa, TX", 30.309, -104.021)
    private var before: AppSettings? = null
    private var scale = ""

    @Before
    fun onlyInThePressLane() {
        assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")
        scale = shell("settings get global animator_duration_scale")
        shell("settings put global animator_duration_scale 1")
        before = SettingsStore(context).load()
        SettingsStore(context).save(AppSettings(serverUrl = server, places = listOf(boston, far), paintedMap = true))
        // The page shows once that it can be turned; here nobody but the finger turns it.
        context.getSharedPreferences("city_page", Context.MODE_PRIVATE).edit().putBoolean("nodded", true).commit()
        DisplayCache.initialize(context)
        resetDisplayFixtureCaches()
    }

    @After
    fun asBefore() {
        val settings = before ?: return
        glass.setRotation(UiAutomation.ROTATION_FREEZE_0)
        glass.setRotation(UiAutomation.ROTATION_UNFREEZE)
        shell("settings put global animator_duration_scale ${scale.toFloatOrNull() ?: 1}")
        SettingsStore(context).save(settings)
        resetDisplayFixtureCaches()
    }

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
        await("the last day is not reached: ${stop()}") { stop() == checkNotNull(hours()).rangeInfo.max.toInt() }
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
        await("a stroke up does not open Details") { find { it.text?.toString() == "Wind" } != null }
        // It stands before it is looked at.
        await("Details has no Close") { find { it.text?.toString() == "Close" } != null }
        look("details")
        glass.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        await("Back does not close Details") { find { it.text?.toString() == "Wind" } == null }
        assertEquals("Back has left the hour", 0, rested())

        press(DETAILS)
        await("the word does not open Details") { find { it.text?.toString() == "Wind" } != null }
        press("Close")
        await("its Close does not close Details") { find { it.text?.toString() == "Wind" } == null }

        press(TEN)
        val days = days()
        assertTrue("only $days", days.size in 7..10)
        assertEquals("a day hangs there twice", days.size, days.distinct().size)
        printed()
        Thread.sleep(3000)
        look("ten-days")
        press("Close")
        await("Close does not close Ten days") { hours() != null }
        press(TEN)
        days()
        glass.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        await("Back does not close Ten days") { hours() != null }
        assertEquals(0, rested())
    }

    @Test
    fun fromRadarOnePageComesBackAndAnotherPlaceHasTheOldOne() = app {
        saysNow()
        printed()
        stroke(room().width() * .8f, room().height() * .5f, room().width() * .3f, room().height() * .5f)
        await("the page does not turn") { stop() > 0 }
        val at = rested()
        press("Radar")
        // Now the map has the chip.
        await("the painted map does not come") { hours() == null && find { it.contentDescription?.toString()?.startsWith("Sources, other maps") == true } != null }
        look("radar")
        val prints = prints()
        glass.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        await("Back does not lead home from Radar") { hours() != null }
        assertEquals("the hour that was looked at", at, rested())
        await("the city is not printed again", 180) { prints() > prints }
        look("back-from-radar")

        press(far.name.substringBefore(','))
        await("the other place still has the page of Boston") { hours() == null }
        // The old page has a bar below, and in it all pages at once.
        await("the old page does not come") { find { it.text?.toString() == "Plumes" } != null && find { it.text?.toString() == TEN } == null && find { it.text?.toString() == DETAILS } == null }
        look("another-place")
        press("Boston")
        await("Boston does not come back") { hours() != null }
        saysNow()
    }

    @Test
    fun withoutAForecastThereIsThePictureAndThePhoneMayTurn() = app(isTold = false) {
        await("no page") { hours() != null }
        printed()
        // Nobody answers: the page says so, invents nothing, and offers to try again.
        await("it does not say that there is no forecast") { find { it.text?.toString() == "Try again" } != null }
        val says = everything()
        assertTrue("a temperature that nobody forecast: $says", says.none { Regex("-?\\d+°").containsMatchIn(it) })
        look("no-forecast")
        save(boston)
        assertTrue("the glass does not turn", glass.setRotation(UiAutomation.ROTATION_FREEZE_90))
        await("the page does not turn with the phone", 60) { context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && hours() != null && room().let { it.width() < it.height() * 3 } }
        printed(1)
        Thread.sleep(1500)
        look("sideways")
        for (sign in listOf("Find a place", "Settings", "Radar", "Plumes", "Alerts")) assertTrue("$sign is not on the glass", find { it.isCalled(sign) } != null)
    }

    // The app

    private fun save(vararg places: Place) = runBlocking {
        val body = forecastFixture(instrumentation.context).toString().toByteArray()
        for (p in places) DisplayCache.write("forecast", forecastCacheKey(server, p), body)
        WeatherRepository.clearMemoryCache()
    }

    private fun app(isTold: Boolean = true, what: () -> Unit) {
        if (isTold) save(boston, far)
        // The log is not wiped: the lane reads the times of all tests out of it at the end.
        begun = System.currentTimeMillis()
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                what()
            } catch (e: Throwable) {
                look("failed")
                Log.i(TAG, "on the page: ${everything()}")
                throw e
            }
        }
    }

    // The page, as TalkBack finds it

    private fun find(isIt: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? = all(isIt).firstOrNull()

    private fun all(isIt: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun AccessibilityNodeInfo.search() {
            if (isIt(this)) out += this
            for (i in 0 until childCount) getChild(i)?.search()
        }
        glass.rootInActiveWindow?.search()
        return out
    }

    private fun AccessibilityNodeInfo.isCalled(name: String) = text?.toString() == name || contentDescription?.toString() == name

    private fun everything() = all { it.text != null || it.contentDescription != null }.map { "${it.text ?: it.contentDescription}" }

    /** The hours of the page, one thing with a value. The old page has none that is called like the place. */
    private fun hours(): AccessibilityNodeInfo? = find { it.rangeInfo != null && it.contentDescription?.toString() == "Boston" }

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

    private fun room(): Rect = Rect().also { checkNotNull(glass.rootInActiveWindow).getBoundsInScreen(it) }

    /** What the prints of Ten days are called, from today on. */
    private fun days(): List<String> {
        var days = emptyList<String>()
        await("Ten days does not open") {
            days = all { it.isClickable && it.contentDescription?.contains("high") == true }.map { it.contentDescription.toString() }
            days.isNotEmpty()
        }
        return days
    }

    private fun press(name: String) {
        var room = Rect()
        await("$name is not on the page") {
            // In the foot the words are parts of their links.
            val found = find { it.isCalled(name) && it.isVisibleToUser }
            found?.getBoundsInScreen(room)
            found != null && !room.isEmpty
        }
        // A sheet that is still on its way is touched where it rests.
        do {
            val was = Rect(room)
            Thread.sleep(300)
            find { it.isCalled(name) && it.isVisibleToUser }?.getBoundsInScreen(room)
        } while (room != was)
        stroke(room.exactCenterX(), room.exactCenterY(), room.exactCenterX(), room.exactCenterY())
    }

    // The press tells in the log what it has printed

    private var begun = 0L

    /** Only what the log holds from this app's start on: it is a ring, so lines of before may go while one waits. */
    private fun prints() = shell("logcat -d -T ${begun / 1000}.${(begun % 1000).toString().padStart(3, '0')} -s CityPress:I").lines().count { "the first picture after" in it }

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

    private fun look(name: String) {
        val b = glass.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false) ?: return
        File(deviceArtifactDirectory(context), "page-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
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
    }
}
