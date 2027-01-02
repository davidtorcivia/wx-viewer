package zone.disinfo.wx.print

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.dress.DressBase
import zone.disinfo.wx.dress.DressKind
import zone.disinfo.wx.dress.PageDress

/**
 * One scene takes the place of another, with never more than one of them on the chip: the finished picture of the next one
 * comes in over the old one, under it the windows change, and when the next one prints, the picture goes.
 *
 * It takes over every scene it is given but the [river], and closes each when it has gone from the screen, or when [picture]
 * throws; then everything is as it was, and what was thrown comes out of [to].
 *
 * If it [waits], nothing at all is shown before the first [to]: the river is not begun for a place that has a city.
 */
internal class SceneChange(private val river: SceneSource, waits: Boolean = false, private val picture: suspend (SceneSource) -> ImageBitmap?) {
    var shown: SceneSource by mutableStateOf(river)
        private set
    var waiting by mutableStateOf(waits)
        private set
    /** The finished picture of [shown] is on the screen by itself. */
    var standing by mutableStateOf(false)
    var cover: ImageBitmap? by mutableStateOf(null)
        private set
    /** The scene that [cover] is a picture of. */
    var covering: SceneSource by mutableStateOf(river)
        private set
    val strength = Animatable(0f)
    /** What the window of [shown] says. */
    var state: LiveLoop.State by mutableStateOf(LiveLoop.State.Blank)

    /** Null: back to the river. One at a time; a new one may begin wherever a cancelled one ended. */
    suspend fun to(scene: SceneSource?, moving: Boolean) {
        val next = scene ?: river
        val same = next === shown
        val t0 = android.os.SystemClock.uptimeMillis()
        WxDiag.log("scene_chg", "to_start same=$same waiting=$waiting moving=$moving next=${next.javaClass.simpleName}")
        if (next !== shown) try {
            picture(next)?.let {
                if (cover == null) strength.snapTo(0f)
                cover = it
                covering = next
                // Over nothing, nothing need come in softly.
                turn(1f, moving && !waiting)
            }
            val before = shown
            state = LiveLoop.State.Blank
            standing = false
            shown = next
            if (before !== river) before.close()
        } finally {
            if (next !== shown && next !== river) next.close()
        }
        waiting = false
        if (cover == null) {
            WxDiag.log("scene_chg", "to_done no_cover ms=${android.os.SystemClock.uptimeMillis() - t0}")
            return
        }
        // A city's own finished picture lies where the cover lies, and rain falls over it: then the cover may go at once.
        snapshotFlow { state !is LiveLoop.State.Blank || standing }.first { it }
        turn(0f, moving && state !is LiveLoop.State.Blank)
        cover = null
        WxDiag.log("scene_chg", "to_done uncovered ms=${android.os.SystemClock.uptimeMillis() - t0} state=$state standing=$standing")
    }

    private suspend fun turn(to: Float, moving: Boolean) {
        if (moving) strength.animateTo(to, tween(FADE)) else strength.snapTo(to)
    }

    fun close() {
        if (shown !== river) shown.close()
    }

    private companion object {
        const val FADE = 220
    }
}

/**
 * The scene of [place]: its city if it has one that [engine] can print, else the [river]. While that is not known yet, nothing is
 * shown; from then on one scene gives way to the next. See [LivingScene] for the rest. Without an [engine] every place shows the river.
 * A page that has nothing to show but cities gives [NoScene] as its river, and hears [onNone] when there is none.
 */
@Composable
internal fun LivingPlace(
    river: SceneSource,
    place: Place?,
    hour: () -> Float,
    modifier: Modifier = Modifier,
    moving: Boolean = true,
    meter: LiveMeter? = null,
    engine: SceneEngine? = null,
    onNone: () -> Unit = {},
    /** What was seen here the last time. It lies over everything until something of now is there. */
    seen: ImageBitmap? = null,
    glass: LivingGlass? = null,
    visible: Boolean = true,
    surfaceVisible: Boolean = visible,
    /** What the page wears on some days. */
    dress: PageDress? = null,
    onState: (LiveLoop.State) -> Unit = {},
) {
    val now by rememberUpdatedState(hour)
    val change = remember(river) {
        SceneChange(river, waits = engine != null && place != null) { scene -> withContext(Dispatchers.IO) { scene.still(scene.still(now()))?.asImageBitmap() } }
    }
    DisposableEffect(change) { onDispose(change::close) }
    if (engine != null && place != null) City(change, place, engine, moving, dress)
    else LaunchedEffect(change) { change.to(null, moving) }
    val none by rememberUpdatedState(onNone)
    LaunchedEffect(change) { snapshotFlow { !change.waiting && change.shown === river }.collect { if (it) none() } }
    val report by rememberUpdatedState(onState)
    Box(modifier) {
        if (!change.waiting) key(change.shown) {
            val mine = change.shown
            LivingScene(mine, hour, Modifier.fillMaxSize(), moving, meter, onStill = { if (mine === change.shown) change.standing = true }, glass = glass, visible = visible, surfaceVisible = surfaceVisible) {
                // The window that goes may still say something after the change.
                if (mine === change.shown) change.state = it
                report(it)
            }
        }
        if (visible) {
            // It lies where the scene under it lies, or the city would shrink while it comes in.
            change.cover?.let { SceneBox(change.covering, Modifier.fillMaxSize()) { SheetPicture(it, Modifier.alpha(change.strength.value)) } }
            seen?.let { Remembered(it, change, hour, moving) }
        }
    }
}

