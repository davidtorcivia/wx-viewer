package zone.disinfo.wx.print

import android.os.Bundle
import android.text.format.DateFormat
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import zone.disinfo.wx.ui.land.LandForecast
import zone.disinfo.wx.ui.land.LandHour
import zone.disinfo.wx.ui.land.LandSource
import zone.disinfo.wx.ui.land.LandValue
import zone.disinfo.wx.ui.land.landDrag
import zone.disinfo.wx.ui.land.rememberLandDrag
import zone.disinfo.wx.ui.land.rememberMotion
import zone.disinfo.wx.ui.land.rememberWeatherTime
import zone.disinfo.wx.ui.webFont

/**
 * The living river to look at and to drag through its two days, with the number of pictures a second that reach the
 * screen. Debug app only. The extra "run" goes through all hours once and closes with a line in [report], which also
 * goes to the log under "River".
 */
class RiverActivity : ComponentActivity() {
    /** Reaches zero when a run is over. */
    internal val done = CountDownLatch(1)

    @Volatile
    internal var report = ""
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val source = RiverSource(this)
        val run = intent.getBooleanExtra("run", false)
        setContent {
            River(source, run) { line ->
                Log.i("River", line)
                report += line + "\n"
                done.countDown()
            }
        }
    }
}

private const val HOUR = 3_600_000L
/** Hour 0 of the colour script is two o'clock on a Wednesday afternoon. */
private val FIRST = LocalDate.of(2026, 9, 23).atTime(14, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

/** Two days that are only hours: the river knows no weather yet. */
private val twoDays = LandForecast(
    origin = FIRST,
    stepMillis = HOUR,
    zone = ZoneId.of("UTC"),
    hours = List(49) { LandHour(FIRST + it * HOUR, FIRST + (it + 1) * HOUR, cloud = LandValue.of(0.0, LandSource.Hourly)) },
    days = emptyList(),
    station = null,
    observation = null,
    hoursBuilding = false,
    daysBuilding = false,
)

private enum class Measured { Run, Drag }

@Composable
private fun River(source: RiverSource, runNow: Boolean, say: (String) -> Unit) {
    val script = remember { LightScript(source.file) }
    val meter = remember { LiveMeter() }
    val motion = rememberMotion()
    val picked = rememberWeatherTime("river")
    val drag = rememberLandDrag(picked, twoDays, FIRST, motion)
    var run by remember { mutableStateOf<Float?>(null) }
    var state by remember { mutableStateOf<LiveLoop.State>(LiveLoop.State.Blank) }
    val hour = { run ?: ((drag.time - FIRST).toFloat() / HOUR) }
    // The words change with the stops, not with every picture.
    val stop by remember { derivedStateOf { kotlin.math.floor(hour() + .5f) } }
    val twentyFour = DateFormat.is24HourFormat(LocalContext.current)
    val clock = remember(twentyFour) { DateTimeFormatter.ofPattern("EEEE") to DateTimeFormatter.ofPattern(if (twentyFour) "HH:mm" else "h a") }
    val moment = Instant.ofEpochMilli(FIRST + (stop * HOUR).toLong()).atZone(ZoneOffset.UTC)
    val scope = rememberCoroutineScope()

    suspend fun goThrough() {
        // Not before the chip prints, or the time to make the wood ready would count as slow pictures.
        val ready = withTimeoutOrNull(60_000) {
            while (state is LiveLoop.State.Blank) delay(50)
            state is LiveLoop.State.Live
        }
        if (ready != true) {
            say("No run: ${(state as? LiveLoop.State.Refused)?.why ?: "the chip was not ready within a minute"}")
            return
        }
        meter.reset()
        try {
            val start = withFrameNanos { it }
            while (true) {
                val t = (withFrameNanos { it } - start) / 1e9f
                run = (t * 2).coerceAtMost(LightScript.HOURS)
                if (t * 2 >= LightScript.HOURS) break
            }
            delay(200)
        } finally {
            run = null
        }
        say("Two days in 24 seconds: ${meter.read(LiveMeter.ALL)?.words() ?: "too few pictures to count"}")
    }

    LaunchedEffect(Unit) { if (runNow) goThrough() }
    // A run never rests: from its first picture to its last every moment counts, whatever a hand does. Under a hand it may.
    val measured = if (run != null) Measured.Run else if (drag.moving) Measured.Drag else null
    LaunchedEffect(measured) { if (measured != null) meter.count(hour, resting = measured == Measured.Drag) }
    Box(Modifier.fillMaxSize().background(Color(0xff15130f))) {
        LivingPlace(source, null, hour, Modifier.fillMaxSize(), motion, meter) { state = it }
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .landDrag(drag, "River by the hour") { "${clock.first.format(moment)}, ${clock.second.format(moment)}. ${script.name(stop)}" },
        ) {
            // The colour script knows how dark the print is in two places of the sheet, and has an ink for each.
            val sheet = sheetWidth(maxWidth.value, maxHeight.value).dp / 412
            val left = (maxWidth - sheet * 412) / 2
            val top = maxHeight - sheet * 892
            // The page itself says all this as one value.
            Column(Modifier.offset(left + sheet * 24, top + sheet * 70).width(sheet * 320).clearAndSetSemantics {}) {
                val ink = Color(script.words(stop))
                BasicText(clock.first.format(moment), style = TextStyle(ink, 16.sp, fontFamily = webFont(16f)))
                BasicText(script.name(stop), style = TextStyle(ink, 24.sp, fontFamily = webFont(24f)))
            }
            BasicText(
                clock.second.format(moment),
                Modifier.offset(left + sheet * 180, top + sheet * 240).width(sheet * 212).clearAndSetSemantics {},
                TextStyle(Color(script.numeral(stop)), 60.sp, fontFamily = webFont(60f), textAlign = TextAlign.End),
                softWrap = false,
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(16.dp),
            Arrangement.spacedBy(16.dp),
            Alignment.CenterVertically,
        ) {
            Speed(meter, state, Modifier.weight(1f))
            Button({ if (run == null) scope.launch { goThrough() } }) { Text("Run two days") }
        }
    }
}

private fun LiveMeter.Reading.words() = "%.1f pictures a second over %d; slowest of a hundred %.0f ms, slowest %.0f ms".format(perSecond, pictures, slow, slowest)

/** Asked twice a second, so that the numbers can be read and cost nothing. */
@Composable
private fun Speed(meter: LiveMeter, state: LiveLoop.State, modifier: Modifier) {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(meter, state) {
        while (true) {
            text = when (state) {
                LiveLoop.State.Blank, LiveLoop.State.Stale -> "Making the wood ready"
                is LiveLoop.State.Refused -> "Finished pictures: ${state.why}"
                LiveLoop.State.Live, LiveLoop.State.Held -> meter.read()?.words() ?: "Drag to count pictures"
            }
            delay(500)
        }
    }
    Text(text, modifier.background(Color(0xcc15130f)).padding(8.dp), Color(0xfff5eddc), 14.sp)
}
