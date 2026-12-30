package zone.disinfo.wx.map.words

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** A number that stands on the land, web mercator 0 to 1, in the middle of its spot, [turn] degrees clockwise from the east. [zoom]: the one for which its place was chosen. [ground]: the colour round it. [below]: what stands small beneath it. [unit]: what stands small after it. */
data class AirMark(val x: Double, val y: Double, val text: String, val size: Float, val color: Int, val zoom: Double, val turn: Float = 0f, val ground: Int = Halo.PAPER, val below: String? = null, val unit: String? = null) {
    val whole get() = if (unit == null) text else "$text $unit"
}

/**
 * The words of a layer of the air: its numbers, which only fade, and the reading of a touched spot. All in one frame, as those of the rain, so that
 * they are drawn alike and lie on the ground that is on the glass.
 */
@Stable
class AirWords(private val measure: Measure) {
    var frame by mutableStateOf(WordsFrame.NONE)
        private set

    private class Shown(var mark: AirMark, var presence: Float, var leaving: Boolean = false)

    private val shown = ArrayList<Shown>()
    private val stage = WordsStage()
    private var wall = 0L

    fun width(text: String, size: Float) = measure.width(text, Face.SURVEY_ITALIC, size, 0f)

    /** With its [unit], which is small. */
    fun width(text: String, unit: String?, size: Float) = width(text, size) + if (unit == null) 0f else width(" $unit", size * UNIT)

    /** [reading]: what the touched spot says, and where. */
    fun draw(
        marks: List<AirMark>, camera: Camera, around: Surroundings, reading: Pair<Touched, SpotWords>?, large: Float,
        wallMillis: Long, still: Boolean, calm: Float, inks: RainInks = RainInks(),
    ): WordsFrame {
        val told = reading?.let { (at, says) -> Reading(at.x, at.y, says.figure(large, camera.width, camera.height, measure), inks.plain) }
        val base = stage.frame(camera, 0, around, inks, wallMillis, still, calm, told)
        val passed = if (wall == 0L) 0f else (wallMillis - wall).coerceIn(0, 64) / 1000f
        wall = wallMillis
        for (s in shown) {
            val now = marks.firstOrNull { it.x == s.mark.x && it.y == s.mark.y }
            s.leaving = now == null
            if (now != null) s.mark = now
        }
        for (m in marks) if (shown.none { it.mark === m }) shown += Shown(m, 0f)
        for (s in shown) s.presence = when {
            still -> if (s.leaving) 0f else 1f
            s.leaving -> s.presence - passed / .2f
            else -> min(1f, s.presence + passed / .35f)
        }
        shown.removeAll { it.leaving && it.presence <= 0f }
        val glass = Box(0f, 0f, camera.width, camera.height)
        val names = around.names.map { it.on(camera) }
        val letters = ArrayList<Letter>()
        val boxes = ArrayList<Box>()
        for (s in shown) {
            val m = s.mark
            val size = m.size * large
            val color = if (inks.night) inks.plain else m.color
            val half = width(m.whole, size) / 2
            val x = camera.screenX(m.x, m.y)
            val y = camera.screenY(m.x, m.y)
            val turn = upright(m.turn - camera.bearing.toFloat())
            val small = BELOW * large
            val b = slanted(x, y, half + 2, size * .42f, turn)
            var a = ease(s.presence) * calm * ease(b.inside(glass) / 8) * ease((.9f - abs(camera.zoom - m.zoom).toFloat()) / .4f)
            fun free(b: Box): Float {
                var a = 1f
                for (f in around.furniture) a *= ease(f.gap(b) / 8)
                for (n in names) a *= ease(n.gap(b) / 3)
                base.reading?.let { a *= ease(it.gap(b) / 8) }
                return a
            }
            a *= free(b)
            if (a < .004f) continue
            boxes += b
            letters += Letter(m.whole, x - half, y + size * MIDDLE, size, 0f, Face.SURVEY_ITALIC, color, a, turn, m.ground)
            // What stands beneath may be broader than the number: where there is no room for it the number stands alone.
            if (m.below != null) {
                val wide = width(m.below, small) / 2
                val under = Box(x - wide - 2, b.bottom, x + wide + 2, b.bottom + small * 1.2f)
                val there = a * free(under) * ease(under.inside(glass) / 8)
                if (there >= .004f) {
                    boxes += under
                    letters += Letter(m.below, x - wide, y + size * MIDDLE + small * 1.15f, small, 0f, Face.SURVEY_ITALIC, color, there, 0f, m.ground)
                }
            }
        }
        val made = base.copy(letters = letters + base.letters, times = boxes, moving = base.moving || shown.any { it.leaving || it.presence < 1f })
        if (made != frame) frame = made
        return made
    }

    fun clear() {
        shown.clear()
        frame = WordsFrame.NONE
    }

    companion object {
        /** Size of what stands beneath a number, dp. */
        const val BELOW = 9.6f
        /** Size of a unit, in parts of its number. */
        const val UNIT = .62f

        /** So that nothing stands on its head, -90 to 90. */
        fun upright(turn: Float): Float {
            val t = turn.mod(180f)
            return if (t > 90) t - 180 else t
        }

        /** The room of a word that stands aslant. */
        fun slanted(x: Float, y: Float, half: Float, high: Float, turn: Float): Box {
            val c = abs(cos(Math.toRadians(turn.toDouble()))).toFloat()
            val s = abs(sin(Math.toRadians(turn.toDouble()))).toFloat()
            return Box.around(x, y, half * c + high * s, half * s + high * c, half * s + high * c)
        }
    }
}
