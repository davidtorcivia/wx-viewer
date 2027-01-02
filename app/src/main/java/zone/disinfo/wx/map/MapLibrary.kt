package zone.disinfo.wx.map

import android.content.Context
import org.maplibre.android.LibraryLoader
import org.maplibre.android.MapLibre

/**
 * The one door to MapLibre. Many of its classes load its native library when they are first touched, and the library, while it loads, waits for
 * those same classes. Two threads that come in by different classes then wait for each other for ever: the app stood still when the radar was
 * opened while the start was still setting up the map's store. So the library is loaded here, whole, before any class of MapLibre is touched.
 */
internal object MapLibrary {
    /** May be called from any thread; whoever comes second waits outside MapLibre's classes. */
    @Synchronized
    fun load() = LibraryLoader.load()

    /** On the main thread, as MapLibre asks. */
    fun open(context: Context) {
        load()
        MapLibre.getInstance(context)
    }
}
