package zone.disinfo.wx.print

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.FileNotFoundException
import java.io.IOException

/** The wood of the river from the folder [folder] of the app's assets. */
internal class AssetBlocks(private val assets: AssetManager, private val folder: String = "river") : LiveBlocks {
    override fun picture(name: String): Bitmap? {
        val stream = try {
            assets.open("$folder/$name.webp")
        } catch (e: FileNotFoundException) {
            return null
        }
        // These are numbers, not colours: nothing may be scaled, multiplied or rounded.
        val exactly = BitmapFactory.Options().apply {
            inScaled = false
            inPremultiplied = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return stream.use { BitmapFactory.decodeStream(it, null, exactly) } ?: throw IOException("$name cannot be read")
    }

    override fun tiles(): Tiles = CanvasCutter().use { Tiles.make(it) }

    override fun cutter(): Cutter = CanvasCutter()
}
