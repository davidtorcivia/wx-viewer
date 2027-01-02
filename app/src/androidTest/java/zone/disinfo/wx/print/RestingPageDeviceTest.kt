package zone.disinfo.wx.print

import android.graphics.Bitmap
import android.graphics.Color as Dots
import android.opengl.GLES30
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A page that rests must not move on the screen, however slow its chip is: once its window got other dots under everybody's eyes, and the whole city slid down and sprang back. Run by
 * scripts/run-press-device.sh, in the press lane.
 */
@RunWith(AndroidJUnit4::class)
class RestingPageDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val notes get() = ChipNotes.of(instrumentation.targetContext)
    private var before: Float? = null

    @Before
    fun onlyInThePressLane() {
        assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")
        before = notes.share
    }

    /** What is learnt here is of no real chip. */
    @After
    fun asItWas() {
        if (InstrumentationRegistry.getArguments().getString("press") == "true") notes.share = before
    }

    /** Red houses on paper, in rain that falls on and on, on a chip that needs [slow] milliseconds for each picture. */
    private class Houses(private val slow: Long) : SceneSource {
        val prints = AtomicInteger()
        override val fills get() = true
        override fun still(hour: Float) = 0
        override fun still(number: Int): Bitmap? = null
        override fun press(worker: Executor, wake: () -> Unit) = object : ScenePress {
            override fun open() = Unit
            override fun work() = false
            override val moves get() = Moves.Falls
            override fun print(hour: Float, step: Int, width: Int, height: Int) = printBetween(hour, step.toDouble(), width, height)
            override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean {
                SystemClock.sleep(slow)
                GLES30.glViewport(0, 0, width, height)
                fun box(left: Float, bottom: Float, right: Float, top: Float, r: Float, g: Float, b: Float) {
                    GLES30.glScissor((left * width).toInt(), (bottom * height).toInt(), ((right - left) * width).toInt().coerceAtLeast(1), ((top - bottom) * height).toInt().coerceAtLeast(1))
                    GLES30.glClearColor(r, g, b, 1f)
                    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                }
                GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
                box(0f, 0f, 1f, 1f, .9f, .9f, .8f)
                for (i in 0 until 12) {
                    val y = 1 - ((step * .11 + i * .37) % 1).toFloat()
                    box(i / 12f + .03f, y, i / 12f + .035f, y + .04f, .5f, .6f, .9f)
                }
                for (x in AT) box(x - .05f, FOOT, x + .05f, ROOF, .8f, 0f, 0f)
                GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
                prints.incrementAndGet()
                return true
            }

            override fun spare() = Unit
        }
    }

    private fun isHouse(dot: Int) = Dots.red(dot) > 150 && Dots.green(dot) < 90 && Dots.blue(dot) < 90

    /** Roof and foot of each house, in parts of the page from its upper edge. [left], [top], [width] and [height]: where the page lies in the [picture]. */
    private fun houses(picture: Bitmap, left: Int, top: Int, width: Int, height: Int): List<Float> = AT.flatMap { at ->
        val x = left + (at * width).toInt()
        val rows = (0 until height).filter { isHouse(picture.getPixel(x, (top + it).coerceIn(0, picture.height - 1))) }
        assertTrue("no house at $at", rows.isNotEmpty())
        listOf(rows.first().toFloat() / height, (rows.last() + 1f) / height)
    }

    private fun assertStand(what: String, found: List<Float>, height: Int) {
        // Two dots of the coarsest glass, blown up.
        val play = 6f / height
        for ((i, y) in found.withIndex()) assertEquals("$what: $found", 1 - (if (i % 2 == 0) ROOF else FOOT), y, play)
    }

    private class Shown(val glass: LivingGlass, val source: Houses) {
        @Volatile var state: LiveLoop.State = LiveLoop.State.Blank
    }

    private var isOpen by mutableStateOf(true)

    private fun page(slow: Long): Shown {
        val shown = Shown(LivingGlass(), Houses(slow))
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                LivingScene(shown.source, { 3f }, Modifier.fillMaxSize(), glass = shown.glass, visible = isOpen) { shown.state = it }
            }
        }
        live(shown)
        return shown
    }

    private fun live(shown: Shown) = compose.waitUntil("the press prints", 60_000) { shown.state is LiveLoop.State.Live && shown.glass.view != null }

    /** Looks for some [seconds] at the window itself and at the screen as Android puts it together, and gives the width of the window in dots. */
    private fun look(shown: Shown, seconds: Int): Int {
        val widths = mutableSetOf<Int>()
        var pictures = 0
        val prints = shown.source.prints.get()
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (SystemClock.uptimeMillis() < end) {
            assertEquals("nothing comes over it", LiveLoop.State.Live, shown.state)
            runBlocking { withContext(Dispatchers.Main) { shown.glass.copy() } }?.let {
                widths += it.width
                assertStand("window ${it.width} x ${it.height}", houses(it, 0, 0, it.width, it.height), it.height)
                pictures++
            }
            val place = IntArray(2)
            var width = 0
            var height = 0
            instrumentation.runOnMainSync {
                checkNotNull(shown.glass.view).let { view -> view.getLocationOnScreen(place); width = view.width; height = view.height }
            }
            instrumentation.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)?.let {
                assertStand("screen", houses(it, place[0], place[1], width, height), height)
                pictures++
            }
        }
        Log.i("RestingPageDeviceTest", "$pictures pictures in $seconds s, windows $widths, ${shown.source.prints.get() - prints} prints")
        assertTrue("only $pictures pictures of the page", pictures > seconds / 2)
        assertTrue("the rain stands", shown.source.prints.get() > prints + seconds)
        assertEquals("one size all the time", 1, widths.size)
        return widths.single()
    }

    @Test
    fun aPageThatRestsOnASlowChipStandsStill() {
        notes.share = 1f
        val shown = page(slow = 90)
        // The chip is found slow after two or three seconds, and timed again every four.
        val fine = look(shown, 15)
        assertTrue("nobody noticed how slow the chip is: ${notes.share}", checkNotNull(notes.share) < 1f)
        // The page goes and comes back, and with it a new window.
        isOpen = false
        compose.waitUntil("the window goes", 20_000) { shown.state is LiveLoop.State.Blank }
        isOpen = true
        live(shown)
        val coarse = look(shown, 6)
        assertTrue("$fine and then $coarse", coarse < fine)
    }

    @Test
    fun aVerySlowChipThatNobodyKnowsGetsItsGlassBeforeThePageIsSeen() {
        notes.share = null
        val shown = page(slow = 90)
        val view = checkNotNull(shown.glass.view)
        val width = look(shown, 10)
        val finest = Glass.of(view.width, view.height, view.resources.displayMetrics.density, true)
        assertTrue("$width dots, and ${finest.finest} are too many", width < finest.finest)
    }

    private companion object {
        /** The middle of each house, its foot and its roof, in parts of the page from below. */
        val AT = listOf(.2f, .5f, .8f)
        const val FOOT = .2f
        const val ROOF = .45f
    }
}
