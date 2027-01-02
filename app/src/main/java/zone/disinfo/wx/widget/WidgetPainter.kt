package zone.disinfo.wx.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.*
import zone.disinfo.wx.ui.*
import zone.disinfo.wx.ui.city.Numeral

private const val SIDE = 14f
private const val DIGIT_WEIGHT = 600
private const val DIGIT_TRACKING = -.02f

/** Sizes tried, in order, before a line is shortened. */
private const val FULL = 1f
private const val SMALLER = .94f
private const val SMALLEST = .87f

/** Further steps for an enlarged headline, so that it shrinks no more than it must. */
private val ENLARGED_STEPS = listOf(.78f, .7f, .62f)

/** The font setting that even the largest one may fall back to before words are cut. */
private const val ENLARGED = 1.1f

/** The spaces inside "around 8 PM", which reads badly across two lines. */
private val unbroken = Regex("(?<=\\baround) | (?=[AP]M\\b)")

/** RemoteViews text cannot use the app's variable font, so the whole widget is one picture. */
internal class WidgetPainter(context: Context) {
    private val app = context.applicationContext
    private val metrics = context.resources.displayMetrics
    private val face = baseTypeface(context)
    private val numeral by lazy { runCatching { Numeral.of(app) }.getOrNull() }

    /** Sizes are in dp. A widget larger than [maxPixels] is drawn coarser, never cropped. */
    fun paint(
        content: WidgetContent,
        width: Float,
        height: Float,
        dark: Boolean,
        maxPixels: Int,
        backdrop: Bitmap? = null,
    ): Bitmap {
        val scale = min(metrics.density, sqrt(maxPixels / (width * height)))
        val bitmap =
            Bitmap.createBitmap(
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        draw(canvas, content, width, height, dark, backdrop)
        return bitmap
    }

    /** One unit of [canvas] is one dp. */
    fun draw(
        canvas: Canvas,
        content: WidgetContent,
        width: Float,
        height: Float,
        dark: Boolean,
        backdrop: Bitmap? = null,
    ) = Scene(content, width, height, dark, backdrop).draw(canvas)

    private fun sp(size: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics) / metrics.density

    private inner class Style(sizeSp: Float, val weight: Int, val color: Color) {
        val size = sp(sizeSp)
        val lineHeight = size * 1.2f
        val least = (ENLARGED * sizeSp / size).coerceIn(.5f, SMALLEST)
        val paint = textPaint(size, weight, color)
        val steps = listOf(listOf(FULL, SMALLER), listOf(SMALLEST), listOf(least))
        val gradualSteps =
            steps.dropLast(1) + (ENLARGED_STEPS.filter { it > least } + least).map { listOf(it) }

        /** Small steps keep the line's height, so neighbouring widgets line up. */
        fun lineHeight(scale: Float) = if (scale < SMALLEST) lineHeight * scale else lineHeight

        fun at(scale: Float) = if (scale == FULL) paint else textPaint(size * scale, weight, color)
    }

    private fun textPaint(size: Float, weight: Int, color: Color) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = textFace(face, weight, size)
            textSize = size
            this.color = color.toArgb()
        }

    private class Block(val lines: List<String>, val paint: TextPaint, val lineHeight: Float) {
        val height = lines.size * lineHeight
        val width = lines.maxOf { paint.measureText(it) }
    }

    /**
     * The first wording that fits, trying each a touch smaller before the next, and all of them
     * smaller again before giving up. A step down that saves a line is worth taking. The letters
     * themselves are never squeezed.
     */
    private fun fitOrNull(
        wordings: List<String>,
        style: Style,
        width: Float,
        maxLines: Int = 1,
        steps: List<List<Float>> = style.steps,
    ): Block? {
        for (scales in steps) {
            for (words in wordings)
                scales
                    .mapNotNull { scale ->
                        val paint = style.at(scale)
                        val lines = wrap(words, paint, width)
                        // A single word between two longer lines reads as a mistake.
                        val stranded = lines.size == 3 && lines[1].none { it.isWhitespace() }
                        if (lines.size <= maxLines && !stranded && lines.all { paint.measureText(it) <= width })
                            Block(lines, paint, style.lineHeight(scale))
                        else null
                    }
                    .minByOrNull { it.lines.size }
                    ?.let { return it }
        }
        return null
    }

