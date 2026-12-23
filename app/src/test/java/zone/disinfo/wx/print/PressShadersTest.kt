package zone.disinfo.wx.print

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PressShadersTest {
    private val programs = PressShaders.run {
        mapOf(
            "COLOUR" to COLOUR, "KEY" to KEY, "RESERVE" to RESERVE, "SQUEEZE" to SQUEEZE,
            "COVER" to COVER, "TRAP" to TRAP, "LAY" to LAY, "PAPER" to PAPER,
        )
    }

    private fun samplers(text: String) = Regex("""uniform sampler2D ([^;]+);""").findAll(text)
        .flatMap { it.groupValues[1].split(",") }.map { it.trim() }.toList()

    @Test
    fun everyProgramLeavesTheLastTextureUnitForUploads() {
        // OpenGL ES 3 promises 16 units, and PressGl uploads through the last of them.
        for ((name, text) in programs) assertTrue("$name: ${samplers(text)}", samplers(text).size in 1..15)
    }

    @Test
    fun programsBeginWithTheirVersionAndDeclareNothingTwice() {
        for ((name, text) in programs + ("VERTEX" to PressShaders.VERTEX)) {
            assertTrue(name, text.startsWith("#version 300 es\n"))
            val all = samplers(text)
            assertEquals(name, all.distinct(), all)
            assertEquals(name, text.count { it == '{' }, text.count { it == '}' })
        }
    }

    @Test
    fun coverReadsAsManyTargetsAsThePressMayUse() {
        assertEquals(PressGl.MAX_GROUPS, samplers(PressShaders.COVER).count { it.startsWith("u_g") })
    }

    @Test
    fun aPhoneIsRefusedForWhatItLacks() {
        val half = "GL_EXT_color_buffer_half_float"
        assertNull(PressGl.lacking("a $half b", 4096, 16))
        assertNull(PressGl.lacking("GL_EXT_color_buffer_float", 16384, 32))
        assertNotNull(PressGl.lacking("GL_OES_texture_float", 16384, 32))
        assertNotNull(PressGl.lacking(half, 2048, 32))
        assertNotNull(PressGl.lacking(half, 4096, 8))
    }
}
