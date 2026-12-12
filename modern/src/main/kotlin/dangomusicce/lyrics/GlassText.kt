package dangomusicce.lyrics

import dangomusicce.DangoLogger
import dangomusicce.gfx.GlassTextPass
import dangomusicce.gfx.GlassTextStyle
import dangomusicce.gfx.GlassTextView
import dangomusicce.platform.Fixed
import dangomusicce.platform.Gl
import dangomusicce.platform.GlState
import dangomusicce.platform.Imm
import dangomusicce.platform.McCompat
import dangomusicce.platform.ModernGfx
import dangomusicce.platform.ModernText
import dangomusicce.platform.VanillaTextBatch
import dangomusicce.shader.LyricProgram
import dangomusicce.ui.glass.GlassBackdrop
import net.minecraft.client.Minecraft
import org.joml.Matrix4f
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
 * 驾驶舱玻璃字（OpenGL 3.2 core，GLSL 150）：支持透视倾斜、折射、内部发光、光晕及近似色自动反色。
 */
class GlassText : GlassTextPass {

    private companion object {
        const val LEVELS = 6
        const val GL_RGBA16F = 0x881A
    }

    private var progDown = 0
    private var progCopy = 0
    private var progUp = 0
    private var progComp = 0
    private var failed = false

    private val backdrop by lazy { GlassBackdrop() }

    private var width = 0
    private var height = 0
    private var maskTex = 0
    private var maskFbo = 0
    private val downTex = IntArray(LEVELS)
    private val downFbo = IntArray(LEVELS)
    private val upTex = IntArray(LEVELS - 1)
    private val upFbo = IntArray(LEVELS - 1)
    private val levelW = IntArray(LEVELS)
    private val levelH = IntArray(LEVELS)

    private val uniforms = HashMap<String, Int>()

    private var savedFbo = 0
    private var savedReadFbo = 0
    private val savedViewport = BufferUtils.createIntBuffer(16)
    private val savedClear = BufferUtils.createFloatBuffer(16)
    private var state: GlState? = null
    private val savedPose = Matrix4f()
    private val savedColor = FloatArray(4)
    private var savedReapply: () -> Unit = {}
    private var savedBatch = false
    private var projected = false
    private var premultiplied = false

    /** 0 = 没在画，1 = 画进遮罩，2 = 直接画到屏幕回退 */
    private var mode = 0

    private fun usable(): Boolean {
        if (failed) return false
        if (progComp != 0) return true
        return try {
            progDown = LyricProgram.DOWN.link()
            progCopy = LyricProgram.COPY.link()
            progUp = LyricProgram.UP.link()
            progComp = LyricProgram.GLASS.link()
            true
        } catch (e: Throwable) {
            DangoLogger.warn("Glass text disabled: {}", e.toString())
            failed = true
            false
        }
    }

    private fun disable(reason: Throwable) {
        if (!failed) DangoLogger.warn("Glass text disabled after error: {}", reason.toString())
        failed = true
    }

    private fun newTexture(w: Int, h: Int, hdr: Boolean): Int {
        val id = Gl.genTexture()
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
        Gl.withDefaultUnpack {
            GL11.glTexImage2D(
                GL11.GL_TEXTURE_2D,
                0,
                if (hdr) GL_RGBA16F else GL11.GL_RGBA8,
                w,
                h,
                0,
                GL11.GL_RGBA,
                GL11.GL_UNSIGNED_BYTE,
                null as ByteBuffer?,
            )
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
            error("GlassText framebuffer incomplete: 0x${status.toString(16)}")
        }
        return fbo
    }

