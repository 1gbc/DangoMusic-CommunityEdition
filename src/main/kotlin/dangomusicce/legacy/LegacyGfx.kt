package dangomusicce.legacy

import dangomusicce.client.LegacyClient.mc
import dangomusicce.gfx.CjkRun
import dangomusicce.gfx.Gfx
import dangomusicce.gfx.ContrastPass
import dangomusicce.gfx.GlassTextPass
import dangomusicce.gfx.GlowPass
import dangomusicce.gfx.GuiCanvas
import dangomusicce.gfx.HudCanvas
import dangomusicce.gfx.TextCanvas
import dangomusicce.gfx.Texture
import dangomusicce.gfx.Textures
import dangomusicce.gfx.WorldLyricCamera
import dangomusicce.gfx.WorldView
import dangomusicce.lyrics.DeepGlow
import dangomusicce.lyrics.ContrastLayer
import dangomusicce.lyrics.GlassText
import dangomusicce.shader.LyricDepth
import dangomusicce.ui.GlassRenderContext
import dangomusicce.utils.render.GlCaps
import dangomusicce.utils.render.GlStateSnapshot

import net.minecraft.client.gui.Gui
import net.minecraft.entity.EntityLivingBase
import net.minecraft.util.AxisAlignedBB
import net.minecraft.client.gui.ScaledResolution
import dangomusicce.legacy.GlStateManager
import net.minecraft.client.renderer.OpenGlHelper
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GLContext
import dangomusicce.client.RenderCameraPose
import dangomusicce.gfx.LyricMatrix
import dangomusicce.lyrics.LyricObstacle
import dangomusicce.lyrics.WallVec3

import kotlin.math.max

/** 1.7.10 的绘图实现：OpenGL 固定管线 + 原版的 FontRenderer / TextureManager */
object LegacyGfx : Gfx {

    override val textures: Textures = LegacyTextures

    override fun newCanvas(): GuiCanvas = GlassRenderContext()

    override fun uiTextWidth(text: String, size: Float, font: String): Float =
        LegacyGl.font(font).getTextWidth(text, size)

    override fun cjkWidth(text: String, size: Float, style: Int): Float = LegacyGl.fontManager.cjk.width(text, size, style)

    override fun cjkPreload(c: Char, style: Int) {
        LegacyGl.fontManager.cjk.glyph(c, style)
    }

    override fun drawCjkRuns(runs: List<CjkRun>, scale: Float) {
        if (runs.isEmpty()) return
        val k = scale
        GL20.glUseProgram(0)
        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPushMatrix()
        GL11.glLoadIdentity()
        GL11.glOrtho(0.0, mc.displayWidth.toDouble(), mc.displayHeight.toDouble(), 0.0, 1000.0, 3000.0)
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
        GL11.glPushMatrix()
        GL11.glLoadIdentity()
        GL11.glTranslatef(0f, 0f, -2000f)
        GL11.glScalef(k, k, 1f)

        // 全部直接设 GL 状态（不走 MC 的状态缓存，缓存可能和实际状态对不上），画完原样恢复
        val caps = GlCaps.save()
        GL13.glActiveTexture(OpenGlHelper.lightmapTexUnit)
        GL11.glDisable(GL11.GL_TEXTURE_2D)                 // 关掉光照贴图那一层，否则字会被压暗
        GL13.glActiveTexture(OpenGlHelper.defaultTexUnit)
        GL11.glEnable(GL11.GL_TEXTURE_2D)
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE)
        GL11.glDisable(GL11.GL_ALPHA_TEST)
        GL11.glDisable(GL11.GL_DEPTH_TEST)
        GL11.glDisable(GL11.GL_LIGHTING)
        GL11.glDisable(GL11.GL_FOG)
        GL11.glDisable(GL11.GL_CULL_FACE)
        GL11.glEnable(GL11.GL_BLEND)
        GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA)
        GL14.glBlendEquation(GL14.GL_FUNC_ADD)

        for (r in runs) {
            val c = r.clip
            if (c != null) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST)
                GL11.glScissor(
                    (c.x * k).toInt(),
                    (mc.displayHeight - c.bottom * k).toInt(),
                    max(0, (c.width * k).toInt()),
                    max(0, (c.height * k).toInt()),
                )
            } else {
                GL11.glDisable(GL11.GL_SCISSOR_TEST)
            }
            GL11.glColor4f(r.r, r.g, r.b, r.a.coerceIn(0f, 1f))
            if (r.centered) LegacyGl.fontManager.cjk.drawCentered(r.s, r.x, r.y, r.size, r.style)
            else LegacyGl.fontManager.cjk.draw(r.s, r.x, r.y, r.size, r.style)
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST)
        GlCaps.restore(caps)
        resetColorAndTexture()
        GL11.glPopMatrix()
        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPopMatrix()
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
    }

    override fun guarded(block: () -> Unit) {
        val snap = GlStateSnapshot()
        GL20.glUseProgram(0)
        try {
            block()
        } finally {
            snap.restore()
        }
    }

    override val text: TextCanvas = LegacyText
    override val world: WorldView = LegacyWorld
    override val glow: GlowPass = DeepGlow()
    override val hud: HudCanvas = LegacyHud
    override val glassText: GlassTextPass = GlassText()
    override val contrast: ContrastPass = ContrastLayer()

    /** 近似色反色画到离屏画布时为 true：文字的 alpha 要叠加而不是覆盖（见 [prepareTextState]） */
    @Volatile internal var accumulateAlpha = false

    /** 直接用 GL 绑过贴图 / 设过颜色之后，同步回 MC 的状态缓存，免得后面 MC 字体画错 */
    internal fun resetColorAndTexture() {
        GL11.glColor4f(1f, 1f, 1f, 1f)
        GlStateManager.color(1f, 1f, 1f, 1f)
        GlStateManager.bindTexture(0)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0)
    }

    /** 画文字前的通用状态（关光照贴图、雾、光照、背面剔除，开混合） */
    internal fun prepareTextState() {
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit)
        GlStateManager.disableTexture2D()
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit)
        GlStateManager.enableTexture2D()
        GlStateManager.disableLighting()
        GlStateManager.disableFog()
        GlStateManager.enableBlend()
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE,
            if (accumulateAlpha) GL11.GL_ONE_MINUS_SRC_ALPHA else GL11.GL_ZERO)
        GlStateManager.disableCull()
    }
}

