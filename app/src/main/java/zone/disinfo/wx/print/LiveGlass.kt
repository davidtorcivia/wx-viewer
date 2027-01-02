package zone.disinfo.wx.print

import android.content.Context
import kotlin.math.roundToInt

/** How many dots a window is printed with. [finest]: the most in its width. */
internal class Glass private constructor(private val width: Int, private val height: Int, val finest: Int, private val least: Int) {
    /** [share] of the finest, but never so few that letters on a shop could not be told from bricks. */
    fun size(share: Float): Pair<Int, Int> {
        val w = maxOf(least, (finest * share).roundToInt()).coerceIn(1, finest)
        return w to (height.toFloat() * w / width).roundToInt().coerceAtLeast(1)
    }

    companion object {
        /** More dots show nothing more of the river: its wood is cut at 2 px per dp. */
        private const val WIDEST = 1080
        /** A city lies on the chip in seven sheets, four bytes a dot each: with more dots than these it would take more than 120 MB while it is laid. */
        const val MOST = 2_600_000
        private const val COARSEST = .8f

        /** A city [fills] its window with just 2 dots a dp, or fewer if the chip is slow or the window large. The river takes what it always took. */
        fun of(width: Int, height: Int, density: Float, fills: Boolean): Glass {
            if (!fills) return minOf(width, WIDEST).let { Glass(width, height, it, it) }
            val dp = width / density
            val cap = kotlin.math.sqrt(MOST.toDouble() * width / height)
            val finest = minOf(width.toDouble(), dp * 2.0, cap).roundToInt().coerceAtLeast(1)
            return Glass(width, height, finest, minOf(finest, (dp * COARSEST).roundToInt()))
        }
    }
}

/**
 * What the chip of this phone has shown of itself, for as long as the app is installed: an opening begins with the glass that the last one found right, so none has to change it under somebody's eyes.
 * [read] gives NaN if nothing was written yet.
 */
internal class ChipNotes(private val read: () -> Float, private val write: (Float) -> Unit) {
    private var isRead = false
    private var known: Float? = null

    /** Of the finest dots: see [LivePace.share]. Null as long as nobody has timed the chip. */
    var share: Float?
        @Synchronized get() {
            if (!isRead) known = read().takeIf { it > 0 && it <= 1 }
            isRead = true
            return known
        }
        @Synchronized set(value) {
            if (isRead && known == value) return
            isRead = true
            known = value
            write(value ?: Float.NaN)
        }

    companion object {
        private const val SHARE = "share"
        @Volatile private var here: ChipNotes? = null

        fun of(context: Context): ChipNotes = here ?: synchronized(this) {
            here ?: context.applicationContext.getSharedPreferences("chip", Context.MODE_PRIVATE).let { store ->
                // The file is being read while the page is made; whoever asks first waits for the rest of it.
                ChipNotes({ store.getFloat(SHARE, Float.NaN) }, { store.edit().putFloat(SHARE, it).apply() }).also { here = it }
            }
        }
    }
}

/**
 * How many dots a window gets, and above all when. **While somebody sees the page, its window keeps its size.** Android gives a window its new size at once, and the press hears of
 * it later; what it prints in between is of the old size and lies in the lower corner of the new one, so the whole page slides down and springs back. A chip that is found slow meanwhile prints more
 * seldom ([LivePace.often]). Its coarser glass, or a finer one, comes with the next window: when the app or the page was away, or before anything was shown in this one.
 *
 * Without [notes] the window has one size for good. For the main thread, but for [isNew]. [ask] gives the window a size in dots.
 */
internal class GlassKeeper(private val density: Float, private val fills: Boolean, private val notes: ChipNotes?, private val ask: (Int, Int) -> Unit) {
    private var width = 0
    private var height = 0
    private var asked = 0 to 0
    /** The most dots that the window would ever have in its width. */
    private var finest = 1

    /** Nobody has timed the chip yet. */
    val isNew: Boolean get() = notes != null && notes.share == null

    /** The view has this size, px. A page that gets another shape is another page, so it may have other dots as well. */
    fun size(width: Int, height: Int) {
        if (width == this.width && height == this.height) return
        this.width = width
        this.height = height
        size()
    }

    /** True if the window gets another size now, which is only where it is [bare]: nothing has been shown in it yet. */
    fun learnt(share: Float, bare: Boolean): Boolean {
        notes?.share = share
        return bare && size()
    }

    /** A window of so many dots is there. Gives the share of the finest that it has. */
    fun came(width: Int): Float = (width.toFloat() / finest).coerceIn(.25f, 1f)

    /** The window has gone: the next one may have other dots. */
    fun gone() {
        size()
    }

    /** False if the window was asked to have this size already. */
    private fun size(): Boolean {
        if (width <= 0 || height <= 0) return false
        val glass = Glass.of(width, height, density, fills)
        finest = glass.finest
        val next = glass.size(notes?.share ?: 1f)
        if (next == asked) return false
        asked = next
        ask(next.first, next.second)
        return true
    }
}
