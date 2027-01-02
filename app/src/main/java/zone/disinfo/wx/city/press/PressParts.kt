package zone.disinfo.wx.city.press

/*
 * What stands between the mind of the city press and its hand. The mind (this package, without a graphics chip) knows the
 * hour, the weather, who is there and where the picture lies; the hand (OpenGL) prints it. This file holds everything that
 * goes from one to the other: plain numbers, no rules. The names are those of the web press, `press.src.js` of the kit,
 * whose uniforms and planes they are. The file changes only by adding.
 *
 * One unit is one unit of the drawing (0,0..412,892 is the old page), x to the right, y down. Colours are densities of ink.
 */

/** What of a city is the same at every hour and in every window: for `once` and `build`. */
internal class PressCity(
    val id: String,
    /** The number for hairs and grain; the hairs in the paper are drawn by it. */
    val seed: Int,
    /** Texture `tab`: how the wood of each ink behaves. [GRAIN_ROWS] rows of 4 dots RGBA32F; row 0 the sky, row i ink i. */
    val grain: FloatArray,
    /** `tint` of the paper pass. */
    val tint: FloatArray,
    /** From back to front; the first has number 1. */
    val flats: List<PressFlat>,
    /** People, animals, plants, boats. [FigureAt.figure] is the place in this list. */
    val figures: List<PressFigure>,
    /** `corner`: the upper left corner of the whole sheet, in units, and its [width] and [height]. */
    val left: Float = 0f,
    val top: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    /** Windows one by one: they have the numbers 1, 2 .. in the picture `pm` and in row 24 of the palette. */
    val panes: List<PressPane> = emptyList(),
    /** Clouds that the city has cut itself, on one sheet, `sk`, of [cloudWidth] x [cloudHeight] dots. */
    val clouds: List<PressCloud> = emptyList(),
    val cloudWidth: Int = 0,
    val cloudHeight: Int = 0,
    /** A line may go over the sheet with another light behind it. */
    val hasFronts: Boolean = false,
    /** A lamp lights a room from inside, and its light falls as one of the inks is drawn. */
    val hasCasts: Boolean = false,
) {
    /** It has pictures that need the longer text of the last pass. */
    val hasMore: Boolean get() = clouds.isNotEmpty() || hasFronts

    companion object {
        const val GRAIN_ROWS = 256
    }
}

/** A window at rest: the number of its flat, its box in units, and how far it goes with that flat when the camera's slide is 1. */
internal class PressPane(val flat: Int, val box: DoubleArray, val slideX: Double, val slideY: Double)

/** Where the planes of a cloud lie on the sheet of all, in dots. */
internal class PressCloud(val name: String, val u: Int, val v: Int, val width: Int, val height: Int)

/** One layer of the place. */
internal class PressFlat(
    /** 1 for the farthest: `flat_` in the shaders. */
    val number: Int,
    val name: String,
    /** `box` of the vertex shader: left, top, right, bottom of the whole sheet in units. */
    val box: FloatArray,
    /** How far it moves in units when the camera's slide is 1. `dv` = slide of the camera * this. */
    val slideX: Float,
    val slideY: Float,
    /** `lut`: 64 whole numbers, the number in a plane -> the number of the ink in the palette. */
    val inks: IntArray,
)

/** One sheet with all poses of somebody, side by side in [columns] and [rows]. */
internal class PressFigure(
    val name: String,
    /** `box` of the vertex shader: one pose, in units round its foot. */
    val box: FloatArray,
    val columns: Int,
    val rows: Int,
    val poses: Int,
    val inks: IntArray,
    /** No first picture waits for it: nothing of it is read before there is one. */
    val isLate: Boolean = false,
)

/**
 * Where the picture lies in its window: what `build` needs. While two of them are [same], the laid sheets stay as they are, whatever the
 * hour. The window is [width] x [height] dots as printed; the glass may scale that up.
 */
internal class PressLay(
    val width: Int,
    val height: Int,
    /** The unit in the upper left corner. */
    val x0: Float,
    val y0: Float,
    /** Dots a unit. `cam` of every shader is x0, y0, [dots], 0. */
    val dots: Float,
    /** 0..1: how far the flats have moved, see [PressFlat.slideX]. The places of figures and lamps have it in them already. */
    val slide: Float,
) {
    fun same(o: PressLay?) = o != null && width == o.width && height == o.height && x0 == o.x0 && y0 == o.y0 && dots == o.dots && slide == o.slide
}