/**
 * The picture of the last time goes when the print lives. A finished picture is softer than it, so it gives way to one only where that is of now and this is not: when the finger has gone to another
 * hour, when something falls, which may not stand still, and when nothing will ever live here.
 */
@Composable
private fun Remembered(picture: ImageBitmap, change: SceneChange, hour: () -> Float, moving: Boolean) {
    val over = remember(picture) { Animatable(1f) }
    val now by rememberUpdatedState(hour)
    val motion by rememberUpdatedState(moving)
    LaunchedEffect(picture, change) {
        val from = now()
        snapshotFlow {
            val state = change.state
            state is LiveLoop.State.Live || state is LiveLoop.State.Held ||
                change.standing && (abs(now() - from) > .3f || state is LiveLoop.State.Refused || change.shown.strokes(now()) != null)
        }.first { it }
        if (motion) over.animateTo(0f, tween(GONE)) else over.snapTo(0f)
    }
    if (over.value > 0) SheetPicture(picture, Modifier.alpha(over.value))
}

/** Milliseconds in which the remembered picture goes. */
private const val GONE = 180

@Composable
private fun City(change: SceneChange, place: Place, engine: SceneEngine, moving: Boolean, dress: PageDress?) {
    val context = LocalContext.current
    val motion by rememberUpdatedState(moving)
    val city = remember(change, engine, dress) { CityScene(change, Cities.of(context), engine, dress) }
    LaunchedEffect(city, place.lat, place.lon) { city.follow(place) { motion } }
}

/** Puts the city of a place on the screen through [change], and the river where there is none or none that can be read. */
internal class CityScene(private val change: SceneChange, private val cities: Cities, private val engine: SceneEngine, private val dress: PageDress? = null) {
    /** What was opened last, by the checksum of the pack and by how often the page had turned to wear something else, and what became of it. */
    private var last: Pair<String, Int>? = null
    private var scene: SceneSource? = null

    /** Opens the pack of [place], again whenever [Cities.arrived] or [PageDress.turned] says so, and shows it if it is another one than before. */
    suspend fun follow(place: Place, moving: () -> Boolean) = combine(cities.arrived, dress?.turned ?: flowOf(0)) { _, _ -> }.collectLatest { show(place, moving()) }

    private suspend fun show(place: Place, moving: Boolean) {
        val pack = cities.open(place)
        if (pack == null && cities.isPending(place)) return
        val next = pack?.let { it.sha256 to (dress?.turned?.value ?: 0) }
        if (pack != null && next == last && scene === change.shown) {
            pack.close()
            // It may have been stopped half way while it came in.
            change.to(change.shown, moving)
            return
        }
        try {
            scene = pack?.let { made(it) }
            last = next
            change.to(scene, moving)
        } catch (e: IOException) {
            // If the pack is to blame, `arrived` has gone up, and this begins again with the next best one.
            if (e is PackRefused && pack != null && cities.refuse(pack, e.why)) return
            change.to(null, moving)
        }
    }

    private suspend fun made(pack: CityPack): SceneSource? {
        var made: SceneSource? = null
        try {
            // The engine may read for seconds.
            withContext(Dispatchers.Default) { made = engine.scene(pack, dress?.wear(DressBase(DressKind.City, pack.city, pack.sha256))) }
            made?.let { return PackScene(it) { e -> cities.refuse(pack, e.why) } }
            pack.close()
            return null
        } catch (e: Throwable) {
            // Also when nobody wants it any more by the time it is made.
            made?.close()
            pack.close()
            throw e
        }
    }
}
