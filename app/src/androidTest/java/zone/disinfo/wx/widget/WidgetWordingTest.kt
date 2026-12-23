package zone.disinfo.wx.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.data.*
import zone.disinfo.wx.ui.WX_HOUR

/** What the real widget drawing says, with the real typeface, at each size and font setting. */
@RunWith(AndroidJUnit4::class)
class WidgetWordingTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = ZonedDateTime.of(2026, 6, 12, 15, 20, 0, 0, zone).toInstant().toEpochMilli()
    private val content =
        widgetContent(
            Place("nyc", "New York, NY", 40.7128, -74.006),
            CachedForecast(
                Forecast(
                    observation = Observation(now - 12 * 60_000L, tempF = 74.0, cloud = 35.0),
                    hours =
                        (0..30).map {
                            WeatherHour(
                                now - 20 * 60_000L + it * WX_HOUR,
                                tempF = 74.0 - it,
                                cloud = 35.0,
                                precipIn = if (it in 3..6) .12 else 0.0,
                            )
                        },
                    days = listOf(WeatherDay("2026-06-12", highF = 76.0, lowF = 60.0)),
                    timeZone = zone.id,
                    fetchedAt = now,
                ),
                5 * 60_000L,
            ),
            Units.IMPERIAL,
            now,
            zone,
        )

    /** Keeps every line of text the widget draws, and its size. */
    private class Reader : Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)) {
        val lines = mutableListOf<String>()
        val sizes = mutableMapOf<String, Float>()

        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            lines += text.replace('\u00a0', ' ')
            sizes[lines.last()] = paint.textSize
        }
    }

    private fun painter(fontScale: Float): WidgetPainter {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val setting = Configuration(app.resources.configuration).also { it.fontScale = fontScale }
        val context: Context = app.createConfigurationContext(setting)
        return WidgetPainter(context)
    }

    private fun WidgetPainter.read(content: WidgetContent, width: Float, height: Float) =
        Reader().also { draw(it, content, width, height, dark = false) }

    private fun WidgetPainter.words(content: WidgetContent, width: Float, height: Float): String =
        read(content, width, height).lines.joinToString(" ")

    @Test
    fun enlargedTextStillTellsOfTheComingRain() {
        assertEquals("Partly cloudy", content.headline.last())
        val sizes =
            listOf(
                1.5f to (276f to 102f),
                1.5f to (276f to 200f),
                1.5f to (364f to 188f),
                1.5f to (320f to 130f),
                1.5f to (400f to 320f),
                2f to (276f to 200f),
                2f to (364f to 188f),
                2f to (320f to 130f),
                2f to (400f to 320f),
            )
        for ((fontScale, size) in sizes) {
            val shown = painter(fontScale).read(content, size.first, size.second)
            val rain = shown.lines.firstOrNull { "around 6 PM" in it }
            assertNotNull("$size at $fontScale: ${shown.lines}", rain)
            val range = shown.lines.firstOrNull { it in content.range } ?: continue
            assertTrue(
                "The range is larger than the rain, $size at $fontScale: ${shown.sizes}",
                shown.sizes.getValue(range) <= shown.sizes.getValue(rain!!),
            )
        }
    }

    /** If the rain fits when it is all there is to say, a shorter wording must not replace it. */
    @Test
    fun theSkyNowNeverTakesTheRoomOfTheNextChange() {
        val change = content.copy(headline = content.headline.dropLast(1))
        var told = 0
        for (fontScale in listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)) {
            val painter = painter(fontScale)
            for (width in 110..420 step 10) for (height in 50..330 step 20) {
                val size = width.toFloat() to height.toFloat()
                if (!painter.words(change, size.first, size.second).contains("around 6 PM")) continue
                told++
                val words = painter.words(content, size.first, size.second)
                assertTrue("$size at $fontScale: $words", words.contains("around 6 PM"))
            }
        }
        assertTrue("The rain was told at only $told sizes", told > 1000)
    }
}
