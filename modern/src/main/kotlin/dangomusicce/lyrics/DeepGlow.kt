package dangomusicce.lyrics

import dangomusicce.DangoLogger
import dangomusicce.gfx.GlowPass
import dangomusicce.platform.Gl
import dangomusicce.platform.GlState
import dangomusicce.platform.Imm
import dangomusicce.platform.McCompat
import dangomusicce.platform.Perf
import dangomusicce.shader.LyricDepth
import dangomusicce.shader.LyricProgram
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * AE Deep Glow 风格的多级离屏发光通道（OpenGL 3.2 core，GLSL 150）。
 */
class DeepGlow : GlowPass {

    private companion object {
        const val LEVELS = 7
        const val GL_RGBA16F = 0x881A
    }

    private var progDown = 0
    private var progUp = 0
    private var progComp = 0
    private var failed = false

    private var width = 0
    private var height = 0
    private var maskTex = 0
    private var maskFbo = 0
    private val maskDepth = LyricDepth()
    private var clipHalo = false
    private val levelTex = IntArray(LEVELS)
    private val levelFbo = IntArray(LEVELS)
    private val levelW = IntArray(LEVELS)
    private val levelH = IntArray(LEVELS)

    private var savedFbo = 0
    private var savedReadFbo = 0
    private val savedViewport = BufferUtils.createIntBuffer(16)
    private val savedClear = BufferUtils.createFloatBuffer(16)
    private var active = false

    override val available: Boolean get() = !failed

    override fun disable(reason: Throwable) {
        if (!failed) DangoLogger.warn("DeepGlow disabled after error: {}", reason.toString())
        failed = true
        abort()
    }

    private fun ensurePrograms(): Boolean {
        if (failed) return false
        if (progComp != 0) return true
        return try {
            progDown = LyricProgram.DOWN.link()
            progUp = LyricProgram.UP.link()
            progComp = LyricProgram.GLOW.link()
            true
        } catch (e: Throwable) {
            DangoLogger.warn("DeepGlow disabled: {}", e.toString())
            failed = true
            false
        }
    }

