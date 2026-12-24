package zone.disinfo.wx.map.words

import kotlin.math.ceil

/** How a layer of names in the map's style is lettered, for the boxes of its words. */
data class NameLayer(
    val id: String,
    /** Letter height in dp at a zoom, as the style has it. */
    val size: (Double) -> Float,
    val tracking: Float = 0f,
    /** Longest line in letter heights, the style's text-max-width. */
    val widest: Float = 10f,
    val capitals: Boolean = false,
    val italic: Boolean = false,
    /** Offset of the middle of the words from their point, in letter heights. */
    val dx: Float = 0f,
    val dy: Float = 0f,
    /** The point stands at the left end of the words, not in their middle. */
    val left: Boolean = false,
    /** Where the style letters great towns otherwise than small ones: the ranks of these. */
    val ranks: IntRange? = null,
)

/**
 * The box of a name: MapLibre tells which names it has placed, but not where their letters end;
 * they are measured from the same font.
 */
internal fun nameBox(
    lon: Double,
    lat: Double,
    name: String,
    layer: NameLayer,
    zoom: Double,
    measure: Measure,
): LandBox {
    val size = layer.size(zoom)
    val text = if (layer.capitals) name.uppercase() else name
    val face = if (layer.italic) Face.SURVEY_ITALIC else Face.SURVEY
    val words = text.split(' ', '\n')
    // Broken into lines as the map breaks them: as few as fit, and as even as may be.
    val total = measure.width(text, face, size, size * layer.tracking)
    val lines = ceil(total / (layer.widest * size)).toInt().coerceIn(1, words.size)
    val target = total / lines
    var widest = 0f
    var line = ""
    for (w in words) {
        val longer = if (line.isEmpty()) w else "$line $w"
        val now = measure.width(line, face, size, size * layer.tracking)
        if (line.isNotEmpty() && now >= target * .8f) line = w else line = longer
        widest = maxOf(widest, measure.width(line, face, size, size * layer.tracking))
    }
    val x = layer.dx * size + if (layer.left) widest / 2 else 0f
    val y = layer.dy * size
    val halfHeight = lines * size * .6f
    return LandBox(
        World.x(lon),
        World.y(lat),
        x - widest / 2,
        y - halfHeight,
        x + widest / 2,
        y + halfHeight,
    )
}
