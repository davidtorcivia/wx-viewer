package zone.disinfo.wx.print

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.deviceArtifactDirectory

/** The debug screen of Boston on a real display, all of it the app's own. Run by scripts/run-press-device.sh, in the press lane, which saves pictures and times. */
@RunWith(AndroidJUnit4::class)
class CityScreenDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var scale = ""

    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { s -> String(s.readBytes()).trim() } }

    /** The lane runs without animations, as people do who have removed them; this screen is to be seen with them and without. */
    private fun motion(on: Boolean) {
        shell("settings put global animator_duration_scale ${if (on) 1 else 0}")
        until("motion $on", 20) { ValueAnimator.areAnimatorsEnabled() == on }
    }

    @Before
    fun onlyInThePressLane() {
        assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")
        scale = shell("settings get global animator_duration_scale")
    }

    @After
    fun asItWas() {
        if (scale.isNotEmpty()) shell("settings put global animator_duration_scale ${scale.toFloatOrNull() ?: 1}")
    }

    private fun until(what: String, seconds: Long, isSo: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (!isSo()) {
            assertTrue("never: $what", SystemClock.uptimeMillis() < end)
            Thread.sleep(10)
        }
    }

    private fun open(work: (CityActivity) -> Unit) = ActivityScenario.launch<CityActivity>(Intent(context, CityActivity::class.java)).use { scenario ->
        lateinit var activity: CityActivity
        scenario.onActivity { activity = it }
        assertTrue("the press never printed", activity.done.await(180, TimeUnit.SECONDS))
        assertEquals(LiveLoop.State.Live, activity.state)
        // The finished picture goes from over the print.
        Thread.sleep(1000)
        work(activity)
    }

    /** A busy phone now and then gives no picture of its screen. */
    private fun glass(): Bitmap {
        val end = SystemClock.uptimeMillis() + 20_000
        while (true) {
            instrumentation.uiAutomation.takeScreenshot()?.let { return it }
            assertTrue("no picture of the screen", SystemClock.uptimeMillis() < end)
            Thread.sleep(200)
        }
    }

    private fun screen(name: String?): Bitmap = glass().copy(Bitmap.Config.ARGB_8888, false).also { b ->
        if (name != null) File(deviceArtifactDirectory(context), "screen-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** How many of a hundred dots between the words and the strip are others now. */
    private fun changed(a: Bitmap, b: Bitmap): Double {
        var n = 0
        var all = 0
        for (y in a.height * 35 / 100 until a.height * 80 / 100 step 3) for (x in 0 until a.width step 3) {
            all++
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            if (intArrayOf(0, 8, 16).any { abs((p shr it and 255) - (q shr it and 255)) > 6 }) n++
        }
        return n * 100.0 / all
    }

    @Test
    fun bostonComesThroughTheDoorAndRainNeverStands() {
        motion(true)
        open { activity ->
            val view = checkNotNull(activity.page.view)
            assertEquals("Boston", view.numbers.city.name)
            screen("h00")
            instrumentation.runOnMainSync { activity.weather.value = Weather.Rain }
            Thread.sleep(2000)
            // Whatever the chip needs, each of these is another picture.
            var before = screen("rain")
            repeat(3) {
                until("the rain goes on", 10) { changed(before, screen(null)) > .2 }
                before = screen(null)
            }
        }
        motion(false)
        open { activity ->
            instrumentation.runOnMainSync { activity.weather.value = Weather.Rain }
            Thread.sleep(3000)
            val still = screen("rain-still")
            Thread.sleep(1500)
            assertEquals("without animations everything stands", 0.0, changed(still, screen(null)), 0.0)
        }
    }

    @Test
    fun aFingerTurnsTheHoursAndEveryWeatherIsPrinted() {
        motion(true)
        open { activity ->
            val wide = activity.window.decorView.width.toFloat()
            val high = activity.window.decorView.height.toFloat()
            swipe(wide * .8f, wide * .2f, high * .55f)
            until("the hours rest", 20) { !activity.swipe.moving && activity.swipe.hour > 2 }
            assertEquals("at a whole hour", 0f, activity.swipe.hour % 1, 0f)
            Log.i(TAG, "a swipe over ${wide * .6f / activity.resources.displayMetrics.density} dp ended at hour ${activity.swipe.hour}")
            screen("swiped")
            for (weather in Weather.entries) {
                instrumentation.runOnMainSync { activity.weather.value = weather }
                until("$weather is wanted", 10) { activity.page.wish?.weather == weather }
                Thread.sleep(1500)
                assertEquals("$weather", LiveLoop.State.Live, activity.state.let { if (it is LiveLoop.State.Held) LiveLoop.State.Live else it })
                screen(weather.name.lowercase())
            }
        }
    }

    private fun swipe(from: Float, to: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }.let {
            instrumentation.sendPointerSync(it)
            it.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, from)
        for (i in 1..15) {
            Thread.sleep(12)
            touch(MotionEvent.ACTION_MOVE, from + (to - from) * i / 15)
        }
        touch(MotionEvent.ACTION_UP, to)
    }

    private companion object {
        const val TAG = "CityScreenDeviceTest"
    }
}
