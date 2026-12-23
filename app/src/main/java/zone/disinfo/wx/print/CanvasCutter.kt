package zone.disinfo.wx.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import java.nio.ByteBuffer
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/** Cuts with the platform's Canvas. It keeps the path of every shape, because one outline is cut into many blocks. */
class CanvasCutter : Cutter {
    private val paths = IdentityHashMap<Shape, Path>()
    private val remove = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var sheet: Bitmap? = null
    private var buffer = ByteBuffer.allocate(0)

    override fun cut(cuts: List<Cut>, scale: Float, x: Int, y: Int, w: Int, h: Int, out: ByteArray) {
        // One piece of memory for all blocks, always read back at the size of the cut.
        val b = sheet?.takeIf { it.allocationByteCount >= w * h }?.apply { reconfigure(w, h, Bitmap.Config.ALPHA_8) }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8).also {
                sheet?.recycle()
                sheet = it
            }
        b.eraseColor(0)
        val c = Canvas(b)
        c.clipRect(0, 0, w, h)
        c.translate(-x.toFloat(), -y.toFloat())
        c.scale(scale, scale)
        for (k in cuts) {
            // What lies outside the window costs nothing.
            val e = k.stroke / 2 + 1
            if ((k.shape.right + e) * scale < x || (k.shape.left - e) * scale > x + w || (k.shape.bottom + e) * scale < y || (k.shape.top - e) * scale > y + h) continue
            paint.color = Color.argb((k.alpha * 255).roundToInt(), 0, 0, 0)
            paint.style = if (k.stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeWidth = k.stroke
            paint.xfermode = if (k.erase) remove else null
            c.drawPath(paths.getOrPut(k.shape) { path(k.shape) }, paint)
        }
        val size = b.rowBytes * b.height
        if (buffer.capacity() < size) buffer = ByteBuffer.allocate(size)
        buffer.clear()
        b.copyPixelsToBuffer(buffer)
        val all = buffer.array()
        for (row in 0 until h) System.arraycopy(all, row * b.rowBytes, out, row * w, w)
    }

    override fun close() {
        sheet?.recycle()
        sheet = null
        buffer = ByteBuffer.allocate(0)
        paths.clear()
    }

    private fun path(s: Shape) = Path().apply {
        for (l in s.lines) {
            for (i in 0 until l.points.size - 1 step 2) if (i == 0) moveTo(l.points[0], l.points[1]) else lineTo(l.points[i], l.points[i + 1])
            if (l.closed) close()
        }
    }
}
