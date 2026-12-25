package zone.disinfo.wx.sheet

import android.graphics.Bitmap
import java.util.concurrent.Executor
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource

/**
 * One land on one page: finished pictures first, then the press. It [open]s its pack with the first question that needs it, on a worker, and closes it. As soon as the page has a size it says
 * [CityPage.sheet]; [CityPage.prints], [CityPage.printed] and the meter are its business too, not the press's.
 *
 * NOT BUILT YET: it has no picture. No place is given a land yet, see [Sheets.land], so nobody gets here.
 */
internal class SheetSource(private val open: () -> SheetPack, private val page: CityPage, private val forecast: () -> CityForecast) : SceneSource {
    override val fills get() = true

    override fun still(hour: Float): Int = 0

    override fun still(number: Int): Bitmap? = null

    override fun press(worker: Executor, wake: () -> Unit): ScenePress = throw ChipRefused("No sheet can be shown yet")
}
