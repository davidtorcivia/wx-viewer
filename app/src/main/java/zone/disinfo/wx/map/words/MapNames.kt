package zone.disinfo.wx.map.words

import android.graphics.RectF
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.geojson.Point

/**
 * The names that stand on the map right now. MapLibre 11.8 tells which point names it has placed,
 * but not their boxes; these are measured from the same letters.
 */
object MapNames {
    private val NAME_KEYS = arrayOf("name:en", "name:latin", "name")

    /** Ask when the camera rests and the map has become idle; the boxes then travel by themselves. */
    fun read(
        map: MapLibreMap,
        layers: List<NameLayer>,
        width: Int,
        height: Int,
        /** Dots a dp. */
        density: Float,
        measure: Measure,
    ): List<LandBox> {
        val zoom = map.zoom
        val viewport = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val probe = RectF()
        val out = ArrayList<LandBox>()
        // Group layers sharing a MapLibre layer id (e.g. rank-split name-city) and skip out-of-zoom layers.
        val grouped = LinkedHashMap<String, ArrayList<NameLayer>>(layers.size)
        for (layer in layers) {
            if (zoom < layer.minZoom || zoom >= layer.maxZoom) continue
            grouped.getOrPut(layer.id) { ArrayList(2) }.add(layer)
        }
        for ((id, group) in grouped) {
            val found = map.queryRenderedFeatures(viewport, id)
            if (found.isEmpty()) continue
            for (f in found) {
                val at = f.geometry() as? Point ?: continue
                // In the order in which the style takes them, and only what it can letter.
                var name: String? = null
                for (key in NAME_KEYS) {
                    if (f.hasNonNullValueForProperty(key)) {
                        val candidate = f.getStringProperty(key)
                        if (candidate.isNotEmpty() && candidate[0] < '\u0370') {
                            name = candidate
                            break
                        }
                    }
                }
                if (name == null) continue
                val rank = if (f.hasNonNullValueForProperty("rank")) f.getNumberProperty("rank").toInt() else null
                for (layer in group) {
                    val ranks = layer.ranks
                    if (ranks != null && (rank == null || rank !in ranks)) continue
                    fun box(side: Side) = nameBox(at.longitude(), at.latitude(), name, layer, zoom, measure, side)
                    val side =
                        if (layer.sides.size == 1) layer.sides.first()
                        else {
                            // The map does not tell where it has set the words, only what stands at a dot of the glass: at the far
                            // end of each place they may have. Just the few names round the ring of the place are asked so.
                            val spot = map.projection.toScreenLocation(LatLng(at.latitude(), at.longitude()))
                            layer.sides.drop(1).firstOrNull { side ->
                                val b = box(side)
                                val x = spot.x + density * when (side) {
                                    Side.RIGHT -> b.right - 2
                                    Side.LEFT -> b.left + 2
                                    else -> 0f
                                }
                                val y = spot.y + density * when (side) {
                                    Side.BELOW -> b.bottom - 2
                                    Side.ABOVE -> b.top + 2
                                    else -> 0f
                                }
                                probe.set(x - 1, y - 1, x + 1, y + 1)
                                map.queryRenderedFeatures(probe, id).any { it.geometry() == at }
                            } ?: layer.sides.first()
                        }
                    out += box(side)
                }
            }
        }
        return out.distinct()
    }
}
