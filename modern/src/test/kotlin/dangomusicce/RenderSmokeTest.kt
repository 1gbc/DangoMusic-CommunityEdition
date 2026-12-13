package dangomusicce

import com.mojang.blaze3d.systems.RenderSystem
import dangomusicce.font.FontManager
import dangomusicce.font.ModernFontTextures
import dangomusicce.gfx.CjkStyle
import dangomusicce.platform.Fixed
import dangomusicce.platform.Gl
import dangomusicce.platform.GlState
import dangomusicce.platform.Imm
import dangomusicce.platform.McCompat
import dangomusicce.platform.ModernWorld
import dangomusicce.shader.ShaderChecks
import java.awt.Font
import org.joml.Matrix4f
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.lwjgl.BufferUtils
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*

@Tag("opengl")
class RenderSmokeTest {
    @Test
    fun `GLSL links and the port draws pixels while restoring game state`() {
        assertTrue(glfwInit(), "GLFW could not initialize")
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 2)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(256, 128, "DangoMusic render test", 0, 0)
        assertNotEquals(0L, window)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            RenderSystem.initRenderThread()
            println("Render test GPU: ${glGetString(GL_RENDERER)}")
            ShaderChecks.run { shader, screen, bounds, style, dx, dy ->
                shader.setup(Matrix4f().translate(dx, dy, 0f), screen, bounds, style, 1f)
                Imm.begin(false)
                Imm.vertex(0f, 0f)
                Imm.vertex(240f, 0f)
                Imm.vertex(240f, 60f)
                Imm.vertex(0f, 60f)
                Imm.end()
            }
            McCompat.pushScreenProjection(Matrix4f())
            McCompat.pushIdentityModelView()
            glViewport(0, 0, 256, 128)
            glClearColor(0f, 0f, 0f, 1f)
            glClear(GL_COLOR_BUFFER_BIT)
            val saved = GlState()
            Gl.depthTest(false)
            Gl.cull(false)
            Gl.blend(false)
            Fixed.reset()
            Fixed.color(1f, 0f, 0f, 1f)
            Imm.begin(false)
            Imm.vertex(-0.75f, -0.75f)
            Imm.vertex(0.75f, -0.75f)
            Imm.vertex(0.75f, 0.75f)
            Imm.vertex(-0.75f, 0.75f)
            Imm.endFixed()
            Imm.flush()
            val pixel = BufferUtils.createByteBuffer(4)
            glReadPixels(128, 64, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
            assertTrue((pixel.get(0).toInt() and 255) > 240, "Center pixel is blank")
            assertEquals(0, pixel.get(1).toInt() and 255)
            glClear(GL_COLOR_BUFFER_BIT)
            Gl.alphaBlend()
            Fixed.reset(Matrix4f().rotateX((-Math.PI / 2).toFloat()))
            ModernWorld.drawRing(0.0, 0.0, 0.0, 0.3f, 0.8f, 0f, 1f, 0f, 1f, 64)
            Imm.flush()
            fun greenAt(x: Int): Int {
                glReadPixels(x, 64, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
                return pixel.get(1).toInt() and 255
            }
            val peak = greenAt(198)
            val feather = greenAt(218)
            assertTrue(peak > 230, "Rain ripple has no opaque peak")
            assertTrue(feather in 30..180 && feather < peak, "Rain ripple has no smooth feather")
            assertEquals(0, greenAt(128), "Rain ripple center must stay open")
            verifyFontTextures()
            verifyLyricOcclusion()
            saved.restore()
            McCompat.popModelView()
            McCompat.popScreenProjection()
            assertEquals(GL_NO_ERROR, glGetError())
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }

    private fun verifyFontTextures() {
        val manager = FontManager(ModernFontTextures)
        val fonts = manager.cjk
        val style = CjkStyle.ISLAND_BOLD
        val marker = Gl.genTexture()
        val oldRowLength = glGetInteger(GL_UNPACK_ROW_LENGTH)
        try {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 7)
            manager.load()
            val latin = manager.get("Inter-Regular-cut.ttf")
            assertTrue(glIsTexture(latin.textureId))
            assertTrue(latin.getTextWidth("Dango", 18f) > 0f)
            val face = Font("Serif", Font.PLAIN, 16)
            fonts.setFont(style, face, "first")
            val original = fonts.glyph('A', style)
            assertNotNull(original)
            fonts.setFont(style, Font("Monospaced", Font.PLAIN, 16), "second")
            assertNotSame(original, fonts.glyph('A', style))
            fonts.setFont(style, face, "first")
            assertSame(original, fonts.glyph('A', style))
            assertEquals(marker, Gl.currentTexture())
            assertEquals(7, glGetInteger(GL_UNPACK_ROW_LENGTH))

            fun verifyPixels() {
                Fixed.reset()
                Fixed.color(1f, 1f, 1f, 1f)
                glClear(GL_COLOR_BUFFER_BIT)
                fonts.draw("A", -0.5f, 0.4f, 1.1f, style)
                Imm.flush()
                val pixels = BufferUtils.createByteBuffer(256 * 128 * 4)
                glReadPixels(0, 0, 256, 128, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
                val lit = (0 until pixels.capacity() step 4).count { (pixels.get(it).toInt() and 255) > 128 }
                assertTrue(lit in 40..8000, "Unexpected glyph coverage: $lit")
            }
            verifyPixels()
            val retired = latin.textureId
            manager.unload()
            assertFalse(glIsTexture(retired))
            assertNotSame(original, fonts.glyph('A', style))
            verifyPixels()
        } finally {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, oldRowLength)
            manager.unload()
            Gl.deleteTexture(marker)
        }
    }
}