/** Somebody in a picture. The order of the list is the order of printing. */
internal class FigureAt(
    /** Place in [PressCity.figures]. */
    val figure: Int,
    /** `at`: where the foot stands, in units. */
    val x: Float,
    val y: Float,
    /** `cel` = pose % columns, pose / columns, 1 / columns, 1 / rows. */
    val pose: Int,
    /** `flat_`: hidden by every flat with a higher number. */
    val flat: Int,
    val flip: Boolean,
    /** `bend`: what the wind does to a plant. */
    val bend: Float,
    /** `at.z`: how large, 1 as they are drawn. */
    val size: Float = 1f,
    /** `ins`: how much of the lamp in a room falls on them. */
    val inside: Float = 0f,
    /** `thr`: how far their shadow falls in that light, sideways and down, for each unit of height; both 0: it does not. */
    val throwsX: Float = 0f,
    val throwsY: Float = 0f,
)

/** The hand must know which letters the app prints; it needs them for nothing else. */
internal enum class WordInk(val red: Int, val green: Int, val blue: Int) { Pale(250, 243, 222), Dark(8, 14, 26) }

/**
 * All numbers of one picture: palette, figures, and the uniforms of the last pass, `FRAME`, by their names there; some end in `_`
 * (`sky_`, `wx1_`), because within the shader the short name is what holds at one dot. Whoever gets one must be done with it before asking for the next: the arrays are used again.
 */
internal class PressFrame(
    /** Texture `pal`: [PALETTE_WIDTH] x [PALETTE_HEIGHT] dots RGBA32F. Only new when [paletteTurn] is another number than before. */
    val palette: FloatArray,
    val paletteTurn: Int,
    val figures: List<FigureAt>,
    val sky: FloatArray,
    val band: FloatArray,
    val wx1: FloatArray,
    val wx2: FloatArray,
    val wx3: FloatArray,
    val sunp: FloatArray,
    val moonp: FloatArray,
    /** How far the moon has come up out of the haze, 0..1. */
    val moonk: Float,
    val qb1: FloatArray,
    val qb2: FloatArray,
    val qb3: FloatArray,
    val foot: FloatArray,
    /** Clouds: `nc` of them, 4 numbers each in [cw] and [ci]. */
    val nc: Int,
    val cw: FloatArray,
    val ci: FloatArray,
    /** 17 flats of 4 numbers; the first is no flat. */
    val fd: FloatArray,
    /** Lamps: `nl` of them, 4 numbers each in [lp] and [lq], 3 in [lc]. */
    val nl: Int,
    val lp: FloatArray,
    val lq: FloatArray,
    val lc: FloatArray,
    /** Lightning: `nz` points of 3 numbers. */
    val nz: Int,
    val bz: FloatArray,
    val paper: FloatArray,
    val kBand: FloatArray,
    val kCl: FloatArray,
    val kCs: FloatArray,
    val kSun: FloatArray,
    val kMoon: FloatArray,
    val kFog: FloatArray,
    val kLine: FloatArray,
    val kSnow: FloatArray,
    val kWarm: FloatArray,
    val kFlake: FloatArray,
    /** Headline, line under it, date and big number. */
    val words: WordInk,
    /** The names of places at the top. */
    val top: WordInk,
    /** Rain or snow falls in this picture: it must not stand still while it is seen, and may be printed oftener than 7 times a second. */
    val falls: Boolean,
    /** Anything at all would look different a step later. False: with this hour, one print is enough. */
    val moves: Boolean,
    /** The big number, where it has another ink than the [words]. */
    val number: WordInk = words,
    /** `nk`: how many of the city's own clouds are in row 4 of the palette, 8 dots each, and whether one of them lies before the land. */
    val skies: Int = 0,
    val skiesOverLand: Boolean = false,
    /** `nf`: how many fronts are in row 4 from dot 108 on, 3 dots each, and whether the first divides two weathers. */
    val fronts: Int = 0,
    val frontOfWeather: Boolean = false,
    /** One of the fronts is the light of a lamp in a room: shadows of people belong to it. */
    val casts: Boolean = false,
) {
    /** It needs the longer text of the last pass. */
    val hasMore: Boolean get() = skies > 0 || fronts > 0

    companion object {
        const val PALETTE_WIDTH = 256
        const val PALETTE_HEIGHT = 25
        /** Clouds of the city's own and fronts, at most, in one picture. */
        const val SKIES = 12
        /** Stars that a city may cut itself. */
        const val STARS = 12
        const val FRONTS = 4
        /** Points of lightning, at most. */
        const val BOLT = 30
    }
}

/**
 * The planes of a sheet, by letter of the kit and channel. Of a flat: A0 drawing line, A1 A2 B0 B1 B2 loads 1 to 5, C0 the load over
 * them, C1 the mask, I0..J2 the numbers of the inks of these six loads. Of a figure: A0 line, A1 A2 loads, I0 I1 their
 * numbers, I2 the mask.
 */