    private fun newTexture(w: Int, h: Int, hdr: Boolean): Int {
        val id = Gl.genTexture()
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
        val internal = if (hdr) GL_RGBA16F else GL11.GL_RGBA8
        Gl.withDefaultUnpack {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, null as ByteBuffer?)
        }
        return id
    }

    private fun newFbo(tex: Int): Int {
        val prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        val prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
        val fbo = GL30.glGenFramebuffers()
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo)
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0)
        val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
        restoreFramebuffers(prevDraw, prevRead)
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            GL30.glDeleteFramebuffers(fbo)
            error("DeepGlow framebuffer incomplete: 0x${status.toString(16)}")
        }
        return fbo
    }

    private fun restoreFramebuffers(draw: Int, read: Int) {
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read)
    }

    private fun release() {
        maskDepth.release()
        if (maskTex != 0) Gl.deleteTexture(maskTex)
        if (maskFbo != 0) GL30.glDeleteFramebuffers(maskFbo)
        for (i in 0 until LEVELS) {
            if (levelTex[i] != 0) Gl.deleteTexture(levelTex[i])
            if (levelFbo[i] != 0) GL30.glDeleteFramebuffers(levelFbo[i])
            levelTex[i] = 0
            levelFbo[i] = 0
        }
        maskTex = 0
        maskFbo = 0
        width = 0
        height = 0
    }

    private fun ensureTargets(w: Int, h: Int) {
        if (w == width && h == height && maskFbo != 0) return
        release()
        try {
            width = w
            height = h
            maskTex = newTexture(w, h, false)
            maskFbo = newFbo(maskTex)
            var lw = w
            var lh = h
            for (i in 0 until LEVELS) {
                lw = max(1, (lw + 1) / 2)
                lh = max(1, (lh + 1) / 2)
                levelW[i] = lw
                levelH[i] = lh
                levelTex[i] = newTexture(lw, lh, true)
                levelFbo[i] = newFbo(levelTex[i])
            }
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    override fun begin(): Boolean {
        clipHalo = false
        Imm.flush()
        Gl.forget()
        if (!ensurePrograms()) return false
        savedFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        savedReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
        savedViewport.clear()
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, savedViewport)
        // Scale the mask to the actual world render target, including shader-pack render scales.
        val w = savedViewport[2]
        val h = savedViewport[3]
        if (w <= 0 || h <= 0) return false

        val prevTex = Gl.currentTexture()
        ensureTargets(w, h)
        Gl.bindTexture(prevTex)

        McCompat.bindFramebuffer(GL30.GL_FRAMEBUFFER, maskFbo)
        Gl.viewport(0, 0, w, h)
        Gl.scissor(false)
        Gl.colorMask(true, true, true, true)
        savedClear.clear()
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, savedClear)
        GL11.glClearColor(0f, 0f, 0f, 0f)
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
        GL11.glClearColor(savedClear.get(0), savedClear.get(1), savedClear.get(2), savedClear.get(3))
        active = true
        return true
    }

    override fun beginDepthTested(clipHalo: Boolean): Boolean {
        if (!begin()) return false
        if (!maskDepth.copyFrom(savedFbo, savedViewport, width, height)) {
            abort()
            return false
        }
        this.clipHalo = clipHalo
        return true
    }

    override fun end(r: Float, g: Float, b: Float, exposure: Float, spread: Float) {
        if (!active) return
        Perf.begin("glow")
        try {
            endNow(r, g, b, exposure, spread)
        } finally {
            Perf.end("glow")
        }
    }

    private fun endNow(r: Float, g: Float, b: Float, exposure: Float, spread: Float) {
        Imm.flush()
        active = false

        restoreFramebuffers(savedFbo, savedReadFbo)
        Gl.viewport(savedViewport.get(0), savedViewport.get(1), savedViewport.get(2), savedViewport.get(3))
        val state = GlState()
        try {
            Gl.depthTest(false)
            Gl.depthMask(false)
            Gl.cull(false)
            Gl.scissor(false)
            Gl.colorMask(true, true, true, true)
            GL20.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD)
            Gl.activeTexture(GL13.GL_TEXTURE0)

            Gl.blend(false)
            GL20.glUseProgram(progDown)
            GL20.glUniform1i(GL20.glGetUniformLocation(progDown, "tex"), 0)
            val texelDown = GL20.glGetUniformLocation(progDown, "texel")
            var srcTex = maskTex
            var srcW = width
            var srcH = height
            for (i in 0 until LEVELS) {
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, levelFbo[i])
                Gl.viewport(0, 0, levelW[i], levelH[i])
                Gl.bindTexture(srcTex)
                GL20.glUniform2f(texelDown, 1f / srcW, 1f / srcH)
                if (i == 0) maskDepth.downsample(progDown, clipHalo, ::quad) else quad()
                srcTex = levelTex[i]
                srcW = levelW[i]
                srcH = levelH[i]
            }

            Gl.blend(true)
            Gl.blendFunc(GL11.GL_ONE, GL11.GL_ONE)
            GL20.glUseProgram(progUp)
            GL20.glUniform1i(GL20.glGetUniformLocation(progUp, "tex"), 0)
            val texelUp = GL20.glGetUniformLocation(progUp, "texel")
            GL20.glUniform1f(GL20.glGetUniformLocation(progUp, "intensity"), 0.55f + spread.coerceIn(0f, 1f) * 0.6f)
            for (i in LEVELS - 2 downTo 0) {
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, levelFbo[i])
                Gl.viewport(0, 0, levelW[i], levelH[i])
                Gl.bindTexture(levelTex[i + 1])
                GL20.glUniform2f(texelUp, 1f / levelW[i + 1], 1f / levelH[i + 1])
                quad()
            }

            McCompat.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, savedFbo)
            Gl.viewport(savedViewport.get(0), savedViewport.get(1), savedViewport.get(2), savedViewport.get(3))
            GL20.glUseProgram(progComp)
            GL20.glUniform1i(GL20.glGetUniformLocation(progComp, "clipHalo"), if (clipHalo) 1 else 0)
            if (clipHalo) Gl.depthTest(true)
            GL20.glUniform1f(GL20.glGetUniformLocation(progComp, "preserveCoverage"), 1f)
            GL20.glUniform1i(GL20.glGetUniformLocation(progComp, "tex"), 0)
            GL20.glUniform3f(GL20.glGetUniformLocation(progComp, "tint"), r, g, b)
            GL20.glUniform1f(GL20.glGetUniformLocation(progComp, "exposure"), exposure)
            Gl.blendFunc(GL11.GL_ONE, GL11.GL_ONE)
            Gl.bindTexture(levelTex[0])
            quad()
        } finally {
            state.restore()
        }
    }

    fun abort() {
        Imm.flush()
        Gl.forget()
        if (!active) return
        active = false
        restoreFramebuffers(savedFbo, savedReadFbo)
        Gl.viewport(savedViewport.get(0), savedViewport.get(1), savedViewport.get(2), savedViewport.get(3))
    }

    private fun quad() {
        Imm.begin()
        Imm.tex(0f, 0f); Imm.vertex(-1f, -1f)
        Imm.tex(1f, 0f); Imm.vertex(1f, -1f)
        Imm.tex(1f, 1f); Imm.vertex(1f, 1f)
        Imm.tex(0f, 1f); Imm.vertex(-1f, 1f)
        Imm.end()
    }
}
