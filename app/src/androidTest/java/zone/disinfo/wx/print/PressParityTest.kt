package zone.disinfo.wx.print

import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.deviceArtifactDirectory

/**
 * The same picture from the graphics chip and from the processor, on a real device. Run by scripts/run-press-device.sh,
 * in a lane of its own; scripts/ci/check-instrumentation.py says why.
 */
@RunWith(AndroidJUnit4::class)
class PressParityTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun onlyInThePressLane() = assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")

    @Test
    fun bothPressesPrintTheSamePicture() {
        val plates = Plates(SheetFile.read(context.assets.open("press/storm.press")))
        val tiles = CanvasCutter().use { Tiles.make(it) }
        val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())
        val w = 824
        val h = 1784
        try {
            // A device whose chip cannot print fails here with the reason: then nothing has been compared.
            val chip = PressGl.open({ CanvasCutter() }, pool).use { gl ->
                Log.i("PressParityTest", gl.renderer)
                gl.load(tiles)
                gl.print(plates, 2f, 0, 0, w, h)
            }
            val processor = Printer.bytes(PressCpu(tiles, { CanvasCutter() }, pool).print(plates, 2f, 0, 0, w, h))
            save("press-chip.png", w, h, chip)
            save("press-processor.png", w, h, processor)
            val d = Difference.of(chip, processor)
            val found = "mean ${d.mean}, largest ${d.largest}, above 8: ${d.far}"
            Log.i("PressParityTest", found)
            assertTrue(found, d.mean <= 2.0)
            // A mean alone would let a missing small block pass.
            assertTrue(found, d.far <= .01)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun benchmarkShowsTimesAndPictures() {
        val intent = Intent(context, PressBenchActivity::class.java).putExtra("times", 1)
        ActivityScenario.launch<PressBenchActivity>(intent).use { scenario ->
            lateinit var activity: PressBenchActivity
            scenario.onActivity { activity = it }
            assertTrue("still printing: ${activity.report}", activity.done.await(180, TimeUnit.SECONDS))
            assertTrue(activity.report, activity.report.contains("CHIP, windows of 700k px: middle"))
            assertTrue(activity.report, activity.report.contains("PROCESSOR, all threads: middle"))
            assertTrue(activity.report, activity.report.endsWith("DONE\n"))
        }
    }

    private fun save(name: String, w: Int, h: Int, pixels: ByteBuffer) {
        pixels.rewind()
        val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
        File(deviceArtifactDirectory(context), name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
