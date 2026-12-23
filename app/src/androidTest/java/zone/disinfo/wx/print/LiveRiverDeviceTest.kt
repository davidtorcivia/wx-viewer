package zone.disinfo.wx.print

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.deviceArtifactDirectory

/**
 * The living river on a real device: the same picture as the finished ones, and a run through its two days. Run by
 * scripts/run-press-device.sh, in the press lane.
 */
@RunWith(AndroidJUnit4::class)
class LiveRiverDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun onlyInThePressLane() = assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")

    @Test
    fun theChipPrintsTheFinishedPictures() {
        val source = RiverSource(context)
        val worker = Executors.newSingleThreadExecutor()
        val w = LiveWood.WIDTH
        val h = LiveWood.HEIGHT
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        try {
            // A device whose chip cannot print fails here with the reason: then nothing has been compared.
            LiveStage.open { LivePress(source.file, source.blocks, worker) {} }.use { stage ->
                stage.window(reader.surface, w, h)
                for (hour in listOf(0f, 13f, 17f, 24f, 43f)) {
                    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
                    var drawn = stage.draw(hour, -1)
                    while (drawn == Drawn.NotReady && System.nanoTime() < end) {
                        stage.work()
                        Thread.sleep(2)
                        drawn = stage.draw(hour, -1)
                    }
                    assertTrue("$hour: $drawn", drawn == Drawn.Shown)
                    val printed = checkNotNull(picture(reader)) { "nothing arrived for $hour" }
                    File(deviceArtifactDirectory(context), "river-$hour.png").outputStream().use { printed.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val still = checkNotNull(source.still(source.still(hour)))
                    val mean = difference(Bitmap.createScaledBitmap(printed, still.width, still.height, true), still)
                    Log.i("LiveRiverDeviceTest", "$hour: mean $mean")
                    // The finished pictures are pressed hard: 3 to 4 is their own loss. The next hour is 16 away or more.
                    assertTrue("$hour: mean $mean", mean < 8)
                }
            }
        } finally {
            reader.close()
            worker.shutdown()
        }
    }

    @Test
    fun theScreenRunsThroughTwoDaysAndCountsPictures() {
        val intent = Intent(context, RiverActivity::class.java).putExtra("run", true)
        ActivityScenario.launch<RiverActivity>(intent).use { scenario ->
            lateinit var activity: RiverActivity
            scenario.onActivity { activity = it }
            assertTrue("still running", activity.done.await(180, TimeUnit.SECONDS))
            assertTrue(activity.report, activity.report.contains("pictures a second over"))
        }
    }

    private fun picture(reader: ImageReader): Bitmap? {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < end) {
            reader.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val across = plane.rowStride / plane.pixelStride
                val all = Bitmap.createBitmap(across, image.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
                return Bitmap.createBitmap(all, 0, 0, image.width, image.height)
            }
            Thread.sleep(5)
        }
        return null
    }

    private fun difference(a: Bitmap, b: Bitmap): Double {
        val size = a.width * a.height
        val x = IntArray(size).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val y = IntArray(size).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        var sum = 0L
        for (i in x.indices) for (shift in intArrayOf(0, 8, 16)) sum += kotlin.math.abs((x[i] shr shift and 255) - (y[i] shr shift and 255))
        return sum / 3.0 / size
    }
}