// ---------------------------------------------------------------- 歌词文字

object LegacyText : TextCanvas {
    override fun push() = GL11.glPushMatrix()
    override fun pop() = GL11.glPopMatrix()
    override fun translate(x: Float, y: Float) = GL11.glTranslatef(x, y, 0f)
    override fun translateZ(z: Float) = GL11.glTranslatef(0f, 0f, z)
    override fun rotate(degrees: Float) = GL11.glRotatef(degrees, 0f, 0f, 1f)
    override fun scale(x: Float, y: Float) = GL11.glScalef(x, y, 1f)

    private val shear = org.lwjgl.BufferUtils.createFloatBuffer(16)

    override fun skewX(t: Float) {
        // 列优先：第二列 (-t, 1, 0, 0) → x' = x - t·y
        shear.clear()
        shear.put(1f).put(0f).put(0f).put(0f)
        shear.put(-t).put(1f).put(0f).put(0f)
        shear.put(0f).put(0f).put(1f).put(0f)
        shear.put(0f).put(0f).put(0f).put(1f)
        shear.flip()
        GL11.glMultMatrix(shear)
    }

    override fun color(r: Float, g: Float, b: Float, a: Float) = GL11.glColor4f(r, g, b, a)

    override fun font(style: Int, font: java.awt.Font?, key: String?) = LegacyGl.fontManager.cjk.setFont(style, font, key)

    override fun smoothText(text: String, x: Float, baseline: Float, size: Float, style: Int) =
        LegacyGl.fontManager.cjk.draw(text, x, baseline, size, style)

    override fun smoothWidth(text: String, size: Float, style: Int): Float = LegacyGl.fontManager.cjk.width(text, size, style)

    override fun beginSmooth() {
        // 平滑字体走固定管线，直接设 GL 状态
        GlStateManager.disableAlpha()
        GL11.glDisable(GL11.GL_ALPHA_TEST)
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE)
    }

    override fun endSmooth() = LegacyGfx.resetColorAndTexture()

    override fun pixelText(text: String, x: Float, y: Float, argb: Int, shadow: Boolean) {
        if (shadow) mc.fontRenderer.drawStringWithShadow(text, x.toInt(), y.toInt(), argb) else mc.fontRenderer.drawString(text, x.toInt(), y.toInt(), argb)
    }

    override fun pixelWidth(text: String): Float = mc.fontRenderer.getStringWidth(text).toFloat()

    override fun pixelCharWidth(c: Char): Float = mc.fontRenderer.getCharWidth(c).toFloat()

    private var screenCaps: GlCaps.Saved? = null

    override fun beginScreen() {
        screenCaps = GlCaps.save()
        GL20.glUseProgram(0)
        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPushMatrix()
        GL11.glLoadIdentity()
        GL11.glOrtho(0.0, mc.displayWidth.toDouble(), mc.displayHeight.toDouble(), 0.0, 1000.0, 3000.0)
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
        GL11.glPushMatrix()
        GL11.glLoadIdentity()
        GL11.glTranslatef(0f, 0f, -2000f)

        GL13.glActiveTexture(OpenGlHelper.lightmapTexUnit)
        GL11.glDisable(GL11.GL_TEXTURE_2D)
        GL13.glActiveTexture(OpenGlHelper.defaultTexUnit)
        GL11.glEnable(GL11.GL_TEXTURE_2D)
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE)
        GL11.glDisable(GL11.GL_ALPHA_TEST)
        GL11.glDisable(GL11.GL_DEPTH_TEST)
        GL11.glDisable(GL11.GL_LIGHTING)
        GL11.glDisable(GL11.GL_FOG)
        GL11.glDisable(GL11.GL_CULL_FACE)
        GL11.glEnable(GL11.GL_BLEND)
        GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA)
        GL14.glBlendEquation(GL14.GL_FUNC_ADD)
    }

    override fun endScreen() {
        screenCaps?.let { GlCaps.restore(it) }
        screenCaps = null
        LegacyGfx.resetColorAndTexture()
        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPopMatrix()
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
        GL11.glPopMatrix()
    }
}

