package zone.disinfo.wx.print

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup.LayoutParams
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * Times both presses on this phone and shows the numbers and the pictures, the chip's first. Debug app only, for people
 * who hold the phone. The numbers also go to the log under "PressBench". The extra "times" sets how often, normally 5.
 */
class PressBenchActivity : Activity() {
    /** Reaches zero when the pictures are up or the run has failed. */
    internal val done = CountDownLatch(1)

    @Volatile
    internal var report = ""
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val text = TextView(this).apply {
            setTextIsSelectable(true)
            setPadding(32, 32, 32, 32)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(column)
        })
        fun say(line: String) {
            Log.i("PressBench", line)
            report += line + "\n"
            runOnUiThread { text.text = report }
        }
        fun show(name: String, width: Int, height: Int, pixels: ByteBuffer) {
            pixels.rewind()
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
            runOnUiThread {
                column.addView(TextView(this).apply {
                    this.text = name
                    setPadding(32, 32, 32, 8)
                })
                column.addView(ImageView(this).apply {
                    adjustViewBounds = true
                    contentDescription = name
                    setImageBitmap(picture)
                }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        }
        val times = intent.getIntExtra("times", 5).coerceIn(1, 50)
        val cores = Runtime.getRuntime().availableProcessors()
        val across = minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        Thread({
            val pool = Executors.newFixedThreadPool(cores)
            try {
                say("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, $cores cores, debug build")
                val p = PressBench({ SheetFile.read(assets.open("press/storm.press")) }, across / 412f, times, pool, say = ::say).run()
                p.chip?.let { show("Printed by the chip", p.width, p.height, it) }
                show("Printed by the processor", p.width, p.height, p.processor)
                say("DONE")
            } catch (e: Throwable) {
                // The person with the phone has no log at hand: put whatever went wrong on the screen.
                Log.e("PressBench", "failed", e)
                say("FAILED: $e")
            } finally {
                pool.shutdown()
                done.countDown()
            }
        }, "press-bench").start()
    }
}
