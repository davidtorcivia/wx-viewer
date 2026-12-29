package zone.disinfo.wx.map.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.map.words.Box as GlassBox
import zone.disinfo.wx.map.words.Halo
import zone.disinfo.wx.ui.webTextStyle

internal object Survey {
    val ink = Color(0xff1b1a18)
    val soft = Color(0xff4a423a)
    val red = Color(0xffa3122a)
    val paper = Color(Halo.PAPER)
}

/** The app's own letters, Texturina, [size] in dp: how far they grow with the person's type is decided by [MapFrame]. */
internal fun Density.mapType(size: Float, weight: Int): TextStyle {
    val sp = size.dp.toSp()
    return webTextStyle(size, weight).copy(color = Survey.ink, fontSize = sp, lineHeight = sp * 1.2f)
}

/** A place on the glass, dp. */
internal fun Modifier.at(b: GlassBox) = absoluteOffset(b.left.dp, b.top.dp).size((b.right - b.left).dp, (b.bottom - b.top).dp)

/** Words on the bare map: first their own thin rim of paper, then the ink. */
internal fun DrawScope.haloed(text: TextLayoutResult, at: Offset = Offset.Zero, ink: Boolean = true, ground: Color = Survey.paper) {
    for ((wide, thick) in Halo.rims)
        drawText(text, ground, at, thick, drawStyle = Stroke(wide.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    // Said outright: a text keeps the style it was last drawn in, and that was the widest pen.
    if (ink) drawText(text, topLeft = at, drawStyle = Fill)
}

/** A sign drawn with the pen, and its rim. [thick] 0: filled. */
internal fun DrawScope.haloed(sign: Path, thick: Float, color: Color = Survey.ink, ground: Color = Survey.paper) {
    for ((wide, dense) in Halo.rims)
        drawPath(sign, ground, dense, Stroke((thick + wide).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(sign, color, style = if (thick == 0f) Fill else Stroke(thick.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
internal fun HaloText(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 1) {
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        modifier.drawBehind { laid?.let { haloed(it, ink = false) } },
        style = style,
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = TextOverflow.Visible,
        onTextLayout = { laid = it },
    )
}

/**
 * A word that stands on the land for good. Its rim is a little wider than that of the other words, so that no road and no border of the land runs
 * into its letters, and it has the colour of the [ground] it stands on. [underlined]: with a stroke of red under it. [opens]: a small notch cut
 * after it says that there is more beneath.
 */
@Composable
internal fun Clearing(text: String, style: TextStyle, modifier: Modifier = Modifier, underlined: Boolean = false, opens: Boolean = false, ground: Color = Survey.paper) {
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        modifier.clearAndSetSemantics {}.drawBehind {
            val word = laid ?: return@drawBehind
            for (wide in CLEARED) drawText(word, ground, Offset.Zero, .30f, drawStyle = Stroke(wide.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            haloed(word, ink = false, ground = ground)
            if (opens) translate(size.width + MapFrame.NOTCH_AWAY.dp.toPx(), word.firstBaseline - style.fontSize.toPx() * .24f) { haloed(Signs.notch(1.dp.toPx()), 0f, ground = ground) }
            if (underlined) {
                val y = word.firstBaseline + 5.dp.toPx()
                for ((wide, thick) in Halo.rims)
                    drawLine(ground, Offset(0f, y), Offset(size.width, y), (wide + 1.4f).dp.toPx(), StrokeCap.Round, alpha = thick)
                drawLine(Survey.red, Offset(0f, y), Offset(size.width, y), 1.6.dp.toPx(), StrokeCap.Round)
            }
        },
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
        onTextLayout = { laid = it },
    )
}

/** dp, the widest first: many thin coats of paper, so that no rim of them is seen. */
private val CLEARED = listOf(13f, 11.5f, 10f, 8.5f)

/** The signs of the page, drawn about their own middle, dp. */
internal object Signs {
    private fun DrawScope.path(build: Path.(Float) -> Unit) = Path().apply { build(1.dp.toPx()) }

    private fun Path.ring(x: Float, y: Float, r: Float) = addOval(Rect(x - r, y - r, x + r, y + r))

    private fun Path.way(vararg p: Float) {
        moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
    }

    /** One cut of the knife, open upwards, [MapFrame.NOTCH] wide about its middle; [d]: dots of a dp. */
    fun notch(d: Float) = Path().apply {
        way(-3.2f * d, -1.9f * d, 0f, .5f * d, 3.2f * d, -1.9f * d, 0f, 2.9f * d)
        close()
    }

    val search: DrawScope.() -> Unit = {
        haloed(path { d ->
            ring(-1.6f * d, -1.6f * d, 6.9f * d)
            way(3.6f * d, 3.6f * d, 9.3f * d, 9.3f * d)
        }, 1.8f)
    }

    val settings: DrawScope.() -> Unit = {
        haloed(path { d ->
            way(-9.8f * d, -4.4f * d, 1.7f * d, -4.4f * d)
            ring(5f * d, -4.4f * d, 3.1f * d)
            way(8.3f * d, -4.4f * d, 9.8f * d, -4.4f * d)
            way(-9.8f * d, 4.4f * d, -8.3f * d, 4.4f * d)
            ring(-5f * d, 4.4f * d, 3.1f * d)
            way(-1.7f * d, 4.4f * d, 9.8f * d, 4.4f * d)
        }, 1.8f)
    }

    /** The ring that marks a place, in the cross of a sight: where the person is. */
    val here: DrawScope.() -> Unit = {
        haloed(path { d ->
            ring(0f, 0f, 5.6f * d)
            for ((x, y) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) way(x * 5.6f * d, y * 5.6f * d, x * 9.4f * d, y * 9.4f * d)
        }, 1.8f)
        drawCircle(Survey.ink, 2.dp.toPx(), Offset.Zero)
    }

    /** A needle stuck into the map: the place that was chosen. */
    val home: DrawScope.() -> Unit = {
        haloed(path { d ->
            moveTo(0f, 8.8f * d)
            cubicTo(-1.5f * d, 4.4f * d, -5.7f * d, 1.6f * d, -5.7f * d, -2.9f * d)
            cubicTo(-5.7f * d, -6.2f * d, -3.2f * d, -8.7f * d, 0f, -8.7f * d)
            cubicTo(3.2f * d, -8.7f * d, 5.7f * d, -6.2f * d, 5.7f * d, -2.9f * d)
            cubicTo(5.7f * d, 1.6f * d, 1.5f * d, 4.4f * d, 0f, 8.8f * d)
            close()
        }, 1.8f)
        drawCircle(Survey.ink, 2.dp.toPx(), Offset(0f, -3.dp.toPx()))
    }

    val play: DrawScope.() -> Unit = {
        haloed(path { d ->
            way(-5f * d, -7.2f * d, 7f * d, 0f, -5f * d, 7.2f * d)
            close()
        }, 0f)
    }

    val pause: DrawScope.() -> Unit = {
        haloed(path { d ->
            for (x in listOf(-5.4f, 1.6f)) {
                way(x * d, -7f * d, (x + 3.8f) * d, -7f * d, (x + 3.8f) * d, 7f * d, x * d, 7f * d)
                close()
            }
        }, 0f)
    }
}

/** A sign that does something. [middle]: where in its room for the finger it is drawn, dp from the top. */
@Composable
internal fun MapSign(
    sign: DrawScope.() -> Unit,
    says: String,
    room: GlassBox,
    modifier: Modifier = Modifier,
    middle: Float = (room.bottom - room.top) / 2,
    onClick: () -> Unit,
) {
    Canvas(
        modifier.at(room)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = says }
    ) {
        translate(size.width / 2, middle.dp.toPx()) { sign() }
    }
}

/** A word that does something, in a room for the finger. */
@Composable
internal fun MapWord(text: String, modifier: Modifier = Modifier, says: String = text, size: Float = 15f, onClick: () -> Unit) {
    val style = with(LocalDensity.current) { mapType(size, 600) }
    Box(
        modifier.clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { if (says != text) contentDescription = says }
    ) { HaloText(text, style) }
}
