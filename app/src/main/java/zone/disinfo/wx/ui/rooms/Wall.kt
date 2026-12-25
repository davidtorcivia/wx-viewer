package zone.disinfo.wx.ui.rooms

/** A frame on the wall of places, in dp: its left upper corner and its size without the words under it. */
internal data class Frame(val x: Float, val y: Float, val width: Float, val height: Float)

/** The frames of a wall [width] dp wide, and how high it is. */
internal class Wall(val frames: List<Frame>, val height: Float)

/**
 * The first print is the largest and has two small ones beside it; then rows of a narrow and a broad one, in turn. In [large] letters every print has a row of its own, so that its words
 * have room. [words] is the height of the two lines under a print.
 */
internal fun wall(count: Int, width: Float, large: Boolean, words: Float): Wall {
    val k = width / 360
    val frames = ArrayList<Frame>()
    var y = 0f
    var row = 0
    while (frames.size < count) {
        val left = count - frames.size
        val high = if (row == 0) 304f else 196f
        val made = when {
            large -> listOf(Frame(0f, y, width, if (row == 0) 300f else 190f))
            row == 0 && left == 1 -> listOf(Frame(0f, y, width, high))
            row == 0 -> {
                // Beside the large one two small ones and their words end where it ends.
                val small = (high - words - AIR) / 2
                listOf(Frame(0f, y, 212 * k, high), Frame(228 * k, y, 132 * k, small), Frame(228 * k, y + small + words + AIR, 132 * k, small)).take(left)
            }
            left == 1 -> listOf(Frame(0f, y, width, 184f))
            row % 2 == 1 -> listOf(Frame(0f, y, 140 * k, high), Frame(156 * k, y, 204 * k, high))
            else -> listOf(Frame(0f, y, 204 * k, high), Frame(220 * k, y, 140 * k, high))
        }
        frames += made
        y += made.first().height + words + AIR + 8
        row++
    }
    return Wall(frames, y)
}

private const val AIR = 10f

/** What a picture [picture] wide and high shows in a frame [frame] wide and high: its left, upper, right and lower edge. It fills the frame, and more of the sky is cut than of the ground. */
internal fun crop(picture: Pair<Int, Int>, frame: Pair<Float, Float>): FloatArray {
    val scale = maxOf(frame.first / picture.first, frame.second / picture.second)
    val wide = frame.first / scale
    val high = frame.second / scale
    val x = maxOf(0f, (picture.first - wide) / 2)
    val y = maxOf(0f, (picture.second - high) * .45f)
    return floatArrayOf(x, y, x + wide, y + high)
}
