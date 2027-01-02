package zone.disinfo.wx.map.screen

import kotlin.coroutines.CoroutineContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.World

/**
 * Finds the places of the numbers beside the main thread. Only that one may ask the land what lies under a number, and each time it has to wait for the
 * map's own thread, up to a hundred times for one glass. All at once that held up the finger. So every question is a message of its own, between which
 * the main thread sees to everything else, and when a finger comes the rest is not asked any more.
 */
internal class NumberDesk(private val scope: CoroutineScope, private val main: CoroutineContext = Dispatchers.Main, private val aside: CoroutineContext = Dispatchers.IO) {
    private var job: Job? = null

    /** [work] runs aside and asks [land] on the main thread; there [done] takes what it found. What was on the way before is given up. */
    fun <T> start(land: (Box) -> Int, work: ((Box) -> Int) -> T, done: (T) -> Unit) {
        job?.cancel()
        job = scope.launch(main) {
            val found = withContext(aside) {
                val mine = coroutineContext.job
                work { b -> runBlocking(mine + main) { land(b) } }
            }
            job = null
            done(found)
        }
    }

    /** Runs pure off-thread placement (e.g. against a pre-fetched [RoadIndex]) with zero main-thread round-trips. */
    fun <T> run(work: () -> T, done: (T) -> Unit) {
        job?.cancel()
        job = scope.launch(main) {
            val found = withContext(aside) { work() }
            job = null
            done(found)
        }
    }

    /** True where something was still on the way: it has to be begun again. */
    fun stop(): Boolean {
        val busy = job?.isActive == true
        job?.cancel()
        job = null
        return busy
    }
}

/**
 * Spatial grid of screen-projected road and border segments built off the main thread from a single
 * viewport `queryRenderedFeatures` snapshot. Replaces 40-172 synchronous main-thread IPC queries per
 * settle with ~0.01 ms local intersection checks.
 */
