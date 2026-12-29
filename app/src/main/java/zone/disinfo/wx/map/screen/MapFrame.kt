package zone.disinfo.wx.map.screen

import kotlin.math.abs
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.Halo

/**
 * Where the few words and signs of the page lie on the map, dp on the glass. The map itself fills all of it, also behind
 * the system's bars, whose heights are [top] and [bottom]. [largeType]: how much larger than usual the person reads.
 * [noticeLines]: on a narrow glass, or in large type, the line that says what is wrong is broken in two.
 */
internal data class MapFrame(
    val width: Float,
    val height: Float,
    val top: Float = 0f,
    val bottom: Float = 0f,
    val left: Float = 0f,
    val right: Float = 0f,
    val largeType: Float = 1f,
    val noticeLines: Int = 1,
    /** Letters of the word top left; a long one costs the largest type a little. */
    val letters: Int = RAIN,
) {
    /** How far all words of the page grow with the person's type, the page words too. */
    val type: Float = grown(width, height, largeType, letters)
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
    val signMiddle = floor - SIGN_MIDDLE

    /** Top of all that stands at the foot while nothing is wrong. */
    val footTop = timeBase - timeSize * CAPITAL - 1.5f
    private val noticeTop = footTop - 5 - noticeLines * noticeSize * LINE

    /** For the finger both reach a little up into the map, where nothing of them is seen. */
    val play = Box(west + 4, floor - TABS - 48, west + 52, floor - TABS)
    val scale = Box(west + 52, floor - TABS - 48, east, floor - TABS)
    val notice = Box(west + 22, noticeTop, east - 22, noticeTop + noticeLines * noticeSize * LINE)

    private val signs = minOf(scale.top, noticeTop + 6)
    val credit = Box(east - 52, signs - 48, east - 4, signs)
    val here = Box(west + 4, signs - 48, west + 52, signs)
    /** Over it, or beside it where the glass is low, and only while a chosen place is out of sight, the way back to that. */
    val home = if (height < LOW_GLASS) here.shifted(48f, 0f) else here.shifted(0f, -48f)
    val settings = Box(width - right - 54, top, width - right - 6, top + 48)
    val search = Box(settings.left - 48, top, settings.left, top + 48)

    /** The word that says what is shown, top left, in a room for the finger. It is large already, so it grows only as far as every glass allows. */
    val layerSize = LAYER * minOf(type, LEAST)
    val layer = Box(left + 6, top, left + 6 + 12 + LAYER_WIDE * layerSize + NOTCH_AWAY, top + ROW)

    /** Beside it TalkBack finds what the weather does; nothing is seen there. */
    val spoken = Box(layer.right, top, search.left - 6, top + ROW)

    /** The rooms of [count] words that lead to the other layers: a column that begins under the first, two beside each other where the glass is low. */
    fun choices(count: Int): List<Box> {
        val wide = layer.right - layer.left
        // The sign that leads back stands at the foot of the same column.
        val high = ((home.top - layer.top) / ROW).toInt().coerceAtLeast(1)
        return List(count) { layer.shifted((it / high) * wide, (it % high) * ROW) }
    }

    /** Whose land this is, in full, while the map opens: beside the way back, in as many lines as the glass needs. */
    val ownersSize = OWNERS * type
    val ownersLines = if (OWNERS_WIDE * ownersSize <= credit.right - home.right - 12) 1 else 2
    val owners: Box = run {
        val foot = credit.top + LOW + ownersSize * LINE / 2
        val wide = (if (ownersLines == 1) OWNERS_WIDE else OWNERS_HALF) * ownersSize
        Box(credit.right - 6 - wide, foot - ownersLines * ownersSize * LINE, credit.right - 6, foot)
    }

    /** What no name of the land and no arrival time may lie on. [naming]: [owners] stands there. [open]: so many words of the choice of layers. */
    fun taken(noticed: Boolean, strayed: Boolean, naming: Boolean = false, open: Int = 0): List<Box> = buildList {
        add(Box(0f, (if (noticed) noticeTop else footTop) - 3, width, height))
        add(search.ink())
        add(settings.ink())
        add(credit.ink(LOW))
        if (naming) add(Box(owners.left - 3, owners.top - 3, owners.right + 3, owners.bottom + 3))
        add(here.ink(LOW))
        if (strayed) add(home.ink(LOW))
        // The land runs on behind the system's clock, but no word stands under it.
        if (top > 0) add(Box(0f, 0f, width, top))
        for (b in if (open > 0) choices(open) else listOf(layer)) add(Box(b.left, (b.top + b.bottom - layerSize * LINE) / 2 - 4, b.right, (b.top + b.bottom + layerSize * LINE) / 2 + 4))
    }

    /** The sign that is seen within its room for the finger, its rim included. [middle]: where it is drawn, from the top. */
    private fun Box.ink(middle: Float = (bottom - top) / 2) =
        Box((left + right) / 2 - INK, top + middle - INK, (left + right) / 2 + INK, top + middle + INK)

    /** The share of the glass that lies under words and signs, with their rims of paper. */
    fun covered(noticed: Boolean): Float = covered(width - left - right, height, width, type, if (noticed) noticeLines else 0, letters)

    /** What is left of the fifth for the arrival times: whatever the words of the page and a reading of [reading] leave. */
    fun left(noticed: Boolean, reading: Float = 0f): Float = (FIFTH - covered(noticed) - reading).coerceAtLeast(0f)

    /** Whether the place of the map has left the part of the glass on which it can be seen. */
    fun lost(camera: Camera, x: Double, y: Double): Boolean {
        val sx = camera.screenX(x, y)
        val sy = camera.screenY(x, y)
        return abs(sx - width / 2) > width / 2 - 6 || sy < top || sy > footTop
    }

    companion object {
        /** Height of the page words' room for the finger, above the system's bar. */
        const val TABS = 48f
        /** The signs of the pages, without their words: these would cost the map more glass than it can give. Their middle stands so far above the foot's end. */
        const val SIGN = 27f
        const val SIGN_MIDDLE = 19f
        const val TIME = 15.5f
        const val NOTICE = 14.5f
        const val KNOB = 5f
        /** The word for what the map shows, how wide the longest may be in parts of its size, and the height of its room for the finger. */
        const val LAYER = 19f
        private const val LAYER_WIDE = 6.4f
        /** The notch after it, dp from the last letter to its middle, and its width. */
        const val NOTCH_AWAY = 8f
        const val NOTCH = 6.4f
        /** Letters of the word over the rain, and one more: only there arrival times share the glass with it. */
        private const val RAIN = 5
        const val ROW = 48f
        /** The signs near the foot stand low in their rooms, dp from the top of these. */
        const val LOW = 32f
        /** Half a sign with its rim. */
        const val INK = 14f
        /** The needle of the way back is slimmer, square dp with its rim. */
        private const val PIN = 21f * 27f
        private const val LOW_GLASS = 480f
        /** From line to line, in parts of the type's size. */
        const val LINE = 1.2f
        const val OWNERS = 11.5f
        /** Width of the credit and of its longer half, in parts of its size: measured, and a little more. */
        const val OWNERS_WIDE = 27.2f
        const val OWNERS_HALF = 14.6f
        private const val LARGEST = 1.6f
        /** Whoever asks for large type gets at least so much of it, on every glass; the arrival times make room. */
        private const val LEAST = 1.3f
        /** Of the glass for the words of the page; beyond it type grows no further than [LEAST]. */
        private const val SHARE = .114f
        /** All words, signs and arrival times together leave four fifths of the map to be seen. */
        const val FIFTH = .2f
        private const val WIDEST = 640f
        /** Height of a capital and mean width of a letter of Texturina, in parts of its size. */
        private const val CAPITAL = .7f
        private const val LETTER = .56f

        /** The one rule by which the words of the map page grow. */
        fun grown(width: Float, height: Float, largeType: Float, letters: Int = RAIN): Float {
            var t = largeType.coerceIn(1f, LARGEST)
            while (t > LEAST && covered(width, height, width, t, 1, letters) > SHARE) t = maxOf(LEAST, t - .05f)
            return t
        }

        private fun covered(across: Float, height: Float, width: Float, type: Float, notice: Int, letters: Int): Float {
            val rim = 2 * Halo.reach
            fun words(letters: Int, size: Float) = (letters * size * LETTER + rim) * (size * .95f + rim)
            val wide = across.coerceAtMost(WIDEST)
            val layer = words(letters, LAYER * minOf(type, LEAST)) + (NOTCH_AWAY + NOTCH / 2) * (NOTCH + rim)
            val tabs = 5 * (SIGN + rim) * (SIGN + rim)
            val line = if (notice > 0) (wide - 44) * (notice * NOTICE * type * LINE + rim) else 0f
            return (tabs + layer + words(18, TIME * type) + line + (wide - 87) * 9 + 5 * 26 * 26 + PIN) / (width * height)
        }
    }
}
