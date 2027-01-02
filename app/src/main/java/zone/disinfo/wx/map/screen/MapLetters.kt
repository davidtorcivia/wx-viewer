package zone.disinfo.wx.map.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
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
import androidx.compose.ui.graphics.Shadow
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
import zone.disinfo.wx.ui.Wx
import zone.disinfo.wx.ui.webTextStyle

/** What the page prints over the map with. [sheet]: the bare paper of the map before its first picture. */
internal class Survey private constructor(val ink: Color, val soft: Color, val red: Color, val paper: Color, val sheet: Color, val night: Boolean) {
    /** By night words are not cut out of the map: the dye about them is only a little deeper, with no end that is seen. */
    fun shadow(d: Float) = if (night) Shadow(Color(Halo.DYE), blurRadius = Halo.DEEP * d) else null

    companion object {
        val Day = Survey(Color(0xff1b1a18), Color(0xff4a423a), Color(0xffa3122a), Color(Halo.PAPER), Color(Halo.PAPER), false)
        val Night = Survey(Color(0xffece4d0), Color(0xffbdb6a4), Color(0xffe8583f), Color(0xff101d31), Color(0xff2d4d6e), true)

        fun of(night: Boolean) = if (night) Night else Day

        /** As the page around it is. */
        val now: Survey
            @Composable @ReadOnlyComposable get() = of(Wx.colors.dark)
    }
}

/** The app's own letters, Texturina, [size] in dp: how far they grow with the person's type is decided by [MapFrame]. */
internal fun Density.mapType(size: Float, weight: Int): TextStyle {
    val sp = size.dp.toSp()
    return webTextStyle(size, weight).copy(fontSize = sp, lineHeight = sp * 1.2f)
}

/** A place on the glass, dp. */
internal fun Modifier.at(b: GlassBox) = absoluteOffset(b.left.dp, b.top.dp).size((b.right - b.left).dp, (b.bottom - b.top).dp)

