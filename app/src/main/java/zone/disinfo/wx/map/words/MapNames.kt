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
        val zoom = map.cameraPosition.zoom
        val out = ArrayList<LandBox>()
        for (layer in layers) {
            val found =
                map.queryRenderedFeatures(RectF(0f, 0f, width.toFloat(), height.toFloat()), layer.id)
            for (f in found) {
                val at = f.geometry() as? Point ?: continue
                val ranks = layer.ranks
                if (ranks != null) {
                    val rank =
                        if (f.hasNonNullValueForProperty("rank")) f.getNumberProperty("rank").toInt()
                        else continue
                    if (rank !in ranks) continue
                }
                // In the order in which the style takes them, and only what it can letter.
                val name =
                    listOf("name:en", "name:latin", "name").firstNotNullOfOrNull {
                        if (f.hasNonNullValueForProperty(it))
                            f.getStringProperty(it).takeIf { n -> n.isNotEmpty() && n[0] < '\u0370' }
                        else null
                    } ?: continue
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
                            map.queryRenderedFeatures(RectF(x - 1, y - 1, x + 1, y + 1), layer.id).any { it.geometry() == at }
                        } ?: layer.sides.first()
                    }
                out += box(side)
            }
        }
        return out.distinct()
    }
}
