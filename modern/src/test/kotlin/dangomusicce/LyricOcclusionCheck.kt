package dangomusicce

import dangomusicce.platform.Fixed
import dangomusicce.platform.Gl
import dangomusicce.platform.GlState
import dangomusicce.platform.Imm
import dangomusicce.platform.ModernGfx
import dangomusicce.platform.ModernWorld
import dangomusicce.ui.glass.GlassTarget
import org.junit.jupiter.api.Assertions.*
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL14.GL_DEPTH_COMPONENT24
import org.lwjgl.opengl.GL30.*

/** A bright strip behind a foreground edge. Exercise the real seven-level blur, not just shader linking. */
internal fun verifyLyricOcclusion() {
    val state = GlState()
    val scene = GlassTarget()
    val depth = glGenRenderbuffers()
    val rgba = BufferUtils.createByteBuffer(4)
    val z = BufferUtils.createFloatBuffer(1)
    fun red(x: Int, y: Int): Int {
        glReadPixels(x, y, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
        return rgba[0].toInt() and 255
    }
    fun depthAt(x: Int, y: Int): Float {
        glReadPixels(x, y, 1, 1, GL_DEPTH_COMPONENT, GL_FLOAT, z)
        return z[0]
    }
    fun strip(left: Float = -0.5f, right: Float = 0.5f) {
        Fixed.pose.translate(0f, 0f, 0.99f) // depth 0.995, between the two surfaces
        Fixed.color(1f, 1f, 1f, 1f)
        Imm.begin(false)
        Imm.vertex(left, -0.2f)
        Imm.vertex(right, -0.2f)
        Imm.vertex(right, 0.2f)
        Imm.vertex(left, 0.2f)
        Imm.endFixed()
    }
    try {
        scene.ensure(256, 128)
        scene.bind()
        val glow = ModernGfx.glow
        ModernWorld.basePose.identity()
        // A depthless scene must not draw an unoccluded substitute or leave the glow target bound.
        assertFalse(glow.beginDepthTested(true))
        assertEquals(scene.fbo, glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING))
        assertFalse(ModernWorld.beginDepthTested(false))
        for (format in intArrayOf(GL_DEPTH_COMPONENT24, GL_DEPTH24_STENCIL8, GL_DEPTH_COMPONENT32F)) {
            glBindRenderbuffer(GL_RENDERBUFFER, depth)
            glRenderbufferStorage(GL_RENDERBUFFER, format, 256, 128)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER,
                if (format == GL_DEPTH24_STENCIL8) depth else 0)
            glBindRenderbuffer(GL_RENDERBUFFER, 0)
            assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER))
            fun clearScene(foregroundWidth: Int) {
                Gl.depthMask(true)
                Gl.scissor(false)
                glClearDepth(0.999)
                glClearColor(0f, 0f, 0f, 1f)
                glClear(GL_DEPTH_BUFFER_BIT or GL_COLOR_BUFFER_BIT)
                Gl.scissorBox(0, 0, foregroundWidth, 128)
                Gl.scissor(true)
                glClearDepth(0.98)
                glClearColor(0.2f, 0f, 0f, 1f)
                glClear(GL_DEPTH_BUFFER_BIT or GL_COLOR_BUFFER_BIT)
                Gl.scissor(false)
            }
            fun drawGlow(clipped: Boolean) {
                assertTrue(if (clipped) glow.beginDepthTested(true) else glow.begin(), "Depth format $format")
                if (clipped) assertTrue(ModernWorld.beginDepthTested(true)) else ModernWorld.begin()
                strip()
                glow.end(1f, 1f, 1f, 12f, 0.85f)
                ModernWorld.resync()
            }
            clearScene(128)
            val front = depthAt(127, 64)
            val back = depthAt(129, 64)
            ModernGfx.guarded {
                drawGlow(true)
                assertEquals(51, red(127, 64), "Bright halo leaked onto foreground")
                assertEquals(51, red(127, 79), "Blur leaked past the glyph edge")
                assertTrue(red(129, 64) > 180, "Visible glyph light lost")
                assertTrue(red(129, 79) > 8, "Visible halo lost")
                assertTrue(ModernWorld.beginDepthTested(false))
                strip()
            }
            assertEquals(51, red(127, 64), "Foreground text leaked")
            assertEquals(255, red(129, 64))
            assertEquals(front, depthAt(127, 64))
            assertEquals(back, depthAt(129, 64), "Lyrics changed scene depth")
            clearScene(196)
            ModernGfx.guarded { drawGlow(true) }
            assertEquals(0, red(198, 64), "A fully hidden glyph still emits light")
            ModernGfx.guarded { drawGlow(false) }
            assertTrue(red(127, 64) > 180, "Turning occlusion off did not restore overlay mode")
            assertEquals(GL_NO_ERROR, glGetError())
        }
        Gl.viewport(1, 1, 255, 127)
        Gl.scissor(false)
        Gl.depthMask(true)
        glClearDepth(1.0)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_DEPTH_BUFFER_BIT or GL_COLOR_BUFFER_BIT)
        ModernGfx.guarded {
            assertTrue(glow.beginDepthTested(true))
            assertTrue(ModernWorld.beginDepthTested(true))
            strip(1f - 2f / 255, 1f)
            glow.end(1f, 1f, 1f, 8f, 0.5f)
            ModernWorld.resync()
        }
        assertTrue(red(255, 64) > 30, "The last unpaired column of an odd viewport disappeared")
        assertEquals(0, red(0, 64), "Glow escaped the viewport")
        assertEquals(1f, depthAt(255, 64))
        assertEquals(GL_NO_ERROR, glGetError())
    } finally {
        glClearDepth(1.0)
        glDeleteRenderbuffers(depth)
        scene.delete()
        state.restore()
    }
}
