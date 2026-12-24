package zone.disinfo.wx.map.words

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the map knows when it draws. [rain] is read on another thread and must not change. */
data class RainMoment(
    val rain: RainOverTime,
    val camera: Camera,
    val occasion: Occasion,
    /** The spot the headline speaks for, web mercator 0..1: the person's place or the middle. */
    val placeX: Double,
    val placeY: Double,
    val around: Surroundings,
    val inks: RainInks = RainInks(),
    val ink: LandInk = LandInk.NONE,
    val largeType: Float = 1f,
    /** No finger is on the map or the time scale and the names have been read anew. */
    val settled: Boolean = true,
    /** Reduced motion: nothing fades. */
    val still: Boolean = false,
)

/**
 * Holds the rain's words between the map's loop and the screen. [draw] is called by the map for
 * each picture it paints, on the main thread; it is quick, and lines are planned on a thread of
 * their own, always for the newest moment. The bare paper of the returned frame belongs to the same
 * picture of paint.
 */
@Stable
class RainWordsState(private val scope: CoroutineScope, private val measure: Measure) {
    var frame by mutableStateOf(WordsFrame.NONE)
        private set

    var headline by mutableStateOf<Headline?>(null)
        private set

    /** The headline's box on the glass, dp, as laid out. Set by [RainHeadline]. */
    var headlineBox by mutableStateOf<Box?>(null)

    /** Plans were made that [draw] has not shown yet: the map asks this to draw once more. */
    var onChanged: () -> Unit = {}

    private val stage = WordsStage()
    private val planner = LinesPlanner()
    private val teller = HeadlineTeller()
    private var plan = LinesPlan.NONE
    private var story: Pair<Any, RainStory>? = null
    private var asked: List<Any?>? = null
    private val waiting = AtomicReference<Pair<List<Any?>, RainMoment>?>(null)
    private var working = false

    /** [wallMillis] from a clock that never jumps. Null [moment]: there is no radar to read. */
    fun draw(
        moment: RainMoment?,
        occasion: Occasion,
        wallMillis: Long,
        coming: Boolean = false,
        /** 0 while the map flies under the finger, see [Haste]. */
        calm: Float = 1f,
    ): WordsFrame {
        if (moment == null) {
            headline = teller.tell(null, occasion, coming)
            stage.clear()
            plan = LinesPlan.NONE
            asked = null
            waiting.set(null)
            return WordsFrame.NONE.also { frame = it }
        }
        val told = story?.takeIf { it.first == storyKey(moment) }?.second
        // Until the story of a new scan is ready the old words stay.
        if (told != null) headline = teller.tell(told, moment.occasion)
        val around =
            headlineBox?.let {
                moment.around.copy(furniture = moment.around.furniture + it)
            } ?: moment.around
        val full = moment.copy(around = around)
        ask(full)
        val f =
            stage.frame(
                moment.camera,
                moment.occasion.shown,
                around,
                moment.inks,
                wallMillis,
                moment.still,
                headlineBox,
                calm,
            )
        if (f != frame) frame = f
        return f
    }

    private fun storyKey(m: RainMoment): Any = listOf(m.rain.revision, m.placeX, m.placeY)

    private fun ask(m: RainMoment) {
        // Lines belong to the land and the hour; a plan holds while neither has really changed.
        val key =
            listOf(
                storyKey(m),
                m.camera.takeIf { m.settled } ?: roughly(m.camera),
                m.occasion.shown / 15_000,
                m.occasion.clock,
                m.around,
                m.settled,
                m.largeType,
                headline?.change,
            )
        if (key == asked) return
        asked = key
        waiting.set(key to m)
        if (working) return
        working = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                while (true) {
                    val (_, now) = waiting.getAndSet(null) ?: break
                    val before = plan
                    val oldStory = story
                    val storyKey = storyKey(now)
                    val change = headline?.change
                    val (made, told) =
                        withContext(thread) {
                            val told =
                                if (oldStory?.first == storyKey) oldStory.second
                                else RainStory.of(now.rain, now.placeX, now.placeY)
                            planner.plan(
                                LinesRequest(
                                    now.rain,
                                    now.camera,
                                    now.occasion.shown,
                                    now.occasion.clock,
                                    now.around,
                                    measure,
                                    change,
                                    now.ink,
                                    now.largeType,
                                    now.settled,
                                ),
                                before,
                            ) to told
                        }
                    if (asked == null) break // the radar went away meanwhile
                    story = storyKey to told
                    plan = made
                    stage.take(made)
                    onChanged()
                }
            } finally {
                working = false
            }
        }
    }

    private fun roughly(c: Camera): Any {
        val step = 64 / c.scale
        return listOf(
            Math.round(c.x / step),
            Math.round(c.y / step),
            Math.round(c.zoom * 8),
            c.width,
            c.height,
            Math.round(abs(c.bearing) / 5),
        )
    }

    private companion object {
        val thread =
            Executors.newSingleThreadExecutor {
                    Thread(it, "wx-rain-words").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY - 1
                    }
                }
                .asCoroutineDispatcher()
    }
}