// ---------------------------------------------------------------- 世界里的歌词

object LegacyWorld : WorldView {
    override val cameraX: Double get() = net.minecraft.client.renderer.entity.RenderManager.instance.viewerPosX
    override val cameraY: Double get() = net.minecraft.client.renderer.entity.RenderManager.instance.viewerPosY
    override val cameraZ: Double get() = net.minecraft.client.renderer.entity.RenderManager.instance.viewerPosZ

    override val cameraVelocity: WallVec3
        get() = RenderCameraPose.activeViewEntity(mc)?.let { WallVec3(it.motionX, it.motionY, it.motionZ) }
            ?: WallVec3(0.0, 0.0, 0.0)

    private val viewMatrix = org.lwjgl.BufferUtils.createFloatBuffer(16)
    private val projectionMatrix = org.lwjgl.BufferUtils.createFloatBuffer(16)
    private val lyricTransform = org.lwjgl.BufferUtils.createFloatBuffer(16)

    override fun lyricCamera(): WorldLyricCamera {
        viewMatrix.clear()
        projectionMatrix.clear()
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, viewMatrix)
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projectionMatrix)
        return WorldLyricCamera(LyricMatrix(viewMatrix), LyricMatrix(projectionMatrix))
    }

    override fun lyricObstacles(eye: WallVec3, radius: Double): List<LyricObstacle> {
        val level = mc.theWorld ?: return emptyList()
        val area = AxisAlignedBB.getBoundingBox(eye.x - radius, eye.y - radius, eye.z - radius,
            eye.x + radius, eye.y + radius, eye.z + radius)
        return level.getEntitiesWithinAABB(EntityLivingBase::class.java, area).mapNotNull { actor ->
            if (actor !is EntityLivingBase || actor.isInvisible || !actor.isEntityAlive ||
                (actor === mc.renderViewEntity && mc.gameSettings.thirdPersonView == 0)) return@mapNotNull null
            val box = actor.boundingBox ?: return@mapNotNull null
            LyricObstacle(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
        }
    }

    override fun cameraAngles(): dangomusicce.gfx.ViewAngles {
        // 在任何歌词变换和发光绘制之前只读一次，保留睡觉时原版附加的镜头旋转。
        viewMatrix.clear()
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, viewMatrix)
        return dangomusicce.gfx.ViewAngles.fromViewBack(
            viewMatrix.get(2).toDouble(), viewMatrix.get(6).toDouble(), viewMatrix.get(10).toDouble(),
            viewMatrix.get(0).toDouble(), viewMatrix.get(8).toDouble(),
        ) ?: dangomusicce.gfx.ViewAngles(net.minecraft.client.renderer.entity.RenderManager.instance.playerViewY, net.minecraft.client.renderer.entity.RenderManager.instance.playerViewX)
    }

    override fun begin() {
        LegacyGfx.prepareTextState()
        GlStateManager.disableDepth()
        GlStateManager.depthMask(false)
    }

    override fun beginDepthTested(recordGlowDepth: Boolean): Boolean {
        val hasDepth = if (GLContext.getCapabilities().OpenGL30) LyricDepth.hasDepth(recordGlowDepth)
            else !recordGlowDepth && GL11.glGetInteger(GL11.GL_DEPTH_BITS) > 0
        if (!hasDepth) return false
        LegacyGfx.prepareTextState()
        GlStateManager.enableDepth()
        GL11.glDepthFunc(GL11.GL_LEQUAL)
        GlStateManager.depthMask(recordGlowDepth)
        GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL)
        GL11.glPolygonOffset(-1f, -2f)
        return true
    }

    override fun push(rx: Double, ry: Double, rz: Double, yaw: Float, pitch: Float, scale: Float) {
        GL11.glPushMatrix()
        GL11.glTranslated(rx, ry, rz)
        GL11.glRotatef(-yaw, 0f, 1f, 0f)
        GL11.glRotatef(pitch, 1f, 0f, 0f)
        GL11.glScalef(-scale, -scale, scale)
    }

    override fun push(transform: LyricMatrix) {
        lyricTransform.clear()
        transform.store(lyricTransform)
        lyricTransform.flip()
        GL11.glPushMatrix()
        GL11.glMultMatrix(lyricTransform)
    }

    override fun pop() = GL11.glPopMatrix()

    override fun resync() {
        // 发光是直接用 GL 画的，同步一下 MC 的状态缓存，免得后面 MC 字体画错
        GlStateManager.bindTexture(0)
        GlStateManager.color(1f, 1f, 1f, 1f)
        GlStateManager.depthMask(false)
        LegacyGfx.prepareTextState()
    }

    override fun drawRing(
        rx: Double, ry: Double, rz: Double,
        innerRadius: Float, outerRadius: Float,
        r: Float, g: Float, b: Float, a: Float,
        segments: Int,
    ) {
        if (a <= 0.005f || outerRadius <= innerRadius || segments < 8) return
        val midRadius = (innerRadius + outerRadius) * 0.5f
        GlStateManager.disableTexture2D()
        val prevShade = GL11.glGetInteger(GL11.GL_SHADE_MODEL)
        GL11.glShadeModel(GL11.GL_SMOOTH)
        fun emitBand(r0: Float, a0: Float, r1: Float, a1: Float) {
            GL11.glBegin(GL11.GL_TRIANGLE_STRIP)
            for (i in 0..segments) {
                val angle = (i.toDouble() / segments) * (Math.PI * 2.0)
                val cx = kotlin.math.cos(angle).toDouble()
                val sz = kotlin.math.sin(angle).toDouble()
                GL11.glColor4f(r, g, b, a0)
                GL11.glVertex3d(rx + cx * r0, ry, rz + sz * r0)
                GL11.glColor4f(r, g, b, a1)
                GL11.glVertex3d(rx + cx * r1, ry, rz + sz * r1)
            }
            GL11.glEnd()
        }
        emitBand(innerRadius, 0f, midRadius, a)
        emitBand(midRadius, a, outerRadius, 0f)
        GL11.glShadeModel(prevShade)
        GL11.glColor4f(1f, 1f, 1f, 1f)
        GlStateManager.color(1f, 1f, 1f, 1f)
        GlStateManager.enableTexture2D()
    }
}

