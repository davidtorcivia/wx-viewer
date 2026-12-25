package zone.disinfo.wx.sheet

/** The pictures of a setting. The names in packs are the same in small letters. */
internal enum class SheetName { Storm, Snow, Fog, Clear, Low, Night, Grey, Bare }

internal enum class Falling { Nothing, Rain, Snow, Hail }

/** The parts of one plate as they lie in the file. [Head] tells of the [Cuts] and comes with them; a plate without cuts has neither. */
internal enum class SheetPart { Plate, Steps, Takes, Tone, Glow, Head, Cuts }

/** A box in units of its plate. */
internal class SheetBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * One master, [width] x [height] units. [tall] and [short] are the two framings that the artist has set, 412 wide and down to the strip of hours; where one master cannot serve both heights
 * there are two plates, and each has the other framing null. [number] tells plates of a picture apart in the file.
 */
internal class SheetPlate(val number: Int, val width: Float, val height: Float, val tall: SheetBox?, val short: SheetBox?)

/** What falls, as the picture was drawn: [strength] 0..1, [slant] units aside for each unit down, [pace] of its clock, colours (ARGB) over dark and over pale ground. */
internal class SheetFall(val kind: Falling, val strength: Float, val slant: Float, val fromRight: Boolean, val pace: Float, val overDark: Int, val overPale: Int)

/** Inks for the words, ARGB: small lines, number, foot. */
internal class SheetInks(val small: Int, val number: Int, val foot: Int)

/** Colours for the strip of hours, ARGB: near ground, far ground, and the sky from its top down. */
internal class SheetStrip(val ground: Int, val far: Int, val sky: IntArray)

/** One picture. [sky]: the colours (ARGB) of its uppermost rows, by which a taller glass gets more sky. */
internal class Sheet(val name: SheetName, val plates: List<SheetPlate>, val sky: IntArray, val fall: SheetFall, val inks: SheetInks, val strip: SheetStrip)

/**
 * A setting, `<land>.sheets`, opened. All it says has been checked, so nobody checks a length or a number again. It may be asked from several threads; whatever cannot be read is a
 * [zone.disinfo.wx.city.PackRefused], also after [close].
 */
internal interface SheetPack : AutoCloseable {
    val land: String
    val sha256: String

    /** Never empty; a picture that is missing is not in it. */
    val sheets: Map<SheetName, Sheet>

    /** The bytes of a part, unpacked but not decoded: WebP, PNG, the text of the head, the corners. Null: this plate has none. */
    fun read(sheet: Sheet, plate: SheetPlate, part: SheetPart): ByteArray?
}
