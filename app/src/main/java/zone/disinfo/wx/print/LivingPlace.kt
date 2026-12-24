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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.data.Place

/**
 * One scene takes the place of another, with never more than one of them on the chip: the finished picture of the next one
 * comes in over the old one, under it the windows change, and when the next one prints, the picture goes.
 *
 * It takes over every scene it is given but the [river], and closes each when it has gone from the screen, or when [picture]
 * throws; then everything is as it was, and what was thrown comes out of [to].
 */
internal class SceneChange(private val river: SceneSource, private val picture: suspend (SceneSource) -> ImageBitmap?) {
    var shown: SceneSource by mutableStateOf(river)
        private set
    var cover: ImageBitmap? by mutableStateOf(null)
        private set
    val strength = Animatable(0f)
    /** What the window of [shown] says. */
    var state: LiveLoop.State by mutableStateOf(LiveLoop.State.Blank)

    /** Null: back to the river. One at a time; a new one may begin wherever a cancelled one ended. */
    suspend fun to(scene: SceneSource?, moving: Boolean) {
        val next = scene ?: river
        if (next !== shown) try {
            picture(next)?.let {
                if (cover == null) strength.snapTo(0f)
                cover = it
                turn(1f, moving)
            }
            val before = shown
            state = LiveLoop.State.Blank
            shown = next
            if (before !== river) before.close()
        } finally {
            if (next !== shown && next !== river) next.close()
        }
        if (cover == null) return
        snapshotFlow { state }.first { it !is LiveLoop.State.Blank }
        turn(0f, moving)
        cover = null
    }

    private suspend fun turn(to: Float, moving: Boolean) {
        if (moving) strength.animateTo(to, tween(FADE)) else strength.snapTo(to)
    }

    fun close() {
        if (shown !== river) shown.close()
    }

    private companion object {
        const val FADE = 600
    }
}

/**
 * The scene of [place]: the [river] at once, and its city as soon as that is there. See [LivingScene] for the rest. Every
 * place shows the river as long as there is no [engine].
 */
@Composable
internal fun LivingPlace(
    river: RiverSource,
    place: Place?,
    hour: () -> Float,
    modifier: Modifier = Modifier,
    moving: Boolean = true,
    meter: LiveMeter? = null,
    engine: SceneEngine? = SceneEngine.here,
    onState: (LiveLoop.State) -> Unit = {},
) {
    val now by rememberUpdatedState(hour)
    val change = remember(river) {
        SceneChange(river) { scene -> withContext(Dispatchers.IO) { scene.still(scene.still(now()))?.asImageBitmap() } }
    }
    DisposableEffect(change) { onDispose(change::close) }
    if (engine != null && place != null) City(change, place, engine, moving)
    else LaunchedEffect(change) { change.to(null, moving) }
    val report by rememberUpdatedState(onState)
    Box(modifier) {
        key(change.shown) {
            val mine = change.shown
            LivingScene(mine, hour, Modifier.fillMaxSize(), moving, meter) {
                // The window that goes may still say something after the change.
                if (mine === change.shown) change.state = it
                report(it)
            }
        }
        // It lies where the scene under it lies, or the city would shrink while it comes in.
        change.cover?.let { SheetBox(Modifier.fillMaxSize()) { SheetPicture(it, Modifier.alpha(change.strength.value)) } }
    }
}

@Composable
private fun City(change: SceneChange, place: Place, engine: SceneEngine, moving: Boolean) {
    val context = LocalContext.current
    val motion by rememberUpdatedState(moving)
    val city = remember(change, engine) { CityScene(change, Cities.of(context), engine) }
    LaunchedEffect(city, place.lat, place.lon) { city.follow(place) { motion } }
}

/** Puts the city of a place on the screen through [change], and the river where there is none or none that can be read. */
internal class CityScene(private val change: SceneChange, private val cities: Cities, private val engine: SceneEngine) {
    /** What was opened last, by its checksum, and what became of it. */
    private var last = ""
    private var scene: SceneSource? = null

    /** Opens the pack of [place], again whenever [Cities.arrived] says so, and shows it if it is another one than before. */
    suspend fun follow(place: Place, moving: () -> Boolean) = cities.arrived.collectLatest { show(place, moving()) }

    private suspend fun show(place: Place, moving: Boolean) {
        val pack = cities.open(place)
        if (pack != null && pack.sha256 == last && scene === change.shown) {
            pack.close()
            // It may have been stopped half way while it came in.
            change.to(change.shown, moving)
            return
        }
        try {
            scene = pack?.let { made(it) }
            last = pack?.sha256.orEmpty()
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
            withContext(Dispatchers.Default) { made = engine.scene(pack) }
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