internal enum class PlaneName { A0, A1, A2, B0, B1, B2, C0, C1, I0, I1, I2, J0, J1, J2 }

/**
 * One byte a dot, cut to what holds anything: [width] x [height] dots that lie at [x], [y] of the whole sheet. Everywhere else the
 * plane is nought. Where the sheet goes on beyond the cut, the outermost row or column of dots here is nought too, so a texture with
 * CLAMP_TO_EDGE reads the same as the whole sheet would, softly as well.
 */
internal class PressPlane(val bytes: ByteArray, val x: Int, val y: Int, val width: Int, val height: Int)

/** One flat or figure: the [width] and [height] of its whole sheet in dots, and its planes. A plane that is not there is nought all over. */
internal class PressBlock(val name: String, val width: Int, val height: Int, private val planes: Array<PressPlane?>) {
    operator fun get(plane: PlaneName): PressPlane? = planes[plane.ordinal]

    /** What it weighs on the chip at one byte a dot. */
    val bytes: Int get() = planes.sumOf { it?.bytes?.size ?: 0 }
}

/** Which figures one picture asks for, by their place in [PressCity.figures]. */
internal class PressNeeds(
    /** Without these the picture is not whole. */
    val now: List<Int>,
    /** Wanted soon, the nearest first: the hours beside this one, and the weather that comes. */
    val next: List<Int>,
) {
    /** All others may leave the chip. */
    fun drops(figure: Int) = figure !in now && figure !in next
}

/**
 * Where the hand gets its wood, from the cache or the pack. Every call may take long, so it belongs on a worker; several workers may
 * ask at once. A [zone.disinfo.wx.city.PackRefused] means that the city cannot be printed.
 */
internal interface PressPlanes : AutoCloseable {
    /** The flat with this [PressFlat.number]. Ask for them from back to front and forget each when it is laid. */
    fun flat(number: Int): PressBlock

    /** Null: the pack cannot give it, and the picture goes on without it (only sheets for some weathers may be missing). */
    fun figure(figure: Int): PressBlock?

    /** A cloud of the city's own by its place in [PressCity.clouds]: A0 how far it is to its edge, A1 load of the body, A2 of the second ink. Null as above. */
    fun cloud(cloud: Int): PressBlock? = null
}

/** The weathers a press knows; the names in packs are the same in small letters. */
internal enum class Weather { Clear, Few, Overcast, Fog, Drizzle, Rain, Thunder, Snow, Snowy, Wind, Heat, Ice, Smoke }

/** A chosen weather instead of that of the hours: [amount] 0..1, [clock] 0..24, [wind] in miles an hour, null as the weather brings it. */
internal class Wish(val weather: Weather, val clock: Double, val amount: Double = .6, val wind: Double? = null, /** Degrees Fahrenheit: people are dressed for it. */ val temperature: Double? = null) {
    /** The same weather, [hours] later. */
    fun later(hours: Double) = Wish(weather, ((clock + hours) % 24 + 24) % 24, amount, wind, temperature)
}

/**
 * Which picture is wanted. [hour] counts from the first hour of the forecast and may lie between two. [step] counts what moves by itself:
 * it grows by 7 a second, may be a fraction, and starts again at [STEPS]. Without [moving] everything stands, and [step] is to be 0.
 */
internal class PressMoment(
    val hour: Double, val step: Double = 0.0, val moving: Boolean = false, val wish: Wish? = null,
    /** Without rain, snow and lightning in the air: a picture that stands, over which somebody else lets them fall. */
    val bare: Boolean = false,
) {
    companion object {
        const val STEPS = 16_384
    }
}

/**
 * Where picture, words and number lie in one window. The camera makes it once for a window and a forecast, not for every hour. All but [lay] is
 * in units of the drawing.
 */
internal class PressPage(
    val lay: PressLay,
    /** Boxes in which the picture keeps quiet, for the words and for the number; null where there is none. */
    val wordsBox: FloatArray?,
    val numberBox: FloatArray?,
    /** Upper edge of what covers the bottom, and where its ground is full; null if nothing does. */
    val foot: FloatArray?,
    /** Two heights: where a dark band at the top would begin to fade, and end. */
    val band: FloatArray?,
    /** Width of the window in dp: some things are only shown where there is so much of it. */
    val wide: Double = Double.POSITIVE_INFINITY,
)

/** The mind, as the hand sees it. Not for two threads at once. */
internal interface PressMind {
    val city: PressCity

    /** Quick, without reading: call it for every picture. */
    fun frame(moment: PressMoment, page: PressPage): PressFrame

    /** Quick as well. Ask when the hour or the weather is another; the answer is the same object while nothing has changed. */
    fun needs(moment: PressMoment): PressNeeds
}