    private fun restoreFramebuffers(draw: Int, read: Int) {
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read)
    }

    private fun release() {
        if (maskTex != 0) Gl.deleteTexture(maskTex)
        if (maskFbo != 0) GL30.glDeleteFramebuffers(maskFbo)
        maskTex = 0
        maskFbo = 0
        for (i in 0 until LEVELS) {
            if (downTex[i] != 0) Gl.deleteTexture(downTex[i])
            if (downFbo[i] != 0) GL30.glDeleteFramebuffers(downFbo[i])
            downTex[i] = 0
            downFbo[i] = 0
        }
        for (i in 0 until LEVELS - 1) {
            if (upTex[i] != 0) Gl.deleteTexture(upTex[i])
            if (upFbo[i] != 0) GL30.glDeleteFramebuffers(upFbo[i])
            upTex[i] = 0
            upFbo[i] = 0
        }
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
                lw = max(1, lw / 2)
                lh = max(1, lh / 2)
                levelW[i] = lw
                levelH[i] = lh
                downTex[i] = newTexture(lw, lh, true)
                downFbo[i] = newFbo(downTex[i])
                if (i < LEVELS - 1) {
                    upTex[i] = newTexture(lw, lh, true)
                    upFbo[i] = newFbo(upTex[i])
                }
            }
        } catch (t: Throwable) {
            release()
            width = 0
            height = 0
            throw t
        }
    }

    override fun begin(view: GlassTextView): Boolean {
        if (mode != 0) return false
        val window = Minecraft.getInstance().window
        val w = window.width
        val h = window.height
        if (w <= 0 || h <= 0) return false
        Imm.flush()
        Gl.forget()
        state = GlState()
        savedPose.set(Fixed.pose)
        Fixed.color.copyInto(savedColor)
        savedReapply = ModernText.reapply
        savedBatch = VanillaTextBatch.enabled
        savedFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        savedReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
        savedViewport.clear()
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, savedViewport)
        premultiplied = Gl.premultipliedTarget
        mode = 2
        if (usable()) {
            try {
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
                mode = 1
            } catch (t: Throwable) {
                disable(t)
                restoreFramebuffers(savedFbo, savedReadFbo)
                restoreViewport()
            }
        }

        val d = h * GlassTextView.FOCAL
        val near = d * 0.25f
        val sx = w / 2f * near / d
        val sy = h / 2f * near / d
        McCompat.pushScreenProjection(Matrix4f().frustum(-sx, sx, -sy, sy, near, d * 4f))
        McCompat.pushIdentityModelView()
        projected = true
        Fixed.reset(
            Matrix4f()
                .translation(0f, 0f, -d)
                .scale(1f, -1f, 1f)
                .translate(-w / 2f, -h / 2f, 0f)
                .translate(view.pivotX, view.pivotY, 0f)
                .rotateY(Math.toRadians(view.yaw.toDouble()).toFloat())
                .rotateX(Math.toRadians(view.pitch.toDouble()).toFloat())
                .translate(-view.pivotX, -view.pivotY, 0f),
        )
        VanillaTextBatch.enabled = false
        ModernText.reapply = { ModernGfx.textState() }
        ModernGfx.textState()
        return true
    }

    override fun bar(x: Float, y: Float, w: Float, h: Float, r: Float, g: Float, b: Float, alphaTop: Float, alphaBottom: Float) {
        if (mode == 0 || w <= 0f || h <= 0f) return
        val steps = 16
        val cr = r.coerceIn(0f, 1f)
        val cg = g.coerceIn(0f, 1f)
        val cb = b.coerceIn(0f, 1f)
        for (i in 0 until steps) {
            val t0 = i / steps.toFloat()
            val t1 = (i + 1) / steps.toFloat()
            val a = (alphaTop + (alphaBottom - alphaTop) * (t0 + t1) / 2f).coerceIn(0f, 1f)
            if (a <= 0.002f) continue
            Fixed.color(cr, cg, cb, a)
            Imm.begin(textured = false)
            Imm.vertex(x, y + h * t0)
            Imm.vertex(x + w, y + h * t0)
            Imm.vertex(x + w, y + h * t1)
            Imm.vertex(x, y + h * t1)
            Imm.endFixed()
        }
    }

    override fun end(style: GlassTextStyle) {
        val m = mode
        if (m == 0) return
        mode = 0
        try {
            try {
                Imm.flush()
            } finally {
                if (projected) {
                    projected = false
                    McCompat.popModelView()
                    McCompat.popScreenProjection()
                }
            }
            Fixed.reset(savedPose)
            Fixed.color(savedColor[0], savedColor[1], savedColor[2], savedColor[3])
            if (m == 1) composite(style)
        } catch (t: Throwable) {
            disable(t)
        } finally {
            Imm.flush()
            ModernText.reapply = savedReapply
            VanillaTextBatch.enabled = savedBatch
            if (m == 1) restoreFramebuffers(savedFbo, savedReadFbo)
            restoreViewport()
            state?.restore()
            state = null
            Gl.forget()
        }
    }

    private fun restoreViewport() {
        Gl.viewport(savedViewport.get(0), savedViewport.get(1), savedViewport.get(2), savedViewport.get(3))
    }

    private fun composite(s: GlassTextStyle) {
        val solid = s.solid
        val needBackdrop = !solid || s.contrast
        if (needBackdrop) {
            restoreFramebuffers(savedFbo, savedReadFbo)
            restoreViewport()
            backdrop.capture(frost = false)
        }

        val savedUnits = IntArray(6)
        for (i in 1 until savedUnits.size) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i)
            savedUnits[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
        Gl.forget()
        Gl.activeTexture(GL13.GL_TEXTURE0)
        try {
            Gl.depthTest(false)
            Gl.depthMask(false)
            Gl.cull(false)
            Gl.scissor(false)
            Gl.colorMask(true, true, true, true)
            GL20.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD)
            Gl.blend(false)
            GL20.glUseProgram(progDown)
            GL20.glUniform1i(loc(progDown, "tex"), 0)
            var srcTex = maskTex
            var srcW = width
            var srcH = height
            for (i in 0 until LEVELS) {
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, downFbo[i])
                Gl.viewport(0, 0, levelW[i], levelH[i])
                Gl.bindTexture(srcTex)
                GL20.glUniform2f(loc(progDown, "texel"), 1f / srcW, 1f / srcH)
                quad()
                srcTex = downTex[i]
                srcW = levelW[i]
                srcH = levelH[i]
            }

            for (i in LEVELS - 2 downTo 0) {
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, upFbo[i])
                Gl.viewport(0, 0, levelW[i], levelH[i])
                Gl.blend(false)
                GL20.glUseProgram(progCopy)
                GL20.glUniform1i(loc(progCopy, "u_Texture"), 0)
                Gl.bindTexture(downTex[i])
                quad()

                val fromTex = if (i == LEVELS - 2) downTex[LEVELS - 1] else upTex[i + 1]
                Gl.blend(true)
                Gl.blendFunc(GL11.GL_ONE, GL11.GL_ONE)
                GL20.glUseProgram(progUp)
                GL20.glUniform1i(loc(progUp, "tex"), 0)
                GL20.glUniform2f(loc(progUp, "texel"), 1f / levelW[i + 1], 1f / levelH[i + 1])
                GL20.glUniform1f(loc(progUp, "intensity"), 0.8f)
                Gl.bindTexture(fromTex)
                quad()
            }

            restoreFramebuffers(savedFbo, savedReadFbo)
            restoreViewport()
            val p = progComp
            GL20.glUseProgram(p)
            fun u(name: String) = loc(p, name)
            GL20.glUniform1i(u("mask"), 0)
            GL20.glUniform1i(u("d0"), 1)
            GL20.glUniform1i(u("d1"), 2)
            GL20.glUniform1i(u("halo"), 3)
            GL20.glUniform1i(u("sharp"), 4)
            GL20.glUniform1i(u("soft"), 5)
            GL20.glUniform2f(u("screen"), width.toFloat(), height.toFloat())
            GL20.glUniform2f(u("t0"), 1f / levelW[0], 1f / levelH[0])
            GL20.glUniform2f(u("t1"), 1f / levelW[1], 1f / levelH[1])
            GL20.glUniform1f(u("tintText"), s.tintText.coerceIn(0f, 1f))
            GL20.glUniform1f(u("brightness"), s.brightness.coerceIn(0f, 2f))
            GL20.glUniform1f(u("opacity"), s.opacity.coerceIn(0f, 1f))
            GL20.glUniform1f(u("refraction"), s.refraction.coerceAtLeast(0f))
            GL20.glUniform1f(u("emission"), s.emission.coerceAtLeast(0f))
            GL20.glUniform1f(u("haloAmt"), s.halo.coerceAtLeast(0f))
            GL20.glUniform1f(u("frost"), s.frost.coerceIn(0f, 1f))
            GL20.glUniform1f(u("solid"), if (solid) 1f else 0f)
            GL20.glUniform1f(u("contrast"), if (s.contrast && needBackdrop) 1f else 0f)
            GL20.glUniform1f(u("premul"), if (premultiplied) 1f else 0f)
            bindUnit(1, downTex[0])
            bindUnit(2, downTex[1])
            bindUnit(3, upTex[0])
            bindUnit(4, if (solid) maskTex else backdrop.sharpTexture)
            bindUnit(5, if (needBackdrop) backdrop.softTexture else maskTex)
            bindUnit(0, maskTex)
            Gl.forget()
            Gl.depthTest(false)
            Gl.depthMask(false)
            Gl.cull(false)
            Gl.scissor(false)
            Gl.colorMask(true, true, true, true)
            GL20.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD)
            Gl.blend(true)
            if (premultiplied) Gl.blendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA)
            else Gl.blendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE)
            quad()
        } finally {
            Imm.flush()
            for (i in 1 until savedUnits.size) bindUnit(i, savedUnits[i])
            Gl.activeTexture(GL13.GL_TEXTURE0)
            Gl.forget()
        }
    }

    private fun loc(program: Int, name: String): Int =
        uniforms.getOrPut("$program:$name") { GL20.glGetUniformLocation(program, name) }

    private fun bindUnit(unit: Int, tex: Int) {
        Gl.activeTexture(GL13.GL_TEXTURE0 + unit)
        Gl.bindTexture(tex)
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
