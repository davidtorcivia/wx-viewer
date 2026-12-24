package zone.disinfo.wx.print

import android.graphics.Bitmap
import java.util.concurrent.Executor
import zone.disinfo.wx.city.CityPack

/**
 * Prints one scene. It belongs to one thread and to the context that is current there, and losing the context takes
 * everything with it, so there is nothing to close. What takes long is made ready on the worker that [SceneSource.press]
 * is given, in small pieces, so that a swipe goes on meanwhile. Every call may throw [ChipRefused].
 */
internal interface ScenePress {
    /** Once, before anything else. */
    fun open()

    /** Lays down one piece that is ready and asks for the next. True if there is now more to show than before. */
    fun work(): Boolean

    /**
     * Prints [hour] into the window, [width] x [height] dots. [step] counts the steps of what moves by itself, seven a
     * second; below 0 it stands still. False if this hour is not ready: then nothing is drawn.
     */
    fun print(hour: Float, step: Int, width: Int, height: Int): Boolean

    /** Memory is short: keeps no more than the picture on the screen needs, from now on. */
    fun spare()
}

/** A scene that can be shown: the river that is built in, or a city from its pack. */
internal interface SceneSource : AutoCloseable {
    /** The number of the finished picture nearest to [hour]. The first call may read files. */
    fun still(hour: Float): Int

    /** That picture; it stands in until the press is ready, and where the chip cannot print. Reads files. */
    fun still(number: Int): Bitmap?

    /** Makes a press; [wake] is to be called, from any thread, when a piece is ready for it. */
    fun press(worker: Executor, wake: () -> Unit): ScenePress

    /** Lets go of whatever it holds. A press that still waits for a piece then refuses. */
    override fun close() = Unit
}

/** The shared engine, once it is here. It takes [CityPack] over and closes it with the scene; null if it cannot print it. */
internal fun interface SceneEngine {
    fun scene(pack: CityPack): SceneSource?

    companion object {
        /** None yet: until then no pack is opened, and every place shows the river. */
        val here: SceneEngine? = null
    }
}
