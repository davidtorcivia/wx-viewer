package zone.disinfo.wx.map.words

import android.graphics.RectF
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
                out += nameBox(at.longitude(), at.latitude(), name, layer, zoom, measure)
            }
        }
        return out.distinct()
    }
}
