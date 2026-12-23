package zone.disinfo.wx.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.data.*

/** "How much by Thursday night": every amount's chance, and how that chance builds. */
@Composable
internal fun OddsSection(odds: PrecipitationOdds, blocks: List<OddsBlock>, clock: PlaceClock, modifier: Modifier = Modifier) {
    Column(modifier.testTag("precipitation_odds")) {
        val until = "by ${clock.part(odds.endMillis)}"
        SectionHeading(
            if (blocks.size == 1) "${blocks.first().name} $until" else "How much $until",
            rule = true,
        )
        blocks.forEachIndexed { index, block ->
            Column(Modifier.padding(top = if (index == 0) 12.dp else 26.dp)) {
                if (blocks.size > 1) WebText(block.name, 15f, 600)
                Row(
                    Modifier.semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WebText(block.best, 35f, 580, lineHeight = 44f)
                    Text(
                        block.range,
                        color = Wx.colors.inkSoft,
                        // Even lines, so the last figure is not left alone on the second one.
                        style = webTextStyle(14.5f, 460, 19f).copy(lineBreak = LineBreak.Heading),
                    )
                }
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    block.rows.forEach { OddsLine(it, block.snow) }
                }
            }
        }
    }
}

@Composable
private fun OddsLine(row: OddsRow, snow: Boolean) {
    val colors = Wx.colors
    val mark = if (snow) colors.snow else colors.rain
    val large = LocalDensity.current.fontScale > 1.4f
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 44.dp)
            .clearAndSetSemantics {
                contentDescription = "${row.amount}: ${row.chance} ${row.by}".trim()
            },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WebText(row.amount, 15f, 520, Modifier.weight(if (large) 1.3f else 1.2f), lineHeight = 19f)
        // The curve only illustrates the words beside it, so it is what large text pushes out.
        if (!large)
            Canvas(Modifier.weight(1.3f).height(36.dp)) {
                val base = size.height - 1.dp.toPx()
                fun y(chance: Double) = base - (base - 2.dp.toPx()) * chance.coerceIn(0.0, 1.0).toFloat()
                val line = Path().apply { moveTo(0f, base) }
                var last = Offset(0f, base)
                row.curve.forEachIndexed { i, chance ->
                    val next = Offset(size.width * (i + 1) / row.curve.size, y(chance))
                    val middle = (last.x + next.x) / 2
                    line.cubicTo(middle, last.y, middle, next.y, next.x, next.y)
                    last = next
                }
                val area =
                    Path().apply {
                        addPath(line)
                        lineTo(size.width, base)
                        close()
                    }
                drawLine(colors.rule, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
                drawPath(area, mark.copy(alpha = .18f))
                drawPath(line, mark, style = Stroke(2.dp.toPx()))
            }
        Column(Modifier.widthIn(min = 84.dp), horizontalAlignment = Alignment.End) {
            WebText(row.chance, 18f, 620, lineHeight = 23f, tabular = true)
            if (row.by.isNotBlank())
                WebText(row.by, 13f, 460, color = colors.inkSoft, lineHeight = 15.5f)
        }
    }
}

/** Storms, freezes, gusts and ice, only when one is worth planning around. */
@Composable
internal fun HazardSection(groups: List<HazardGroup>, modifier: Modifier = Modifier) {
    Column(modifier.testTag("hazards")) {
        SectionHeading("Also possible", rule = true)
        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            groups.forEach { group ->
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    WebText(group.name, 15.5f, 520, color = Wx.colors.inkSoft)
                    group.lines.forEach { line ->
                        Row(
                            Modifier.padding(top = 1.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            WebText(
                                line.value,
                                20f,
                                620,
                                Modifier.alignByBaseline(),
                                if (line.elevated) Wx.colors.advisory else Wx.colors.ink,
                                lineHeight = 26f,
                            )
                            WebText(
                                line.time,
                                15.5f,
                                460,
                                Modifier.weight(1f).alignByBaseline(),
                                lineHeight = 20f,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val AIR_STOPS = listOf(50, 100, 150)

/** Air quality and pollen, side by side where they fit. Nothing where neither is measured. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirCells(report: AirReport, date: String, units: DisplayUnits, modifier: Modifier = Modifier) {
    val pollen = pollenToday(report, date)
    val air = report.air
    if (air == null && pollen == null) return
    FlowRow(
        modifier.fillMaxWidth().testTag("air"),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.4f) 1 else 2,
    ) {
        if (air != null) {
            val metric = units.precipitationUnit == PrecipitationUnit.MM
            val far =
                air.main.km?.let {
                    ", ${if (metric) "${Math.round(it)} km" else "${Math.round(it / 1.609344)} mi"}"
                }
            AirCell(
                "Air quality",
                air.aqi.toString(),
                "${airWord(air.aqi)}. ${if (air.fineParticles) "Fine particles" else "Ozone"} at " +
                    "${air.main.site}${far.orEmpty()}.",
                (air.aqi / 200f).coerceIn(0f, 1f),
                AIR_STOPS.map { it / 200f },
                Modifier.weight(1f),
            )
        }
        if (pollen != null) {
            val level = listOf("None", "Very low", "Low", "Moderate", "High", "Very high").indexOf(pollen.first)
            AirCell(
                "Pollen today",
                pollen.first,
                pollen.second.let { if (it.isBlank()) "" else "$it." },
                level / 5f,
                (1..4).map { it / 5f },
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AirCell(
    name: String,
    value: String,
    detail: String,
    fraction: Float,
    ticks: List<Float>,
    modifier: Modifier,
) {
    val colors = Wx.colors
    Column(modifier.semantics(mergeDescendants = true) {}) {
        WebText(name, 14.5f, 520, color = colors.inkSoft)
        WebText(value, 25f, 620, lineHeight = 33f)
        Canvas(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(8.dp)) {
            drawRect(colors.sunk)
            drawRect(colors.ink, size = size.copy(width = size.width * fraction))
            ticks.forEach {
                drawRect(
                    colors.paper,
                    Offset(size.width * it - 1.dp.toPx(), 0f),
                    size.copy(width = 2.dp.toPx()),
                )
            }
        }
        if (detail.isNotBlank())
            WebText(detail, 14.5f, 460, color = colors.inkSoft, lineHeight = 19f)
    }
}
