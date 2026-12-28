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

/** What the map knows when it draws. [rain] is read on another thread and must not change; null: there is no radar to read. */
data class RainMoment(
    val rain: RainOverTime?,
    val camera: Camera,
    val occasion: Occasion,
    /** The spot the spoken sentence is about, web mercator 0..1: the person's place or the middle of the map. */
    val placeX: Double,
    val placeY: Double,
    val around: Surroundings,
    val inks: RainInks = RainInks(),
    val largeType: Float = 1f,
    /** No finger is on the map or the time scale and the names have been read anew. */
    val settled: Boolean = true,
    /** Reduced motion: nothing fades. */
    val still: Boolean = false,
    /** Where a finger asked what the weather is. */
    val touched: Touched? = null,
    /** The last minute that may be told, as the time scale has it: an old scan says nothing of the time after it. */
    val until: Long = Long.MAX_VALUE,
    /** What the words of the page leave of the glass for arrival times and a reading, see [RainWordsState]. */
    val room: Float = 1f,
)

/**
 * Holds the rain's words between the map's loop and the screen. [draw] is called by the map for
 * each picture it paints, on the main thread; it is quick, and lines are planned on a thread of
 * their own, always for the newest moment.
 */
@Stable
class RainWordsState(private val scope: CoroutineScope, private val measure: Measure) {
    var frame by mutableStateOf(WordsFrame.NONE)
        private set

    /** What the rain does, for TalkBack. It is not written on the map. */
    var told by mutableStateOf<Headline?>(null)
        private set

    /** Plans were made that [draw] has not shown yet: the map asks this to draw once more. */
    var onChanged: () -> Unit = {}

    private val stage = WordsStage()
    private val planner = LinesPlanner()
    private val teller = HeadlineTeller()
    private var plan = LinesPlan.NONE
    private var story: Pair<Any, RainStory>? = null
    private var asked: List<Any?>? = null
    private val waiting = AtomicReference<Request?>(null)
    private var working = false

    private data class Request(val rain: RainOverTime, val moment: RainMoment, val share: Float)

    /** [wallMillis] from a clock that never jumps. [coming]: the first pictures are still on their way. */
    fun draw(
        moment: RainMoment,
        wallMillis: Long,
        coming: Boolean = false,
        /** 0 while the map flies under the finger, see [Haste]. */
        calm: Float = 1f,
    ): WordsFrame {
        if (moment.rain == null) {
            told = teller.tell(null, moment.occasion, coming)
            stage.clear()
            plan = LinesPlan.NONE
            asked = null
            waiting.set(null)
        } else {
            // Until the story of a new scan is ready the old words stay.
            story?.takeIf { it.first == storyKey(moment) }?.let { told = teller.tell(it.second, moment.occasion) }
        }
        val figure = moment.touched?.let {
            val says = SpotWords.of(moment.rain, it, moment.occasion.shown)
            says to says.figure(moment.largeType, moment.camera.width, moment.camera.height, measure)
        }
        if (moment.rain != null) {
            val glass = moment.camera.width * moment.camera.height
            ask(moment, moment.rain, share(moment.room, figure?.second, glass))
        }
        val f =
            stage.frame(
                moment.camera,
                moment.occasion.shown,
                moment.around,
                moment.inks,
                wallMillis,
                moment.still,
                calm,
                figure?.let { (it, words) ->
                    Reading(
                        moment.touched.x, moment.touched.y, words,
                        if (it.step == 0) moment.inks.plain else moment.inks.of(it.step, it.kind),
                    )
                },
            )
        if (f != frame) frame = f
        return f
    }

    /** The map shows something else for a while. */
    fun clear() {
        stage.clear()
        plan = LinesPlan.NONE
        asked = null
        waiting.set(null)
        frame = WordsFrame.NONE
    }

    private fun storyKey(m: RainMoment): Any = listOf(m.rain?.revision, m.placeX, m.placeY)

    private fun ask(m: RainMoment, rain: RainOverTime, share: Float) {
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
                share,
                // Lines stand while they are true: a scan that turns old takes back what it told.
                minOf(m.until, rain.until),
                after(m)?.div(15_000),
            )
        if (key == asked) return
        asked = key
        waiting.set(Request(rain, m, share))
        if (working) return
        working = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                while (true) {
                    val (rainNow, now, room) = waiting.getAndSet(null) ?: break
                    val before = plan
                    val oldStory = story
                    val storyKey = storyKey(now)
                    val (made, tale) =
                        withContext(thread) {
                            val tale =
                                if (oldStory?.first == storyKey) oldStory.second
                                else RainStory.of(rainNow, now.placeX, now.placeY)
                            planner.plan(
                                LinesRequest(
                                    rainNow,
                                    now.camera,
                                    now.occasion.shown,
                                    now.occasion.clock,
                                    now.around,
                                    measure,
                                    now.largeType,
                                    minOf(now.until, rainNow.until),
                                    after(now) ?: Long.MIN_VALUE,
                                    room,
                                    now.settled,
                                ),
                                before,
                            ) to tale
                        }
                    if (asked == null) break // the radar went away meanwhile
                    story = storyKey to tale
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

    /** A map that follows the clock but stands at its newest scan does not announce what has come since. */
    private fun after(m: RainMoment): Long? = m.occasion.now.takeIf { m.occasion.live }

    internal companion object {
        /** Of the glass for the arrival times: what the page and the reading leave, in steps that no eye sees. */
        fun share(room: Float, reading: Figure?, glass: Float): Float =
            ((room - (reading?.box(0f, 0f)?.area ?: 0f) / glass) * 200).toInt().coerceAtLeast(0).div(200f).coerceAtMost(LinesPlanner.SHARE)

        private val thread =
            Executors.newSingleThreadExecutor {
                    Thread(it, "wx-rain-words").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY - 1
                    }
                }
                .asCoroutineDispatcher()
    }
}