/** Words on the bare map: first their own thin rim of paper, by day, then the ink. */
internal fun DrawScope.haloed(text: TextLayoutResult, hand: Survey, at: Offset = Offset.Zero, ink: Boolean = true, ground: Color = hand.paper) {
    if (!hand.night) for ((wide, thick) in Halo.rims)
        drawText(text, ground, at, thick, drawStyle = Stroke(wide.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    // Said outright: a text keeps the style it was last drawn in, and that was the widest pen.
    if (ink) drawText(text, hand.ink, at, shadow = hand.shadow(1.dp.toPx()) ?: Shadow.None, drawStyle = Fill)
}

/** A sign drawn with the pen, and its paper rim by day or indigo aizome halo by night. [thick] 0: filled. */
internal fun DrawScope.haloed(sign: Path, thick: Float, hand: Survey, ground: Color = hand.paper) {
    if (hand.night) drawPath(sign, Color(Halo.DYE), .58f, Stroke((thick + 3.2f).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    else for ((wide, dense) in Halo.rims)
        drawPath(sign, ground, dense, Stroke((thick + wide).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(sign, hand.ink, style = if (thick == 0f) Fill else Stroke(thick.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun TextStyle.by(hand: Survey, density: Density) = copy(color = hand.ink, shadow = hand.shadow(density.density))

@Composable
internal fun HaloText(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 1) {
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    val hand = Survey.now
    Text(
        text,
        modifier.drawBehind { laid?.let { haloed(it, hand, ink = false) } },
        style = style.by(hand, LocalDensity.current),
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
internal fun Clearing(text: String, style: TextStyle, modifier: Modifier = Modifier, underlined: Boolean = false, opens: Boolean = false, ground: Color = Survey.now.paper) {
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    val hand = Survey.now
    Text(
        text,
        modifier.clearAndSetSemantics {}.drawBehind {
            val word = laid ?: return@drawBehind
            if (!hand.night) for (wide in CLEARED) drawText(word, ground, Offset.Zero, .30f, drawStyle = Stroke(wide.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            haloed(word, hand, ink = false, ground = ground)
            if (opens) translate(size.width + MapFrame.NOTCH_AWAY.dp.toPx(), word.firstBaseline - style.fontSize.toPx() * .24f) { haloed(Signs.notch(1.dp.toPx()), 0f, hand, ground) }
            if (underlined) {
                val y = word.firstBaseline + 5.dp.toPx()
                if (hand.night) drawLine(Color(Halo.DYE), Offset(0f, y), Offset(size.width, y), 4.6.dp.toPx(), StrokeCap.Round, alpha = .58f)
                else for ((wide, thick) in Halo.rims)
                    drawLine(ground, Offset(0f, y), Offset(size.width, y), (wide + 1.4f).dp.toPx(), StrokeCap.Round, alpha = thick)
                drawLine(hand.red, Offset(0f, y), Offset(size.width, y), 1.6.dp.toPx(), StrokeCap.Round)
            }
        },
        style = style.by(hand, LocalDensity.current),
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

    val search: DrawScope.(Survey) -> Unit = { hand ->
        haloed(path { d ->
            ring(-1.6f * d, -1.6f * d, 6.9f * d)
            way(3.6f * d, 3.6f * d, 9.3f * d, 9.3f * d)
        }, 1.8f, hand)
    }

    val settings: DrawScope.(Survey) -> Unit = { hand ->
        haloed(path { d ->
            way(-9.8f * d, -4.4f * d, 1.7f * d, -4.4f * d)
            ring(5f * d, -4.4f * d, 3.1f * d)
            way(8.3f * d, -4.4f * d, 9.8f * d, -4.4f * d)
            way(-9.8f * d, 4.4f * d, -8.3f * d, 4.4f * d)
            ring(-5f * d, 4.4f * d, 3.1f * d)
            way(-1.7f * d, 4.4f * d, 9.8f * d, 4.4f * d)
        }, 1.8f, hand)
    }

    /** The ring that marks a place, in the cross of a sight: where the person is. */
    val here: DrawScope.(Survey) -> Unit = { hand ->
        haloed(path { d ->
            ring(0f, 0f, 5.6f * d)
            for ((x, y) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) way(x * 5.6f * d, y * 5.6f * d, x * 9.4f * d, y * 9.4f * d)
        }, 1.8f, hand)
        drawCircle(hand.ink, 2.dp.toPx(), Offset.Zero)
    }

    /** A needle stuck into the map: the place that was chosen. */
    val home: DrawScope.(Survey) -> Unit = { hand ->
        haloed(path { d ->
            moveTo(0f, 8.8f * d)
            cubicTo(-1.5f * d, 4.4f * d, -5.7f * d, 1.6f * d, -5.7f * d, -2.9f * d)
            cubicTo(-5.7f * d, -6.2f * d, -3.2f * d, -8.7f * d, 0f, -8.7f * d)
            cubicTo(3.2f * d, -8.7f * d, 5.7f * d, -6.2f * d, 5.7f * d, -2.9f * d)
            cubicTo(5.7f * d, 1.6f * d, 1.5f * d, 4.4f * d, 0f, 8.8f * d)
            close()
        }, 1.8f, hand)
        drawCircle(hand.ink, 2.dp.toPx(), Offset(0f, -3.dp.toPx()))
    }

    val play: DrawScope.(Survey) -> Unit = { hand ->
        haloed(path { d ->
            way(-5f * d, -7.2f * d, 7f * d, 0f, -5f * d, 7.2f * d)
            close()
        }, 0f, hand)
    }

    val pause: DrawScope.(Survey) -> Unit = { hand ->
        haloed(path { d ->
            for (x in listOf(-5.4f, 1.6f)) {
                way(x * d, -7f * d, (x + 3.8f) * d, -7f * d, (x + 3.8f) * d, 7f * d, x * d, 7f * d)
                close()
            }
        }, 0f, hand)
    }
}

/** A sign that does something. [middle]: where in its room for the finger it is drawn, dp from the top. */
@Composable
internal fun MapSign(
    sign: DrawScope.(Survey) -> Unit,
    says: String,
    room: GlassBox,
    modifier: Modifier = Modifier,
    middle: Float = (room.bottom - room.top) / 2,
    onClick: () -> Unit,
) {
    val hand = Survey.now
    Canvas(
        modifier.at(room)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = says }
    ) {
        translate(size.width / 2, middle.dp.toPx()) { sign(hand) }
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
