package zone.disinfo.wx.print

import android.graphics.Bitmap
import android.graphics.Color as Dots
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.deviceArtifactDirectory

/** How a city comes onto a real screen. Run by scripts/run-press-device.sh, in the press lane. */
@RunWith(AndroidJUnit4::class)
class LivingPlaceDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun onlyInThePressLane() = assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")

    /** A city of one colour that is never ready to print, so that the picture that came in stays. */
    private class Blue(private val pack: CityPack) : SceneSource {
        override fun still(hour: Float) = 0
        override fun still(number: Int): Bitmap = Bitmap.createBitmap(206, 446, Bitmap.Config.ARGB_8888).apply { eraseColor(Dots.BLUE) }
        override fun press(worker: Executor, wake: () -> Unit) = object : ScenePress {
            override fun open() = Unit
            override fun work() = false
            override fun print(hour: Float, step: Int, width: Int, height: Int) = false
            override fun spare() = Unit
        }

        override fun close() = pack.close()
    }

    @Test
    fun inAWideWindowTheCityComesInWhereItsSheetLies() {
        val river = RiverSource(context)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.size(320.dp, 200.dp).background(Color.Green).testTag("page")) {
                LivingPlace(river, Place("la", "Los Angeles", 34.05, -118.24), { 0f }, Modifier.fillMaxSize(), engine = { Blue(it) })
            }
        }
        val end = System.nanoTime() + 60_000_000_000
        var pictures = 0
        while (true) {
            compose.mainClock.advanceTimeBy(50)
            val page = compose.onNodeWithTag("page").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
            pictures++
            // The sheet is 92 dp wide and lies in the middle, so it begins at 114 dp and ends at 206.
            for (dp in listOf(4, 60, 108, 212, 260, 316)) for (y in listOf(.1, .5, .9)) {
                assertEquals("picture $pictures at $dp dp", Dots.GREEN, page.getPixel(page.width * dp / 320, (page.height * y).toInt()))
            }
            val inside = listOf(120, 160, 200).map { page.getPixel(page.width * it / 320, page.height / 2) }
            if (inside.all { it == Dots.BLUE }) {
                File(deviceArtifactDirectory(context), "wide-city.png").outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
                break
            }
            assertTrue("no city after $pictures pictures: $inside", System.nanoTime() < end)
            Thread.sleep(20)
        }
    }
}