    /** For text that must appear: a second line if allowed, and only then an ellipsis. */
    private fun fit(wordings: List<String>, style: Style, width: Float, maxLines: Int = 1): Block? {
        if (wordings.isEmpty()) return null
        for (count in 1..maxLines) fitOrNull(wordings, style, width, count)?.let { return it }
        val paint = style.at(style.least)
        val short = TextUtils.ellipsize(wordings.last(), paint, width, TextUtils.TruncateAt.END)
        return Block(listOf(short.toString()), paint, style.lineHeight(style.least))
    }

    private fun wrap(text: String, paint: TextPaint, width: Float): List<String> {
        val lines = mutableListOf<String>()
        for (word in text.replace(unbroken, "\u00a0").split(' ')) {
            val joined = lines.lastOrNull()?.let { "$it $word" }
            if (joined != null && paint.measureText(joined) <= width) lines[lines.lastIndex] = joined
            else lines += word
        }
        return lines
    }

    private inner class Digits(
        val text: String,
        room: Float,
        tallest: Float,
        color: Color,
        private val carved: Boolean = false,
        private val haloColor: Color = Color.Transparent,
    ) {
        val width: Float
        val height: Float
        private val left: Float
        private val bottom: Float
        private val paint: TextPaint
        private val carvedPath: Path?
        private val fillPaint: Paint?
        private val haloPaint: Paint?

        init {
            val clean = text.trimEnd('°')
            val hasDeg = text.endsWith('°')
            val cut = if (carved && clean.isNotEmpty() && clean.all { it in '0'..'9' || it == '-' }) numeral else null
            if (cut != null) {
                val aspect = cut.width(clean, hasDeg).coerceAtLeast(.1f)
                val h = min(tallest, room / aspect)
                width = aspect * h
                height = h
                left = 0f
                bottom = 0f
                paint = textPaint(12f, DIGIT_WEIGHT, color)
                carvedPath = cut.path(clean, hasDeg, h).asAndroidPath()
                fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    this.color = color.toArgb()
                }
                haloPaint = if (haloColor.alpha > 0f) Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2.4f
                    strokeJoin = Paint.Join.ROUND
                    this.color = haloColor.toArgb()
                } else null
            } else {
                val ink = Rect()
                // Measured large because text bounds are whole numbers.
                val probe = textPaint(1000f, DIGIT_WEIGHT, color)
                probe.letterSpacing = DIGIT_TRACKING
                probe.getTextBounds(text, 0, text.length, ink)
                val factor = min(room / ink.width(), tallest / ink.height())
                paint = textPaint(1000f * factor, DIGIT_WEIGHT, color)
                paint.letterSpacing = DIGIT_TRACKING
                width = ink.width() * factor
                height = ink.height() * factor
                left = ink.left * factor
                bottom = ink.bottom * factor
                carvedPath = null
                fillPaint = null
                haloPaint = null
            }
        }

        fun draw(canvas: Canvas, x: Float, inkBottom: Float) {
            val path = carvedPath
            if (path != null && fillPaint != null) {
                canvas.save()
                canvas.translate(x, inkBottom - height)
                haloPaint?.let { canvas.drawPath(path, it) }
                canvas.drawPath(path, fillPaint)
                canvas.restore()
            } else {
                canvas.drawText(text, x - left, inkBottom - bottom, paint)
            }
        }
    }

    private fun isDarkPrint(bmp: Bitmap): Boolean {
        var sum = 0L
        var n = 0
        for (y in 0 until 6) {
            val py = ((y + .5f) / 6f * bmp.height).toInt().coerceIn(0, bmp.height - 1)
            for (x in 0 until 8) {
                val px = ((x + .5f) / 8f * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                val c = bmp.getPixel(px, py)
                sum += ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10
                n++
            }
        }
        return n > 0 && sum / n < 132
    }

    private inner class Scene(
        val content: WidgetContent,
        val w: Float,
        val h: Float,
        val dark: Boolean,
        val backdrop: Bitmap? = null,
    ) {
        val theme = wxColors(dark)
        val palette = content.sky?.let { skyPalette(it, dark) }
        val hasPrint = backdrop != null && content.sky != null && !backdrop.isRecycled && backdrop.width > 0 && backdrop.height > 0
        val printDark = hasPrint && (dark || isDarkPrint(backdrop!!))
        val ink = when {
            hasPrint && printDark -> Color(0xfff5efe0)
            hasPrint -> Color(0xff071426)
            else -> palette?.ink ?: theme.ink
        }
        val inkSoft = when {
            hasPrint && printDark -> Color(0xffe0d8c6)
            hasPrint -> Color(0xff1e2c3d)
            else -> palette?.inkSoft ?: theme.inkSoft
        }
        val groundInk = palette?.ink ?: theme.ink
        val pad = if (h < 72) 7f else 12f

        val nameStyle = Style(if (h < 110) 13f else 15f, 620, ink)
        val statusStyle = Style(12.5f, 460, inkSoft)
        val headlineStyle = Style(if (h < 110 || w < 200) 13.5f else 16f, 520, ink)
        val rangeStyle = Style(12.5f, 460, ink)
        val messageStyle = Style(if (h < 72) 14.5f else 18f, 620, ink)
        val hourStyle = Style(12f, 460, groundInk)
        val hourTempStyle = Style(16f, 620, groundInk)

        private fun makeDigits(temperature: String, room: Float, tallest: Float) = Digits(
            temperature, room, tallest, ink,
            carved = hasPrint,
            haloColor = if (hasPrint) (if (printDark) Color(0x66071426) else Color(0x55f0e8d0)) else Color.Transparent,
        )

        val bandHeight = hourStyle.lineHeight + hourTempStyle.lineHeight + 13
        val smallestSky = 2 * pad + nameStyle.lineHeight + statusStyle.lineHeight + 46
        val showHours = content.hours.size >= 2 && h - bandHeight >= smallestSky
        val sky =
            when {
                content.sky == null -> h
                showHours -> h - bandHeight
                else -> h - min(7f, h * .07f)
            }

        val texts = mutableListOf<RectF>()
        val drawing = mutableListOf<(Canvas) -> Unit>()

        fun draw(canvas: Canvas) {
            // Text is placed first, so stars and a bright moon can keep clear of it.
            when {
                content.temperature == null -> layMessage()
                w >= 150 && sky < 112 -> layRow(content.temperature)
                w >= 200 -> layWide(content.temperature)
                else -> layColumn(content.temperature)
            }
            if (palette == null) canvas.drawColor(theme.paper.toArgb())
            else {
                drawSky(canvas, palette)
                drawGround(canvas, palette)
            }
            drawing.forEach { it(canvas) }
        }

        fun place(block: Block, x: Float, top: Float) {
            texts += RectF(x, top, x + block.width, top + block.height)
            drawing += { canvas ->
                val font = block.paint.fontMetrics
                val baseline = (block.lineHeight - font.descent - font.ascent) / 2
                block.lines.forEachIndexed { i, line ->
                    canvas.drawText(line, x, top + i * block.lineHeight + baseline, block.paint)
                }
            }
        }

        fun place(digits: Digits, x: Float, bottom: Float) {
            texts += RectF(x, bottom - digits.height, x + digits.width, bottom)
            drawing += { canvas -> digits.draw(canvas, x, bottom) }
        }

        fun stack(blocks: List<Block>, x: Float, top: Float) {
            var y = top
            for (block in blocks) {
                place(block, x, y)
                y += block.height
            }
        }

        /**
         * What to say, best first: the coming change even if it must be set smaller, because the
         * picture already shows the sky now; then the sky now; then the range alone.
         */
        val tellings =
            content.headline.partition { it != content.condition }.toList().filter { it.isNotEmpty() } +
                listOf(emptyList())

        /** One of [tellings], then the range; the range gives way first, then the headline's length. */
        fun outlook(wordings: List<String>, width: Float, room: Float, headlineLines: Int): List<Block> {
            val range = fitOrNull(content.range, rangeStyle, width)
            if (wordings.isEmpty()) return listOfNotNull(range).takeIf { it.height() <= room }.orEmpty()
            for (withRange in listOf(range != null, false).distinct())
                for (count in headlineLines downTo 1) {
                    val headline =
                        fitOrNull(wordings, headlineStyle, width, count, headlineStyle.gradualSteps)
                            ?: continue
                    // Never larger than the headline above it.
                    val steps =
                        rangeStyle.gradualSteps.map { scales ->
                            scales.filter { it * rangeStyle.size <= headline.paint.textSize }
                        }
                    val extra =
                        if (withRange) fitOrNull(content.range, rangeStyle, width, steps = steps) else null
                    val lines = listOfNotNull(headline, extra)
                    if (lines.height() <= room) return lines
                }
            return emptyList()
        }

        fun outlook(width: Float, room: Float, headlineLines: Int): List<Block> =
            tellings
                .firstNotNullOfOrNull { outlook(it, width, room, headlineLines).ifEmpty { null } }
                .orEmpty()

        fun List<Block>.height() = sumOf { it.height.toDouble() }.toFloat()

        fun layRow(temperature: String) {
            val room = sky - 2 * pad + 4
            val digits = makeDigits(temperature, (w - 2 * SIDE - 12) * .42f, min(room - 4, 62f))
            val x = SIDE + max(digits.width, min(48f, w * .3f)) + 12
            val width = w - x - SIDE + 4
            val status =
                fit(content.status, statusStyle, width, if (2 * statusStyle.lineHeight <= room) 2 else 1)
            val name = fit(content.place, nameStyle, width)
            val title = listOfNotNull(name, status).takeIf { it.height() <= room } ?: listOfNotNull(status)
            val column = title + outlook(width, room - title.height(), 2)
            place(digits, SIDE, (sky + digits.height) / 2)
            stack(column, x, (sky - column.height()) / 2)
        }

        fun layWide(temperature: String) {
            val width = w - 2 * SIDE
            val name = fit(content.place, nameStyle, width)
            val status = fit(content.status, statusStyle, width)
            val sideBySide = name != null && status != null && name.width + status.width + 16 <= width
            val title = if (sideBySide) listOfNotNull(name) else listOfNotNull(name, status)
            val room = sky - 2 * pad - title.height() - 8
            if (room < 44) return layRow(temperature)
            stack(title, SIDE, pad - 2)
            if (sideBySide)
                place(status, SIDE + width - status.width, pad - 2 + (name.height - status.height) / 2)
            val digits = makeDigits(temperature, width * if (w < 300) .52f else .46f, min(room, 104f))
            val x = SIDE + digits.width + 14
            val column = outlook(w - SIDE - x, room, 3)
            place(digits, SIDE, sky - pad)
            stack(column, x, sky - pad - column.height() + 3)
        }

        fun layColumn(temperature: String) {
            val width = w - 2 * SIDE
            val name = fit(content.place, nameStyle, width)
            val status = fit(content.status, statusStyle, width, 2)
            val least = 28f
            val whole = listOfNotNull(name, status)
            // At the largest font scales the digits keep their room and the name gives way.
            val title =
                if (sky - 2 * pad - whole.height() - 6 >= least) whole else listOfNotNull(status)
            val room = sky - 2 * pad - title.height() - 6
            stack(title, SIDE, pad - 2)
            // With no room under them, slightly smaller digits can leave some at their side.
            val besideDigits = listOf(1f, .56f).map { makeDigits(temperature, width * it, min(room, 104f)) }
            for (wordings in tellings) {
                val below = outlook(wordings, width, room - 42 - 7, 3)
                if (below.isNotEmpty()) {
                    val top = sky - pad - below.height()
                    val tallest = min(room - below.height() - 7, 104f)
                    place(makeDigits(temperature, width, tallest), SIDE, top - 7)
                    return stack(below, SIDE, top)
                }
                for (digits in besideDigits) {
                    val x = SIDE + digits.width + 10
                    val beside = outlook(wordings, w - 10 - x, digits.height + 6, 2)
                    if (beside.isEmpty()) continue
                    place(digits, SIDE, sky - pad)
                    return stack(beside, x, sky - pad - digits.height / 2 - beside.height() / 2)
                }
            }
            place(besideDigits.first(), SIDE, sky - pad)
        }

        fun layMessage() {
            val width = w - 2 * SIDE
            val room = sky - 2 * pad
            val name = fit(content.place, nameStyle, width)
            val status = fit(content.status, statusStyle, width, 2)
            val message = fitOrNull(content.headline, messageStyle, width, 2)
            val short = fit(content.headline, headlineStyle, width)
            val below =
                listOf(listOf(message ?: short, status), listOf(short, status), listOf(short))
                    .map { it.filterNotNull() }
                    .firstOrNull { it.height() <= room + 4 }
                    .orEmpty()
            if (name != null && name.height + below.height() <= room) place(name, SIDE, pad - 2)
            stack(below, SIDE, sky - pad - below.height() + 2)
        }

        fun drawGround(canvas: Canvas, palette: SkyPalette) {
            val widest =
                content.hours.maxOfOrNull { hourTempStyle.paint.measureText(it.temperature) } ?: 0f
            val cell = max(max(hourStyle.paint.measureText("12PM"), widest) + 7, 36f)
            val count = ((w - SIDE) / cell).toInt().coerceIn(1, 8)
            val hours = content.hours.take(count)
            val step = (w - SIDE) / hours.size.coerceAtLeast(1)
            val temps = hours.mapNotNull { it.tempF }.ifEmpty { listOf(content.tempF) }
            val colors = temps.map { groundColor(it, palette.night).toArgb() }
            val paint = Paint(Paint.DITHER_FLAG)
            if (colors.size == 1) paint.color = colors.single()
            else
                paint.shader =
                    LinearGradient(0f, 0f, w, 0f, colors.toIntArray(), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, sky, w, h, paint)
            if (!showHours) return
            hours.forEachIndexed { i, hour ->
                val x = SIDE + i * step
                stack(
                    listOf(
                        Block(listOf(hour.label), hourStyle.paint, hourStyle.lineHeight),
                        Block(listOf(hour.temperature), hourTempStyle.paint, hourTempStyle.lineHeight),
                    ),
                    x,
                    sky + 6,
                )
            }
        }

        fun drawSky(canvas: Canvas, palette: SkyPalette) {
            val conditions = content.sky ?: return
            if (hasPrint && backdrop != null) {
                val bw = backdrop.width.toFloat()
                val bh = backdrop.height.toFloat()
                val targetRatio = w / sky.coerceAtLeast(1f)
                val srcRatio = bw / bh
                val src = if (srcRatio > targetRatio) {
                    val cw = bh * targetRatio
                    val left = ((bw - cw) / 2f).toInt()
                    Rect(left, 0, (left + cw).toInt().coerceAtMost(backdrop.width), backdrop.height)
                } else {
                    val ch = bw / targetRatio
                    val top = ((bh - ch) * .35f).toInt().coerceIn(0, (backdrop.height - ch.toInt()).coerceAtLeast(0))
                    Rect(0, top, backdrop.width, (top + ch).toInt().coerceAtMost(backdrop.height))
                }
                canvas.drawBitmap(backdrop, src, RectF(0f, 0f, w, sky), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                val scrim = Paint(Paint.DITHER_FLAG)
                val stops = if (printDark) {
                    intArrayOf(Color(0x660b1626).toArgb(), Color(0x1f0b1626).toArgb(), Color(0x7a0b1626).toArgb())
                } else {
                    intArrayOf(Color(0x5cf4eedc).toArgb(), Color(0x14f4eedc).toArgb(), Color(0x6ef4eedc).toArgb())
                }
                scrim.shader = LinearGradient(0f, 0f, 0f, sky, stops, floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, w, sky, scrim)
                if (conditions.precipitation != null) {
                    canvas.save()
                    canvas.clipRect(0f, 0f, w, sky)
                    drawPrecipitation(canvas, conditions, palette)
                    canvas.restore()
                }
                return
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
            paint.shader =
                LinearGradient(
                    0f,
                    0f,
                    0f,
                    sky,
                    palette.stops.map { it.toArgb() }.toIntArray(),
                    null,
                    Shader.TileMode.CLAMP,
                )
            canvas.drawRect(0f, 0f, w, sky, paint)
            canvas.save()
            canvas.clipRect(0f, 0f, w, sky)
            if (palette.starsVisible > 0) drawStars(canvas, palette)
            drawSunOrMoon(canvas, conditions, palette)
            drawClouds(canvas, conditions.cloud, palette)
            if (conditions.precipitation != null) drawPrecipitation(canvas, conditions, palette)
            canvas.restore()
        }

        fun covered(x: Float, y: Float, radius: Float) =
            texts.any {
                x + radius > it.left && x - radius < it.right && y + radius > it.top && y - radius < it.bottom
            }

        /** Moves a disc a little up or down, never east or west, to keep off the words. */
        fun clearOf(x: Float, y: Float, radius: Float): Float {
            val highest = min(y, radius + 5)
            val steps = generateSequence(0f) { it + 2 }.takeWhile { it <= sky * .3f }
            return steps
                .flatMap { sequenceOf(y + it, y - it) }
                .firstOrNull { it in highest..(sky - radius) && !covered(x, it, radius + 3) } ?: y
        }

        fun drawStars(canvas: Canvas, palette: SkyPalette) {
            val random = kotlin.random.Random(41)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            repeat((w * sky / 1100).toInt().coerceIn(12, 90)) {
                val x = random.nextFloat() * w
                val y = random.nextFloat().pow(1.3f) * sky * .92f
                val bright = random.nextFloat()
                val radius = .5f + bright.pow(4) * .8f
                if (covered(x, y, radius + 3)) return@repeat
                val alpha = palette.starsVisible * (.35f + .65f * bright) * (1 - y / sky * .7f)
                paint.color = palette.ink.copy(alpha = alpha).toArgb()
                canvas.drawCircle(x, y, radius, paint)
            }
        }

        fun drawSunOrMoon(canvas: Canvas, conditions: SkyConditions, palette: SkyPalette) {
            val veil = ((conditions.cloud ?: 0.0) / 100).coerceIn(0.0, 1.0).toFloat()
            if (conditions.precipitation != null || veil > .9f) return
            fun height(altitude: Double) =
                (sky * (1 - sin(Math.toRadians(altitude.coerceIn(-6.0, 90.0))) * .93)).toFloat()
            val margin = 26f
            fun across(progress: Float) = margin + (w - 2 * margin) * progress.coerceIn(0f, 1f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
            if (conditions.sunAltitude > DAY_SKY_ALTITUDE) {
                val x = across(conditions.sunProgress)
                val radius = (sky * .13f).coerceIn(9f, 20f)
                val y = clearOf(x, height(conditions.sunAltitude), radius)
                val reach = max(w * .5f, sky * .8f)
                val strength = 1 - veil * .9f
                fun glow(alpha: Float) = palette.glow.copy(alpha = alpha * strength).toArgb()
                paint.shader =
                    RadialGradient(
                        x,
                        y,
                        reach,
                        intArrayOf(glow(.85f), glow(.42f), glow(0f)),
                        floatArrayOf(0f, .3f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                canvas.drawCircle(x, y, reach, paint)
                // With no clear spot the glow alone says where it is.
                if (covered(x, y, radius)) return
                paint.shader = null
                paint.color = palette.sun.copy(alpha = strength).toArgb()
                canvas.drawCircle(x, y, radius, paint)
            } else if (conditions.moonAltitude > 0) {
                val x = across(conditions.moonProgress)
                val radius = (sky * .085f).coerceIn(7f, 14f)
                val y = clearOf(x, height(conditions.moonAltitude), radius)
                if (covered(x, y, radius)) return
                paint.color = lerp(palette.horizon, Color(0xfff4ecd6), 1 - veil * .7f).toArgb()
                moon(x, y, radius, conditions.moonPhase)?.let { canvas.drawPath(it, paint) }
            }
        }

        fun moon(x: Float, y: Float, radius: Float, phase: Double): Path? {
            val illumination = (1 - cos(2 * PI * phase)) / 2
            if (illumination < .02) return null
            val waxing = phase < .5
            val inner = abs(cos(2 * PI * phase)).toFloat() * radius
            return Path().apply {
                arcTo(
                    RectF(x - radius, y - radius, x + radius, y + radius),
                    -90f,
                    if (waxing) 180f else -180f,
                    true,
                )
                arcTo(
                    RectF(x - inner, y - radius, x + inner, y + radius),
                    90f,
                    if ((illumination > .5) == waxing) 180f else -180f,
                    false,
                )
                close()
            }
        }

        /** Flat stratus whose average width is the reported cover, as in the app. */
        fun drawClouds(canvas: Canvas, cloud: Double?, palette: SkyPalette) {
            val cover = ((cloud ?: return) / 100).coerceIn(0.0, 1.0).toFloat()
            if (cover < .1f) return
            val random = kotlin.random.Random(19)
            val rows = 4
            repeat(rows) { row ->
                val spread = (random.nextFloat() - .5f) * .7f * min(cover, 1 - cover) * 2
                val height = sky * (.13f + .1f * random.nextFloat())
                val share = if (cover > .9f) 1f else (cover + spread).coerceIn(0f, 1f)
                val width = max(w * share, height * 2.5f)
                val top = sky * (.04f + row * .2f + random.nextFloat() * .05f)
                val left = (w - width) * random.nextFloat()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
                val clear = palette.cloud.copy(alpha = 0f).toArgb()
                val band =
                    LinearGradient(
                        0f,
                        top,
                        0f,
                        top + height,
                        intArrayOf(clear, palette.cloud.copy(alpha = .85f).toArgb(), clear),
                        floatArrayOf(0f, .35f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                // Ends feather out, unless the layer runs past both edges.
                val feather = min(.5f, 26f / width)
                val ends =
                    LinearGradient(
                        left,
                        0f,
                        left + width,
                        0f,
                        intArrayOf(0, -1, -1, 0),
                        floatArrayOf(0f, feather, 1 - feather, 1f),
                        Shader.TileMode.CLAMP,
                    )
                paint.shader =
                    if (width > w * .97f) band else ComposeShader(band, ends, PorterDuff.Mode.DST_IN)
                canvas.drawRect(left, top, left + width, top + height, paint)
            }
        }

        fun drawPrecipitation(canvas: Canvas, conditions: SkyConditions, palette: SkyPalette) {
            val snow = conditions.precipitation?.isSnow == true
            val strength = (conditions.rateInPerHour / .3).coerceIn(.12, 1.0).toFloat()
            val lean = ((conditions.windMph ?: 0.0) / 40).coerceIn(0.0, .7).toFloat()
            val count = (w * sky / (if (snow) 650 else 420) * sqrt(strength)).toInt()
            val random = kotlin.random.Random(7)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = (if (snow) palette.flake else palette.streak).toArgb()
            paint.strokeWidth = 1.1f
            paint.strokeCap = Paint.Cap.ROUND
            repeat(count) {
                val x = random.nextFloat() * w
                val y = random.nextFloat() * sky
                val z = random.nextFloat()
                if (snow) canvas.drawCircle(x, y, .9f + z * 1.5f, paint)
                else {
                    val length = 8 + 9 * z
                    canvas.drawLine(x, y - length, x + length * lean * .8f, y, paint)
                }
            }
        }
    }
}