internal class RoadIndex private constructor(
    private val cols: Int,
    private val rows: Int,
    private val x0: FloatArray,
    private val y0: FloatArray,
    private val x1: FloatArray,
    private val y1: FloatArray,
    private val roadId: IntArray,
    private val cells: Array<IntArray?>,
    roadCount: Int,
) {
    private val seen = IntArray(roadCount)
    private var stamp = 0

    fun count(box: Box): Int {
        if (cols <= 0 || rows <= 0 || seen.isEmpty()) return 0
        val minC = floor(box.left / CELL).toInt().coerceIn(0, cols - 1)
        val maxC = floor(box.right / CELL).toInt().coerceIn(0, cols - 1)
        val minR = floor(box.top / CELL).toInt().coerceIn(0, rows - 1)
        val maxR = floor(box.bottom / CELL).toInt().coerceIn(0, rows - 1)
        if (++stamp == Int.MAX_VALUE) {
            seen.fill(0)
            stamp = 1
        }
        val cur = stamp
        var hits = 0
        for (r in minR..maxR) {
            val rowOff = r * cols
            for (c in minC..maxC) {
                val list = cells[rowOff + c] ?: continue
                for (seg in list) {
                    val id = roadId[seg]
                    if (seen[id] == cur) continue
                    if (intersects(x0[seg], y0[seg], x1[seg], y1[seg], box.left, box.top, box.right, box.bottom)) {
                        seen[id] = cur
                        hits++
                    }
                }
            }
        }
        return hits
    }

    companion object {
        private const val CELL = 16f

        fun build(features: List<Feature>, camera: Camera): RoadIndex {
            val width = camera.width
            val height = camera.height
            if (features.isEmpty() || width <= 0f || height <= 0f) {
                return RoadIndex(0, 0, FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0), IntArray(0), emptyArray(), 0)
            }
            val cols = ceil(width / CELL).toInt().coerceAtLeast(1)
            val rows = ceil(height / CELL).toInt().coerceAtLeast(1)
            val unique = features.distinctBy { it.geometry() }
            var cap = max(64, unique.size * 4)
            var sx0 = FloatArray(cap)
            var sy0 = FloatArray(cap)
            var sx1 = FloatArray(cap)
            var sy1 = FloatArray(cap)
            var sId = IntArray(cap)
            var segCount = 0

            fun addSegment(ax: Float, ay: Float, bx: Float, by: Float, id: Int) {
                if (max(ax, bx) < 0f || min(ax, bx) > width || max(ay, by) < 0f || min(ay, by) > height) return
                if (segCount == cap) {
                    cap *= 2
                    sx0 = sx0.copyOf(cap)
                    sy0 = sy0.copyOf(cap)
                    sx1 = sx1.copyOf(cap)
                    sy1 = sy1.copyOf(cap)
                    sId = sId.copyOf(cap)
                }
                sx0[segCount] = ax
                sy0[segCount] = ay
                sx1[segCount] = bx
                sy1[segCount] = by
                sId[segCount] = id
                segCount++
            }

            fun addLine(pts: List<Point>, id: Int) {
                if (pts.size < 2) return
                val first = pts[0]
                var px = camera.screenX(World.x(first.longitude()), World.y(first.latitude()))
                var py = camera.screenY(World.x(first.longitude()), World.y(first.latitude()))
                for (i in 1 until pts.size) {
                    val p = pts[i]
                    val nx = camera.screenX(World.x(p.longitude()), World.y(p.latitude()))
                    val ny = camera.screenY(World.x(p.longitude()), World.y(p.latitude()))
                    addSegment(px, py, nx, ny, id)
                    px = nx
                    py = ny
                }
            }

            unique.forEachIndexed { id, f ->
                when (val g = f.geometry()) {
                    is LineString -> addLine(g.coordinates(), id)
                    is MultiLineString -> g.coordinates().forEach { addLine(it, id) }
                    is Polygon -> g.coordinates().forEach { addLine(it, id) }
                    is MultiPolygon -> g.coordinates().forEach { poly -> poly.forEach { addLine(it, id) } }
                }
            }

            val buckets = arrayOfNulls<ArrayList<Int>>(cols * rows)
            for (s in 0 until segCount) {
                val c0 = floor(min(sx0[s], sx1[s]) / CELL).toInt().coerceIn(0, cols - 1)
                val c1 = floor(max(sx0[s], sx1[s]) / CELL).toInt().coerceIn(0, cols - 1)
                val r0 = floor(min(sy0[s], sy1[s]) / CELL).toInt().coerceIn(0, rows - 1)
                val r1 = floor(max(sy0[s], sy1[s]) / CELL).toInt().coerceIn(0, rows - 1)
                for (r in r0..r1) {
                    val rowOff = r * cols
                    for (c in c0..c1) {
                        val idx = rowOff + c
                        val bucket = buckets[idx] ?: ArrayList<Int>(4).also { buckets[idx] = it }
                        bucket.add(s)
                    }
                }
            }
            val cells = Array(buckets.size) { i -> buckets[i]?.let { b -> IntArray(b.size) { b[it] } } }
            return RoadIndex(cols, rows, sx0, sy0, sx1, sy1, sId, cells, unique.size)
        }

        /** Liang-Barsky exact segment vs axis-aligned box intersection test. */
        internal fun intersects(ax: Float, ay: Float, bx: Float, by: Float, left: Float, top: Float, right: Float, bottom: Float): Boolean {
            if (max(ax, bx) < left || min(ax, bx) > right || max(ay, by) < top || min(ay, by) > bottom) return false
            val dx = bx - ax
            val dy = by - ay
            var t0 = 0f
            var t1 = 1f
            fun clip(p: Float, q: Float): Boolean {
                if (p == 0f) return q >= 0f
                val r = q / p
                if (p < 0f) {
                    if (r > t1) return false
                    if (r > t0) t0 = r
                } else {
                    if (r < t0) return false
                    if (r < t1) t1 = r
                }
                return true
            }
            return clip(-dx, ax - left) && clip(dx, right - ax) && clip(-dy, ay - top) && clip(dy, bottom - ay)
        }
    }
}
