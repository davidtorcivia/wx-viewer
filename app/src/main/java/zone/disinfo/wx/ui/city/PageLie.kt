package zone.disinfo.wx.ui.city

import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.ui.webFont

/** One kind of letters: size in dp at the plain size of type, weight, tracking in em. */
internal class Face(val size: Float, val weight: Int, val tracking: Float = 0f) {
    companion object {
        val PLACE = Face(16.5f, 460)
        val HERE = Face(16.5f, 620)
        val DATE = Face(15f, 600)
        val LEAD = Face(31f, 580, -.012f)
        val LINE = Face(16f, 460)
        val HOUR = Face(13.7f, 460, -.012f)
        val NOW = Face(14.5f, 600)
        val TEMPERATURE = Face(17f, 600)
        val LOW = Face(14f, 460, -.01f)
        /** Links over the row of pages, where the foot has two rows. */
        val LINK = Face(14.5f, 600)
        val CARD = Face(14.5f, 460)
        val HEAD = Face(24f, 580, -.01f)
        val FACT = Face(15.5f, 460)
        val VALUE = Face(15.5f, 600)
    }
}

/** How the links of the foot stand: in one row; the page's own two over the pages of the app; or, for very large letters, in two rows of three with no hours over them. */
internal enum class FootRows { One, Two, Fold }

/**
 * Where everything stands on a page of [width] x [height] dp whose edges [top] and [bottom] belong to the system, with the reader's size of type
 * ([type], 1 as the phone comes). All measures are those of the web page, in dp. [fit] makes one in which the words have room.
 */
