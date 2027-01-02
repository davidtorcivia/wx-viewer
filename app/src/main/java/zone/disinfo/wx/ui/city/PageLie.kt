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
        /** The name of the place at the head of every page. */
        val TOP = Face(20.5f, 620)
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

/** How the words of the foot stand: in one row; or, for very large letters and in very small windows, three over two with no hours over them. */
internal enum class FootRows { One, Fold }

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
    /**
     * How short of room a page with its words beside the picture is, in a window that shares the glass with another app: 1, its strip is as low as that of an upright page and the small line
     * is not there; 2, the hours are not there either and the links stand in two rows of three.
     */
    val short: Int = 0,
    /** The lower edge of the room for words, whatever a stop says: so the picture never jumps, neither while the hours turn nor when a new answer says more or less. See [PageRoom]. */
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
    /** How high the place is that a finger finds at the head. */
    val tap = max(TAP, 22 * letters)

    /** The first line under the names. */
    val date = namesFoot + if (beside) 14f else (if (beam) 22f else 13f) * grow

    /** "Details" at the end of that line: its letters grow no further than there is room, and its place for a finger begins under that of the names. */
    val doorLetters = min(letters, 1.35f)
    val door = 68 * doorLetters + left + 12
    val doorTop = max(date + 8.5f * letters - FINGER / 2, names + 11 * letters + tap / 2)
    val dateRoom = room - left - door

    /** On a low page there is no small line, and the headline is a little smaller. */
    val low = !beside && height < 680
    val leadSize = 31 * (.484f * letters + .516f * min(1f, .4f + .6f * grow)) * lead * if (low) .9f else 1f
    val leadLine = leadSize * 1.129f
    val hasLine = !low && short == 0
    val headline = date + 17 * letters + if (beside) 2 else 0
    val lineAir = if (beside) 5f else 6 * grow
    /** How broad the small line may run. Very large letters would reach what stands at the edge of the picture. */
    val lineRoom = if (!beside && type > LARGE) min(room - 2 * left, room * .76f - left) else room - 2 * left

    /** Under the lowest words: clear of the bar of the system, whose thin line needs less than its three buttons. */
    private val under = if (bottom > 32) bottom else max(4f, bottom - 8)

    /** The strip of hours: how much of its picture is seen, and with the labels under it. */
    val strip = if (rows == FootRows.Fold) 3f else if (beside && short == 0) 60f else 44f
    val reel = if (rows == FootRows.Fold) strip else strip + (if (beside) 38 else 40) * letters

    /** Beside a small picture the three pillars of links come nearer to the edges than all other words. */
    val footSide = if (beside && rows == FootRows.Fold) ((room - 160) / 2).coerceIn(12f, SIDE) else if (beside) 20f else 24f
    val linkSize: Float = when (rows) {
        FootRows.One -> min(13f * letters, cell / WORD)
        FootRows.Fold -> min(min(15.2f * letters, 28f), if (beside) (room - 2 * footSide - 2 * LEAST_GAP) / PILLARS else room * .066f)
    }
    val linkLine = linkSize * 1.3f
    /** The five signs of the foot stand in columns of one breadth, [FOOT_SIDE] from the edges. */
    val cell get() = (room - 2 * FOOT_SIDE) / 5
    /** How high each of the two rows of very large letters is. */
    val fold = max(48f, linkLine)
    /** From the strip to the words of the first row. */
    val links = if (rows == FootRows.Fold) 2f else 0f
    /** The upper edge of the foot. */
    val foot: Float = if (rows == FootRows.Fold) height - reel - links - 2 * fold - (if (bottom > 32) bottom else max(4f, under - 9))
    else height - reel - FOOT_ROW - under

    /** Whether the words are clear of the foot, on an upright page with a small number between them. */
    val isClear: Boolean get() = air >= 0

    /** So much lower the words could go. */
    val air: Float get() = foot - words - if (beside) 6f else 10 * letters + SMALL_NUMBER

    /** The number beside the picture: between the words and the foot. Null: too little room, or it stands over the picture anyway. */
    val numberBeside: Float? = (foot - 22 - words).takeIf { beside && !broad && it >= 46 }?.coerceAtMost(100f)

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
        /** How high the row of words in the foot is, and all of it answers a finger. */
        const val FOOT_ROW = 62f
        const val FOOT_SIDE = 8f
        /** The square of a sign's seal. */
        const val SIGN = 34f
        /** Its five words are so many em broad, and so many dp are between two of them at least where the letters give way. */
        /** The widest word of the foot in em, with the air beside it. */
        private const val WORD = 4.6f
        /** Letters over so many times the plain size are very large. */
        private const val LARGE = 1.4f
        /** However large the letters are, so much of a page on its side is the picture's. */
        private const val LEAST_PICTURE = 100f
        /** Letters of all sizes that stand in one row share a baseline: so many em under the middle of the line. */
        const val SEAT = .35f
        /** And those of the words over the picture. */
        const val WORDS_SEAT = .48f

        /** The words of the foot, in their order. */
        fun links(away: Boolean) = listOf(if (away) NOW else WEATHER, TEN_DAYS) + PageDoors.PAGES
        const val NOW = "Now"
        const val WEATHER = "Weather"
        const val DETAILS = "Details"
        const val TEN_DAYS = "Ten days"

        fun weight(link: String) = when (link) {
            WEATHER, NOW -> 620
            DETAILS -> 600
            else -> 460
        }

        /** Says how broad a [text] runs in dp, in one line. */
        fun interface Ruler {
            fun width(text: String, size: Float, face: Face): Float
        }

        /** The page on which every one of [stops] has room for its words, laid as the web page lays it. */
        fun fit(width: Float, height: Float, top: Float, bottom: Float, type: Float, beam: Boolean, stops: List<PageStop>, ruler: Ruler): PageLie =
            fit(width, height, top, bottom, type, beam, stops.map { it.headline }, stops.mapNotNull { it.line }, ruler)

        fun fit(width: Float, height: Float, top: Float, bottom: Float, type: Float, beam: Boolean, headlines: List<List<String>>, small: List<String>, ruler: Ruler): PageLie {
            val leads = headlines.map { it.map(::glued) }.distinct()
            val lines = small.map(::glued).distinct()
            fun PageLie.long(link: String, size: Float) = ruler.width(link, size, Face(15f, weight(link)))
            /** Whether three pillars of words fit beside one another. */
            fun three(lie: PageLie) = PILLAR.sumOf { all -> all.maxOf { lie.long(it, lie.linkSize) }.toDouble() } + 2 * LEAST_GAP <= lie.room - 2 * lie.footSide
            fun isLinked(lie: PageLie) = when (lie.rows) {
                FootRows.One -> true
                FootRows.Fold -> three(lie)
            }
            fun laid(lie: PageLie): PageLie {
                val one = lie.copy(rows = FootRows.One)
                val rows = if (!lie.beside && lie.type > LARGE || lie.short == 2 || one.linkSize < LEAST_LINK || links(false).any { one.long(it, one.linkSize) + LEAST_GAP > one.cell }) FootRows.Fold else FootRows.One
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
                    val isClear = lie.isClear
                    lie = laid(
                        when {
                            !isClear && lie.lead > lead && (lie.lead > .8f || lie.less * type <= least) -> lie.copy(lead = lie.lead - .05f)
                            !isClear && lie.less * type > least || !isLinked(lie) && lie.less * type > LEAST_LETTERS -> lie.copy(less = lie.less - .0625f / type)
                            else -> return lie
                        }
                    )
                }
            }
            val page = laid(PageLie(width, height, top, bottom, type, beam))
            // What is in the way first is left out first.
            if (page.beside) return (0..2).asSequence().map { eased(page.copy(short = it)) }.run { firstOrNull { it.isClear && isLinked(it) } ?: last() }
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

        /** In smaller letters the words of the foot do not stand in one row. */
        private const val LEAST_LINK = 11f

        /** The words of the foot in very large letters, one pillar beside the other. */
        val PILLAR = listOf(listOf(WEATHER, "Plumes"), listOf(TEN_DAYS, "Alerts"), listOf("Radar"))

        /** Dp between two words of the foot. */
        private const val LEAST_GAP = 7f

        /** How many rows [text] takes, broken between words as late as possible. */
        fun rowsOf(text: String, broad: Float, width: (String) -> Float): Int {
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
