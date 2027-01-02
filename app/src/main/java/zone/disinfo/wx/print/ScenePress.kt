package zone.disinfo.wx.print

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.press.AssetStock
import zone.disinfo.wx.city.press.CityEngine
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.dress.Dress
import zone.disinfo.wx.city.press.Wardrobe

/** What of a picture moves by itself. */
internal enum class Moves {
    /** A step later it would look the same. */
    Nothing,
    /** Seven steps a second, as a flip book. */
    Steps,
    /** Rain or snow, at the same pace but in smaller steps where the chip has time: it must never stand still. */
    Falls,
    /** All of it hangs in one wind, as in a sheet: thirty pictures a second, or fifteen where the chip has no time for more. */
    Lives,
}

/**
 * Prints one scene. It belongs to one thread and to the context that is current there, and losing the context takes
 * everything with it, so there is nothing to close. What takes long is made ready on the worker that [SceneSource.press]
 * is given, in small pieces, so that a swipe goes on meanwhile. Every call may throw [ChipRefused], and a [PackRefused] of
 * the pack it prints from: see [PackScene]. What goes wrong on the worker must come out of the next [work].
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

    /** The same between two steps, for what falls. */
    fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean = print(hour, whole(step), width, height)

    /** What moves in the picture that was printed last. Null: this press counts whole steps, and nobody asks how long it takes. */
    val moves: Moves? get() = null

    /** The picture that was printed last is on its way into another one: the next is wanted at once, whether anything moves or not. */
    val hurries: Boolean get() = false

    /** Pictures of one sort keep the chip busy for the same time: what falls in them, whether there is fog, whether lamps burn. */
    val sort: Int get() = 0

    /** Memory is short: keeps no more than the picture on the screen needs, from now on. */
    fun spare()

    companion object {
        fun whole(step: Double): Int = if (step < 0) -1 else step.toInt()
    }
}

/**
 * A scene that can be shown: the river that is built in, or a city from its pack. Every call but [close] may throw an
 * [IOException], and a [PackRefused] when a part of the pack is broken that no picture can do without. A part that is `late`
 * (snow, storm) is no such part: the scene must go on without it.
 */
internal interface SceneSource : AutoCloseable {
    /** The number of the finished picture nearest to [hour]. The first call may read files. */
    fun still(hour: Float): Int

    /** That picture; it stands in until the press is ready, and where the chip cannot print. Reads files. */
    fun still(number: Int): Bitmap?

    /** Makes a press; [wake] is to be called, from any thread, when a piece is ready for it. */
    fun press(worker: Executor, wake: () -> Unit): ScenePress

    /** It fills whatever window it gets, at two dots a dp or fewer; otherwise it is a sheet of its own shape, see [sheetWidth]. */
    val fills: Boolean get() = false

    /** What falls over the finished picture of [hour] until the press prints; null if nothing does. Quick, and for the main thread. */
    fun strokes(hour: Float): Strokes? = null

    /** The chip prints nothing here, or does again: [isAlone] says that the finished pictures are all that there will be. For the main thread. */
    fun alone(isAlone: Boolean) = Unit

    /** Lets go of whatever it holds. A press that still waits for a piece then refuses. */
    override fun close() = Unit
}

/** Nothing at all: the bare page. For places that have a city, where no other scene may stand in for it. */
internal object NoScene : SceneSource {
    override fun still(hour: Float): Int = 0

    override fun still(number: Int): Bitmap? = null

    override fun press(worker: Executor, wake: () -> Unit): ScenePress = throw ChipRefused("There is no scene")

    override val fills: Boolean get() = true
}

/**
 * The shared engine, once it is here. It takes [CityPack] over and closes it with the scene; null if it cannot print it. It is
 * called on a worker and may take its time and read, and it may throw as [SceneSource] does; then the pack is closed for it.
 */
internal fun interface SceneEngine {
    fun scene(pack: CityPack): SceneSource?

    /**
     * THE PLACE OF THE DRESS, for a city. Whatever a place wears on a day is handed in here beside its pack, and nowhere else: docs/holidays.md. The press that can print a dress answers this
     * question too. Until it does, the city is that of every day.
     */
    fun scene(pack: CityPack, dress: Dress?): SceneSource? = scene(pack)

    companion object {
        /**
         * The press of the kit. It prints the cities that are made of numbers; of any other it reads no more than what kind it is, and
         * says null. [hours] gives the forecast that a city is printed for, [page] is where it lies and which weather somebody has chosen; [wardrobe] has what it wears on a holiday.
         */
        fun here(context: Context, page: CityPage, wardrobe: Wardrobe = Wardrobe.EMPTY, hours: (CityNumbers) -> CityForecast): SceneEngine =
            context.applicationContext.let { CityEngine(page, File(it.cacheDir, "city"), AssetStock(it), hours, wardrobe = wardrobe) }
    }
}

/**
 * [scene] as the app shows it. A pack is measured when it is opened, but its parts are read much later, on three threads, and
 * each may turn out to be broken only then. So everything goes through here: [broken] is told, and the river's loop gets a
 * [ChipRefused], the only thing it knows how to live with.
 */
internal class PackScene(private val scene: SceneSource, private val broken: (PackRefused) -> Unit) : SceneSource {
    override fun still(hour: Float): Int = told { scene.still(hour) }

    override fun still(number: Int): Bitmap? = told { scene.still(number) }

    override fun press(worker: Executor, wake: () -> Unit): ScenePress {
        val press = printing { scene.press(worker, wake) }
        return object : ScenePress {
            override fun open() = printing { press.open() }
            override fun work() = printing { press.work() }
            override fun print(hour: Float, step: Int, width: Int, height: Int) = printing { press.print(hour, step, width, height) }
            override fun printBetween(hour: Float, step: Double, width: Int, height: Int) = printing { press.printBetween(hour, step, width, height) }
            override val moves get() = press.moves
            override val hurries get() = press.hurries
            override val sort get() = press.sort
            override fun spare() = printing { press.spare() }
        }
    }

    override val fills get() = scene.fills

    override fun strokes(hour: Float) = scene.strokes(hour)

    override fun close() = scene.close()

    private inline fun <T> told(work: () -> T): T = try {
        work()
    } catch (e: PackRefused) {
        broken(e)
        throw e
    }

    private inline fun <T> printing(work: () -> T): T = try {
        told(work)
    } catch (e: IOException) {
        throw ChipRefused(e.message.orEmpty())
    }
}