internal data class PageLie(
    val width: Float, val height: Float, val top: Float, val bottom: Float, val type: Float,
    /** The names of the places stand on a beam of the city; the words begin a little lower then. */
    val beam: Boolean = false,
    /** Where there is little room the headline gives way first, then, beside the picture, all letters. */
    val lead: Float = 1f, val less: Float = 1f,
    val rows: FootRows = FootRows.One,
    /** The small line is needed even on a low page. */
    val must: Boolean = false,
    /**
     * How short of room a page with its words beside the picture is, in a window that shares the glass with another app: 1, its strip is as low as that of an upright page and the small line
     * is not there; 2, the hours are not there either and the links stand in two rows of three.
     */
    val short: Int = 0,
    /** The lower edge of the words, at the stop that has most of them: so the picture never jumps while the hours turn. */
    val words: Float = 0f,
) {
    private val large = (min(width, height) / 640).coerceIn(1f, 1.25f)
    /** A phone on its side with large letters: the words get more of the page, and the number hangs over the picture. */
    private val broad = PageLayout.panel(width.toDouble(), height.toDouble()) > 0 && type > 1.19f && height < 560
    /** What is left of the picture and belongs to the words; 0 where they stand over it. */
    val panel: Float = if (broad) min(round((width * .54f).coerceIn(290f, 500 * large)), width - LEAST_PICTURE) else PageLayout.panel(width.toDouble(), height.toDouble()).toFloat()
    val beside: Boolean = panel > 0
    /** The width that head and foot have. */
    val room: Float = if (beside) panel else width
    val grow = (height / 892).coerceIn(.6f, 1.15f)
    /** The reader's size of letters, as far as the page can follow. */
    private val size = (if (broad) min(type, 1.875f) else type) * less
    /** Letters and lines, against the web page at its plain size. */
    val letters = size * large
    val left = SIDE

    val names = if (beside) max(14f, top) else max(29.8f * grow, top + 10)
    val namesFoot = names + 22 * letters
    /** From one name to the next. Half of it lies before the first one, so on the widest pages it grows no more. */
    val nameGap = min(.06f * room, 2 * left)
    /** From a sign to what is before it. */
    val signGap = .053f * room

    /** The first line under the names. */
    val date = namesFoot + if (beside) 14f else (if (beam) 22f else 13f) * grow

    /** On a low page there is no small line, and the headline is a little smaller. */
    val low = !beside && height < 680
    val leadSize = 31 * (.484f * letters + .516f * min(1f, .4f + .6f * grow)) * lead * if (low) .9f else 1f
    val leadLine = leadSize * 1.129f
    val hasLine = !low && short == 0 || must
    val headline = date + 17 * letters + if (beside) 2 else 0
    val lineAir = if (beside) 5f else 6 * grow
    /** How broad the small line may run. Very large letters would reach what stands at the edge of the picture. */
    val lineRoom = if (!beside && type > LARGE) min(room - 2 * left, room * .76f - left) else room - 2 * left

    /** Under the lowest words: clear of the bar of the system, whose thin line needs less than its three buttons. */
    private val under = if (bottom > 32) bottom + 2 else max(11f, bottom - 6)

    /** The strip of hours: how much of its picture is seen, and with the labels under it. */
    val strip = if (rows == FootRows.Fold) 3f else if (beside && short == 0) 60f else 44f
    val reel = if (rows == FootRows.Fold) strip else strip + (if (beside) 38 else 36) * letters

    /** The letters of the foot are a little smaller where six words are to stand in a narrow row. */
    val narrow = room / size < 410
    /** Beside a small picture the three pillars of links come nearer to the edges than all other words. */
    val footSide = if (beside && rows == FootRows.Fold) ((room - 160) / 2).coerceIn(12f, SIDE) else if (rows != FootRows.One || beside) SIDE else if (narrow) 18f else 24f
    val linkSize: Float = when (rows) {
        FootRows.One -> (if (narrow) 14f else 15f) * letters
        FootRows.Two -> Face.LINK.size * letters
        FootRows.Fold -> min(min(15.2f * letters, 28f), if (beside) (room - 2 * footSide - 2 * LEAST_GAP) / PILLARS else room * .066f)
    }
    val linkLine = if (rows == FootRows.Fold) linkSize * 1.3f else if (rows == FootRows.Two) 18 * letters else 20 * letters
    /** How high each of the two rows of very large letters is. */
    val fold = max(48f, linkLine)
    /** From the strip to the words of the first row, and from there to those of the second, all in the height of the foot. */
    val links = if (rows == FootRows.Fold) 2f else 9f
    val pages = if (rows == FootRows.Two) links + linkLine + if (beside) 4 else 10 else links
    /** The upper edge of the foot. */
    val foot: Float = if (rows == FootRows.Fold) height - reel - links - 2 * fold - (if (bottom > 32) bottom else max(4f, under - 9))
    else height - reel - pages - (if (rows == FootRows.Two) 20 * letters else linkLine) - under

    /** The number beside the picture: between the words and the foot. Null: too little room, or it stands over the picture anyway. */
    val numberBeside: Float? = (foot - 22 - words).takeIf { beside && !broad && it >= if (rows == FootRows.One) 46 else 66 }?.coerceAtMost(100f)

    /**
     * Of [face]; [size] and [line] in dp. The phone's own way to enlarge letters does not come on top of [letters]; it enlarges small ones more than large ones,
     * so the line is told in letters.
     */
    fun style(density: Density, face: Face, line: Float, size: Float = face.size * letters): TextStyle = with(density) {
        TextStyle(
            fontSize = size.dp.toSp(), lineHeight = (line / size).em, fontWeight = FontWeight(face.weight), fontFamily = webFont(size, face.weight), letterSpacing = face.tracking.em,
            fontSynthesis = FontSynthesis.None, platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
    }

    fun leadStyle(density: Density) = style(density, Face.LEAD, leadLine, leadSize)

    companion object {
        const val SIDE = 26f
        /** Letters over so many times the plain size are very large. */
        private const val LARGE = 1.4f
        /** However large the letters are, so much of a page on its side is the picture's. */
        private const val LEAST_PICTURE = 100f
        /** Letters of all sizes that stand in one row share a baseline: so many em under the middle of the line. */
        const val SEAT = .35f
        /** And those of the words over the picture. */
        const val WORDS_SEAT = .48f

        /** The words of the foot, in their order. */
        fun links(away: Boolean) = listOf(if (away) NOW else WEATHER) + PageDoors.PAGES + listOf(DETAILS, TEN_DAYS)
        const val NOW = "Now"
        const val WEATHER = "Weather"
        const val DETAILS = "Details"
        const val TEN_DAYS = "Ten days"

        fun weight(link: String) = when (link) {
            WEATHER, NOW -> 620
            DETAILS, TEN_DAYS -> 600
            else -> 460
        }

        /** Says how broad a [text] runs in dp, in one line. */
        fun interface Ruler {
            fun width(text: String, size: Float, face: Face): Float
        }

        /** The page on which every one of [stops] has room for its words, laid as the web page lays it. */
        fun fit(width: Float, height: Float, top: Float, bottom: Float, type: Float, beam: Boolean, stops: List<PageStop>, ruler: Ruler, must: Boolean = false): PageLie {
            val leads = stops.map { s -> s.headline.map(::glued) }.distinct()
            val lines = stops.mapNotNull { s -> s.line?.let(::glued) }.distinct()
            fun PageLie.long(link: String, size: Float) = ruler.width(link, size, Face(15f, weight(link)))
            /** Whether the pages of the app fit into a row of their own, and Now, Details and Ten days into the one over it. */
            fun four(lie: PageLie): Boolean {
                val pages = (listOf(WEATHER) + PageDoors.PAGES).sumOf { lie.long(it, Face.PLACE.size * lie.letters).toDouble() } + 3 * LEAST_GAP
                val own = listOf(NOW, DETAILS, TEN_DAYS).sumOf { lie.long(it, Face.LINK.size * lie.letters).toDouble() } + 2 * Face.LINK.size * lie.letters * SIGN + 2 * 18
                return max(pages, own) <= lie.room - 2 * SIDE
            }
            /** And whether three pillars of two words fit beside one another. */
            fun three(lie: PageLie) = listOf(WEATHER, DETAILS, TEN_DAYS).zip(PageDoors.PAGES).sumOf { (a, b) -> max(lie.long(a, lie.linkSize), lie.long(b, lie.linkSize)).toDouble() } + 2 * LEAST_GAP <= lie.room - 2 * lie.footSide
            fun isLinked(lie: PageLie) = when (lie.rows) {
                FootRows.One -> true
                FootRows.Two -> four(lie)
                FootRows.Fold -> three(lie)
            }
            /** Whether the words are clear of the foot, on an upright page with a small number between them. */
            fun isClear(lie: PageLie) = lie.words + (if (lie.beside) 6f else 10 * lie.letters + SMALL_NUMBER) <= lie.foot
            fun laid(lie: PageLie): PageLie {
                val six = lie.copy(rows = FootRows.One).run { links(false).sumOf { long(it, linkSize).toDouble() } }
                val rows = when {
                    !lie.beside && lie.type > LARGE || lie.short == 2 -> FootRows.Fold
                    lie.copy(rows = FootRows.One).run { room - 2 * footSide } - six >= 5 * LEAST_GAP -> FootRows.One
                    lie.beside || four(lie) -> FootRows.Two
                    else -> FootRows.Fold
                }
                val broad = lie.room - 2 * lie.left
                val lead = max(2, leads.maxOfOrNull { l -> l.sumOf { rowsOf(it, broad) { t -> ruler.width(t, lie.leadSize, Face.LEAD) } } } ?: 0)
                val line = max(1, lines.maxOfOrNull { rowsOf(it, lie.lineRoom) { t -> ruler.width(t, Face.LINE.size * lie.letters, Face.LINE) } } ?: 0)
                return lie.copy(rows = rows, words = lie.headline + lead * lie.leadLine + if (!lie.hasLine) 0f else lie.lineAir + (if (lie.low) 1 else line) * 20 * lie.letters)
            }
            /** Gives way until the words are clear of the foot and its links fit into their rows. For the words alone all letters fall below the plain size only where nothing is left to be left out. */
            fun eased(page: PageLie): PageLie {
                val least = if (page.beside && page.short < 2) 1f else LEAST_LETTERS
                val lead = if (page.short == 2) .62f else .72f
                var lie = laid(page)
                while (true) {
                    val isClear = isClear(lie)
                    lie = laid(
                        when {
                            !isClear && lie.lead > lead && (lie.lead > .8f || lie.less * type <= least) -> lie.copy(lead = lie.lead - .05f)
                            !isClear && lie.less * type > least || !isLinked(lie) && lie.less * type > LEAST_LETTERS -> lie.copy(less = lie.less - .0625f / type)
                            else -> return lie
                        }
                    )
                }
            }
            val page = laid(PageLie(width, height, top, bottom, type, beam, must = must))
            // What is in the way first is left out first.
            if (page.beside) return (0..2).asSequence().map { eased(page.copy(short = it)) }.run { firstOrNull { isClear(it) && isLinked(it) } ?: last() }
            var lie = page
            if (type > 1.1f) {
                val number = 113 * min(1.12f, min(max(max(height / 892, width / 412), .62f), 1.5f))
                while (lie.lead > .72f && lie.foot - 30 - lie.words < min(number, 113 * width / 392)) lie = laid(lie.copy(lead = lie.lead - .04f))
            }
            return eased(lie)
        }

        /** Dp for the number and its air on the lowest pages. */
        private const val SMALL_NUMBER = 36f
        /** Letters under so many times the plain size shrink no more; none are smaller than .8. */
        private const val LEAST_LETTERS = .86f
        /** The widest words of the three pillars together, in em, and a little more. */
        private const val PILLARS = 12f

        /** Dp between two words of the foot. */
        private const val LEAST_GAP = 7f

        /** How many rows [text] takes, broken between words as late as possible. */
        private fun rowsOf(text: String, broad: Float, width: (String) -> Float): Int {
            if (width(text) <= broad - .5f) return 1
            var rows = 1
            var row = ""
            for (word in text.split(' ')) {
                val longer = if (row.isEmpty()) word else "$row $word"
                if (row.isNotEmpty() && width(longer) > broad - .5f) {
                    rows++
                    row = word
                } else row = longer
            }
            return rows
        }

        private val LOOSE = Regex("(\\d) (AM|PM|mph|km/h|kn|m/s|in|mm)\\b")

        /** A number and what it counts are never parted. */
        fun glued(text: String): String = LOOSE.replace(text, "$1\u00a0$2")
    }
}
