package zone.disinfo.wx.map.words

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.min

/** A number that stands on the land, web mercator 0 to 1, in the middle of its spot. [zoom]: the one for which its place was chosen. */
data class AirMark(val x: Double, val y: Double, val text: String, val size: Float, val color: Int, val zoom: Double)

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

    /** [reading]: what the touched spot says, and where. */
    fun draw(
        marks: List<AirMark>, camera: Camera, around: Surroundings, reading: Pair<Touched, SpotWords>?, large: Float,
        wallMillis: Long, still: Boolean, calm: Float,
    ): WordsFrame {
        val told = reading?.let { (at, says) -> Reading(at.x, at.y, says.figure(large, camera.width, camera.height, measure), PLAIN) }
        val base = stage.frame(camera, 0, around, RainInks(), wallMillis, still, calm, told)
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
            val half = width(m.text, size) / 2
            val x = camera.screenX(m.x, m.y)
            val y = camera.screenY(m.x, m.y)
            val b = Box.around(x, y, half + 2, size * .42f, size * .42f)
            var a = ease(s.presence) * calm * ease(b.inside(glass) / 8) * ease((.9f - abs(camera.zoom - m.zoom).toFloat()) / .4f)
            for (f in around.furniture) a *= ease(f.gap(b) / 8)
            for (n in names) a *= ease(n.gap(b) / 3)
            base.reading?.let { a *= ease(it.gap(b) / 8) }
            if (a < .004f) continue
            boxes += b
            letters += Letter(m.text, x - half, y + size * .34f, size, 0f, Face.SURVEY_ITALIC, m.color, a)
        }
        val made = base.copy(letters = letters + base.letters, times = boxes, moving = base.moving || shown.any { it.leaving || it.presence < 1f })
        if (made != frame) frame = made
        return made
    }

    fun clear() {
        shown.clear()
        frame = WordsFrame.NONE
    }

    private companion object {
        val PLAIN = RainInks().plain
    }
}
