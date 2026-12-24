package zone.disinfo.wx.print

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.data.Place

/**
 * One scene takes the place of another, with never more than one of them on the chip: the finished picture of the next one
 * comes in over the old one, under it the windows change, and when the next one prints, the picture goes.
 *
 * It takes over every scene it is given but the [river], and closes each when it has gone from the screen.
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
        change.cover?.let {
            Image(it, null, Modifier.fillMaxSize().alpha(change.strength.value), alignment = Alignment.BottomCenter, contentScale = ContentScale.Crop)
        }
    }
}

/** Opens the pack of [place], again whenever one has come, and puts it on the screen if it is another one than before. */
@Composable
private fun City(change: SceneChange, place: Place, engine: SceneEngine, moving: Boolean) {
    val context = LocalContext.current
    val cities = remember { Cities.of(context) }
    val arrived by cities.arrived.collectAsState()
    // Not state: nobody but the next opening asks for it.
    val last = remember(change) { arrayOfNulls<Any>(2) }
    LaunchedEffect(change, place.lat, place.lon, arrived) {
        val pack = cities.open(place)
        val name = pack?.let { "${it.city} ${it.version}" }
        if (name != null && name == last[1] && last[0] === change.shown) {
            pack.close()
            // It may have been stopped half way while it came in.
            change.to(change.shown, moving)
            return@LaunchedEffect
        }
        val scene = pack?.let { p -> engine.scene(p).also { if (it == null) p.close() } }
        last[0] = scene
        last[1] = name
        change.to(scene, moving)
    }
}
