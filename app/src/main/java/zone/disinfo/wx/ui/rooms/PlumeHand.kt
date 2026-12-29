package zone.disinfo.wx.ui.rooms

/**
 * What a finger that slides over a river wants: the next river, or another hour. Nobody has to choose beforehand. A quick stroke turns the page and
 * a slower one takes the line along; whoever takes hold of the line itself, or of the hours under the river, always has the line.
 */
internal object PlumeHand {
    /** dp on both sides of the line within which it is taken hold of. */
    private const val GRIP = 26f
    /** dp a second: whoever sets off so quickly turns the page, and it goes with the finger from the first moment on. */
    private const val QUICK = 500f
    /** A stroke that begins slowly and is over so soon, in milliseconds, at so many dp a second, was one all the same. */
    private const val SOON = 260L
    private const val BRISK = 300f
    /** Milliseconds for which the line waits, so that it does not twitch under a stroke. */
    const val WAITS = 110L

    /** [line]: where the line stands, null without one; [x], [y]: where the finger came down; [hours]: where the hours begin. */
    fun holds(x: Float, y: Float, line: Float?, hours: Float) = y >= hours || line != null && kotlin.math.abs(x - line) <= GRIP

    /** After [way] dp in [ms] milliseconds, when it is sure that the finger slides. */
    fun turns(way: Float, ms: Long) = kotlin.math.abs(way) / ms.coerceAtLeast(1) * 1000 >= QUICK

    /** When it has left the glass: which way the pages go, 0 for none. */
    fun flung(way: Float, ms: Long) = if (ms > SOON || kotlin.math.abs(way) / ms.coerceAtLeast(1) * 1000 < BRISK) 0 else if (way < 0) 1 else -1
}
