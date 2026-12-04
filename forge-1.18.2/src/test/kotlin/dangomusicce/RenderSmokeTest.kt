package dangomusicce

import com.mojang.blaze3d.systems.RenderSystem
import dangomusicce.platform.Fixed
import dangomusicce.platform.Gl
import dangomusicce.platform.GlState
import dangomusicce.platform.Imm
import dangomusicce.platform.MatrixCompat
import dangomusicce.platform.ModernWorld
import dangomusicce.shader.impls.QuadShader
import dangomusicce.shader.impls.ui.*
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
            for (shader in listOf(QuadShader(), ShapeShader(), FontShader(), ImageShader(),
                GlassShader(), GlassBlurShader(), IconShader())) {
                shader.linkProgram()
                assertTrue(shader.getProgramID() > 0)
            }
            RenderSystem.setProjectionMatrix(MatrixCompat.toGame(Matrix4f()))
            RenderSystem.getModelViewStack().setIdentity()
            RenderSystem.applyModelViewMatrix()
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
            saved.restore()
            assertEquals(GL_NO_ERROR, glGetError())
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
    }
}
