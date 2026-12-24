package zone.disinfo.wx.map.screen

import kotlin.math.abs
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.Halo

/**
 * Where the few words and signs of the page lie on the map, dp on the glass. The map itself fills all of it, also behind
 * the system's bars, whose heights are [top] and [bottom]. [largeType]: how much larger than usual the person reads.
 */
internal data class MapFrame(
    val width: Float,
    val height: Float,
    val top: Float = 0f,
    val bottom: Float = 0f,
    val left: Float = 0f,
    val right: Float = 0f,
    val largeType: Float = 1f,
) {
    /** Words grow with the person's type, as far as the map stays the page. */
    val type: Float = run {
        var t = largeType.coerceIn(1f, LARGEST)
        while (t > 1f && covered(t) > SHARE) t = maxOf(1f, t - .05f)
        t
    }
    private val floor = height - bottom
    /** Across a wide glass the scale stays as long as a hand is wide. */
    private val margin = maxOf(0f, (width - left - right - WIDEST) / 2)
    private val west = left + margin
    private val east = width - right - margin

    /** The hairline of the time. */
    val line = floor - TABS - KNOB
    val lineFrom = west + 60
    val lineTo = east - 27
    val timeSize = TIME * type
    /** Letters of the shown time stand on this line. */
    val timeBase = line - 10
    val noticeSize = NOTICE * type
    /** The page words are in the middle of this band, where they are on every other page. */
    val tabMiddle = floor - TAB_MIDDLE

    /** Top of all that stands at the foot while nothing is wrong. */
    val footTop = timeBase - timeSize * CAPITAL - 1.5f
    private val noticeTop = footTop - 5 - noticeSize * 1.2f

    /** For the finger both reach a little up into the map, where nothing of them is seen. */
    val play = Box(west + 4, floor - TABS - 48, west + 52, floor - TABS)
    val scale = Box(west + 52, floor - TABS - 48, east, floor - TABS)
    val notice = Box(west + 22, noticeTop, east - 22, noticeTop + noticeSize * 1.2f)

    private val signs = minOf(scale.top, noticeTop + 6)
    val credit = Box(east - 52, signs - 48, east - 4, signs)
    val home = Box(west + 4, signs - 48, west + 52, signs)
    val settings = Box(width - right - 54, top, width - right - 6, top + 48)
    val search = Box(settings.left - 48, top, settings.left, top + 48)
    /** Where TalkBack finds what the rain does; nothing is seen there. */
    val spoken = Box(left + 6, top, search.left - 6, top + 48)

    /** What no name of the land and no arrival time may lie on. */
    fun taken(noticed: Boolean, strayed: Boolean): List<Box> = buildList {
        add(Box(0f, (if (noticed) noticeTop else footTop) - 3, width, height))
        add(search.ink())
        add(settings.ink())
        add(credit.ink())
        if (strayed) add(home.ink())
        // The land runs on behind the system's clock, but no word stands under it.
        if (top > 0) add(Box(0f, 0f, width, top))
    }

    /** The sign that is seen within its room for the finger. */
    private fun Box.ink() = Box(left + 10, top + 10, right - 10, bottom - 10)

    /** The share of the glass that lies under words and signs, with their rims of paper. The arrival times have their own. */
    fun covered(at: Float = type): Float {
        val rim = 2 * Halo.reach
        fun words(letters: Int, size: Float) = (letters * size * LETTER + rim) * (size * .95f + rim)
        val across = (width - left - right).coerceAtMost(WIDEST)
        val tabs = TAB_WORDS.sumOf { words(it.length, TAB * at).toDouble() }.toFloat()
        val notice = (across - 44) * (NOTICE * at + rim)
        return (tabs + words(18, TIME * at) + notice + (across - 87) * 9 + 5 * 26 * 26) / (width * height)
    }

    /** Whether the place of the map has left the part of the glass on which it can be seen. */
    fun lost(camera: Camera, x: Double, y: Double): Boolean {
        val sx = camera.screenX(x, y)
        val sy = camera.screenY(x, y)
        return abs(sx - width / 2) > width / 2 - 6 || sy < top || sy > footTop
    }

    companion object {
        /** Height of the page words' room for the finger, above the system's bar. */
        const val TABS = 48f
        /** Material's navigation bar sets the middle of its words so far above its own foot. */
        const val TAB_MIDDLE = 22f
        const val TAB = 15f
        const val TIME = 15.5f
        const val NOTICE = 14.5f
        const val KNOB = 5f
        val TAB_WORDS = listOf("Weather", "Radar", "Plumes", "Alerts")
        private const val LARGEST = 1.6f
        /** Together with the arrival times and a reading, which have their own shares, no more than a fifth. */
        private const val SHARE = .10f
        private const val WIDEST = 640f
        /** Height of a capital and mean width of a letter of Texturina, in parts of its size. */
        private const val CAPITAL = .7f
        private const val LETTER = .56f
    }
}
