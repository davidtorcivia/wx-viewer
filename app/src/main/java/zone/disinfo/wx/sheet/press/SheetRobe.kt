package zone.disinfo.wx.sheet.press

import kotlin.math.floor

/** One drawing of something that moves, and for how many beats it stands; without a [sheet] nothing is there meanwhile. */
internal class Turn(val sheet: Laid?, val beats: Int)

/**
 * Drawings one after the other, then a pause of [least] to [most] beats: `turnAt` of press.js. Whole numbers throughout, so that every press shows the same one at the same moment, and two that are told the same go together.
 * At the marked moment, and where nothing may move, the drawing [still] stands.
 */
internal class Turns(val all: List<Turn>, private val least: Int, private val most: Int, private val seed: Int, still: Int) {
    private val before = all.take(still).sumOf { it.beats }
    /** A round is as long as all drawings and the longest pause. */
    private val round = all.sumOf { it.beats } + most

    /** What lies there on a [beat]; 0 is the marked moment. */
    fun at(beat: Long): Laid? {
        var k = beat + before
        val i = Math.floorDiv(k, round.toLong())
        k -= i * round
        // Every round but the first begins a little late, by chance.
        if (i != 0L) k -= floor(Chance.hc(i.toInt(), seed, 71) * (most - least + 1)).toLong()
        if (k < 0) return null
        for (t in all) {
            if (k < t.beats) return t.sheet
            k -= t.beats
        }
        return null
    }
}

/**
 * What a day lays over a land, `<land>-<day>.dress`, FORMAT.md 12: who comes, and who of the land stays away. Its parts are numbered on behind those of the land. [quiet]: in these hours everybody of the land is away who is not in
 * [stay]; [gone]: away the whole day. Both name somebody or his [Somebody.who].
 */
internal class Robe(val day: String, val company: List<Somebody>, val shadows: List<Shadow>, private val quiet: Span?, private val stay: Set<String>, private val gone: Set<String>, val parts: List<SheetReader.Part>, val store: Int, val file: ByteArray) {
    /** Whether somebody of the land may be there at this hour. */
    fun leaves(c: Somebody, clock: Double): Boolean = c.who !in gone && c.id !in gone && (quiet == null || clock !in quiet || c.who in stay || c.id in stay)
}
