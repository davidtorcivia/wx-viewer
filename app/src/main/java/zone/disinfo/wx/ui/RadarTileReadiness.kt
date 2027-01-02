package zone.disinfo.wx.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.tile.TileOperation
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.tan

// A visible, nonzero layer is needed for MapLibre to load its raster source. At this
// opacity its contribution is less than one 8-bit color step, including overlapping tiles.
internal const val RADAR_STAGING_OPACITY = 0.0001f

/** MapLibre 11.8 raster tile cover: round positive zoom, then clamp to source max. */
internal fun radarRasterCoverZoom(cameraZoom: Double, tileSize: Int, maxZoom: Float): Int? {
    if (!cameraZoom.isFinite() || tileSize <= 0 || !maxZoom.isFinite() || maxZoom < 3f) return null
    val covering = floor(cameraZoom + log2(512.0 / tileSize) + .5).toInt()
    return covering.takeIf { it >= 3 }?.coerceAtMost(maxZoom.toInt())
}

/** Whether [tile], "z/x/y/wrap/overscaled", is one of those that cover this view. Of [cover] only: a tile that failed before the map was zoomed leaves no hole now. */
internal fun radarTileInView(tile: String, cover: Int?, west: Double, south: Double, east: Double, north: Double): Boolean {
    val (z, x, y, wrap) = tile.split('/').map { it.toIntOrNull() ?: return false }.takeIf { it.size >= 4 } ?: return false
    if (z != cover) return false
    val side = (1 shl z).toDouble()
    fun row(lat: Double) = ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.0, 85.0)) / 2)).let { (1 - it / PI) / 2 * side }
    val left = x + wrap * side
    return left < (east + 180) / 360 * side && left + 1 > (west + 180) / 360 * side && y < row(south) && y + 1 > row(north)
}

/** Source-local completion, never a timer masquerading as loaded weather tiles. */
internal class RadarTileReadiness {
    private data class SourceState(
        val coverZoom: Int?,
        val pending: MutableSet<String> = mutableSetOf(),
        val parsed: MutableSet<String> = mutableSetOf(),
        val parsedCover: MutableSet<String> = mutableSetOf(),
        val failed: MutableSet<String> = mutableSetOf(),
    )
    private val sources = mutableMapOf<String, SourceState>()

    fun register(source: String, coverZoom: Int?) {
        sources[source] = SourceState(coverZoom)
    }

    fun record(source: String, tile: String, operation: TileOperation, zoom: Int = 0) {
        // Removed native sources may still have queued callbacks. They cannot recreate
        // readiness without a corresponding source registration in the current style.
        val state = sources[source] ?: return
        when (operation) {
            TileOperation.RequestedFromNetwork -> {
                // Native 11.8 reannounces network interest when a decoded cached tile
                // becomes visible again, even when no HTTP/load/parse will follow.
                if (tile !in state.parsed) state.pending += tile
                state.failed -= tile
            }
            TileOperation.StartParse -> {
                state.pending += tile
                state.failed -= tile
            }
            TileOperation.RequestedFromCache -> {
                // TileLoader emits this from its constructor, not warm activation.
                // Disk reads are asynchronous: required cover tiles must stay pending
                // even before LoadFromCache/StartParse. Lower parent probes are optional
                // and a cache miss there can legitimately have no terminal callback.
                state.parsed -= tile
                state.parsedCover -= tile
                state.failed -= tile
                if (zoom == state.coverZoom) state.pending += tile
            }
            TileOperation.EndParse -> {
                state.pending -= tile
                state.failed -= tile
                state.parsed += tile
                if (zoom == state.coverZoom) state.parsedCover += tile
            }
            TileOperation.Error -> {
                state.pending -= tile
                state.failed += tile
            }
            TileOperation.Cancelled -> {
                state.pending -= tile
                state.failed -= tile
                // Cancelling interest in a hidden layer does not discard its decoded
                // native tile cache. A warm reactivation can render without EndParse.
                // Source eviction/style replacement explicitly clear this evidence instead.
            }
            else -> Unit // Downloaded bytes are not yet a parsed/renderable tile.
        }
    }

    fun ready(ids: Collection<String>): Boolean = ids.all { id ->
        sources[id]?.let { it.parsedCover.isNotEmpty() && it.pending.isEmpty() && it.failed.isEmpty() } == true
    }
    fun failed(ids: Collection<String>): Boolean = ids.any { sources[it]?.failed?.isNotEmpty() == true }
    fun failedTiles(source: String): Set<String> = sources[source]?.failed.orEmpty()
    /** Diagnostic only: parsed cover, pending and failed tile counts. */
    fun summary(ids: Collection<String>): String = ids.mapNotNull { sources[it] }.let { states ->
        "cover=${states.sumOf { it.parsedCover.size }} pending=${states.sumOf { it.pending.size }} " +
            "failed=${states.sumOf { it.failed.size }}"
    }
    fun remove(id: String) { sources.remove(id) }
    fun clear() { sources.clear() }
}

/** Cached rasters and ImageSources can be ready without a new tile callback. */
internal fun radarReadinessRepaint(
    scope: CoroutineScope,
    isCurrent: () -> Boolean,
    repaint: () -> Unit,
): Job = scope.launch {
    delay(100)
    if (isCurrent()) repaint()
}

internal const val RADAR_PLAYBACK_RELEASE_MS = 1_800L
internal const val RADAR_PLAYBACK_HOLD_MS = 5_000L

/**
 * Lets playback leave a frame that has not painted. Moving on discards that frame, so a map
 * needing longer than a fixed wait for every frame would never paint again. While the frame is
 * still [arriving], hold it, but only up to a limit: a dead connection must not stop the clock.
 */
internal fun radarPlaybackRelease(
    scope: CoroutineScope,
    isCurrent: () -> Boolean,
    arriving: () -> Boolean,
    release: () -> Unit,
): Job = scope.launch {
    delay(RADAR_PLAYBACK_RELEASE_MS)
    var held = RADAR_PLAYBACK_RELEASE_MS
    while (held < RADAR_PLAYBACK_HOLD_MS && isCurrent() && arriving()) {
        delay(100)
        held += 100
    }
    if (isCurrent()) release()
}
