package zone.disinfo.wx.sheet.press

import java.util.concurrent.Executor
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.sheet.SheetMind
import zone.disinfo.wx.sheet.SheetPack

/**
 * The living press for sheets, live.js for this chip. It knows neither the page nor a forecast: only its [pack], and the [mind] that it asks. Only the pack makes one, see [SheetPack.press].
 *
 * NOT BUILT YET: it refuses, so the page keeps its finished picture, as on a phone whose chip cannot print.
 */
internal class SheetPress(private val pack: SheetPack, private val mind: SheetMind, private val worker: Executor, private val wake: () -> Unit) : ScenePress {
    override fun open(): Unit = throw ChipRefused("There is no press for ${pack.land} yet")

    override fun work(): Boolean = false

    override fun print(hour: Float, step: Int, width: Int, height: Int): Boolean = printBetween(hour, step.toDouble(), width, height)

    override fun printBetween(hour: Float, step: Double, width: Int, height: Int): Boolean = false

    override val moves: Moves get() = Moves.Lives

    override fun spare() = Unit
}