// ---------------------------------------------------------------- 左上角 HUD

object LegacyHud : HudCanvas {
    override fun begin() {
        val sr = ScaledResolution(mc, mc.displayWidth, mc.displayHeight)
        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPushMatrix()
        GL11.glLoadIdentity()
        GL11.glOrtho(0.0, sr.scaledWidth_double, sr.scaledHeight_double, 0.0, 1000.0, 3000.0)
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
        GL11.glPushMatrix()
        GL11.glLoadIdentity()
        GL11.glTranslatef(0f, 0f, -2000f)
        LegacyGfx.prepareTextState()
        GlStateManager.disableDepth()
    }

    override fun end() {
        GL11.glMatrixMode(GL11.GL_PROJECTION)
        GL11.glPopMatrix()
        GL11.glMatrixMode(GL11.GL_MODELVIEW)
        GL11.glPopMatrix()
    }

    override fun rect(x1: Int, y1: Int, x2: Int, y2: Int, argb: Int) = Gui.drawRect(x1, y1, x2, y2, argb)

    override fun texture(texture: Texture, x: Int, y: Int, width: Int, height: Int, alpha: Float) {
        GlStateManager.enableTexture2D()
        GlStateManager.enableBlend()
        mc.textureManager.bindTexture((texture as LegacyTexture).location)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GlStateManager.color(1f, 1f, 1f, alpha)
        Gui.func_146110_a(x, y, 0f, 0f, width, height, width.toFloat(), height.toFloat())
        GlStateManager.color(1f, 1f, 1f, 1f)
    }

    override fun text(text: String, x: Float, y: Float, argb: Int, shadow: Boolean) {
        // Gui.drawRect 画完会关掉混合，文字前重新打开
        GlStateManager.enableTexture2D()
        GlStateManager.enableBlend()
        if (shadow) mc.fontRenderer.drawStringWithShadow(text, x.toInt(), y.toInt(), argb) else mc.fontRenderer.drawString(text, x.toInt(), y.toInt(), argb)
    }
}
