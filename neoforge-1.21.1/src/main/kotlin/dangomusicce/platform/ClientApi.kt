package dangomusicce.platform

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexSorting
import java.lang.reflect.Modifier
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.PanoramaRenderer
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.SoundType
import org.joml.Matrix4f
import org.joml.Matrix4fc
import org.lwjgl.glfw.GLFW

typealias ScreenGraphics = net.minecraft.client.gui.GuiGraphics
internal typealias GameMatrix = org.joml.Matrix4f
internal typealias GameNormal = org.joml.Matrix3f
internal typealias KeyModifier = net.neoforged.neoforge.client.settings.KeyModifier
internal typealias KeyConflictContext = net.neoforged.neoforge.client.settings.KeyConflictContext

internal open class ClientApi {
    fun literal(text: String) = Component.literal(text)
    fun imeInput(font: Font) = EditBox(font, 1, 1, Component.empty())
    fun activeKeyModifier() = KeyModifier.getActiveModifiers().firstNotNullOfOrNull {
        McCompat.supportedKeyModifier(it.name)
    }
    fun setKeyRepeat(enabled: Boolean) = Unit // GLFW repeats are always delivered on this version.
    fun fps(mc: Minecraft) = mc.fps
    fun fov(mc: Minecraft) = mc.options.fov().get().toFloat()
    fun sensitivity(mc: Minecraft) = mc.options.sensitivity().get()
    fun invertY(mc: Minecraft) = mc.options.invertYMouse().get()
    fun sameLevel(entity: Entity, mc: Minecraft) = entity.level() === mc.level
    fun frameTime(mc: Minecraft) = mc.timer.getGameTimeDeltaPartialTick(false)
    fun clipSource(mc: Minecraft) = net.minecraft.world.phys.shapes.CollisionContext.empty()
    fun extraAbsorption(sound: SoundType) = when (sound) {
        SoundType.BAMBOO_WOOD, SoundType.CHERRY_WOOD, SoundType.NETHER_WOOD -> 0.12f
        SoundType.MUD -> 0.3f
        else -> 0.1f
    }

    fun restore(pose: PoseStack.Pose, matrix: GameMatrix, normal: GameNormal) {
        pose.pose().set(matrix)
        pose.normal().set(normal)
    }

    fun badge(graphics: ScreenGraphics, font: Font, text: String) {
        graphics.fill(4, 4, font.width(text) + 12, 19, 0x80000000.toInt())
        graphics.drawString(font, text, 8, 7, -1, true)
    }

    fun resetBuffers() = BufferUploader.invalidate()
    fun flushGraphics(graphics: Any) = (graphics as GuiGraphics).flush()

    private val panoramaField by lazy {
        runCatching {
            Screen::class.java.declaredFields.firstOrNull {
                it.type == PanoramaRenderer::class.java && Modifier.isStatic(it.modifiers)
            }?.apply { isAccessible = true }
        }.getOrNull()
    }

    fun renderMenuBackdrop(parent: Screen?): Boolean {
        val mc = Minecraft.getInstance()
        if (mc.level != null || parent !is TitleScreen) return false
        val panorama = panoramaField?.get(null) as? PanoramaRenderer ?: return false
        val state = GlState()
        try {
            mc.mainRenderTarget.bindWrite(true)
            Gl.viewport(0, 0, mc.window.width, mc.window.height)
            Gl.scissor(false)
            Gl.colorMask(true, true, true, true)
            Gl.depthTest(false)
            BufferUploader.invalidate()
            val graphics = GuiGraphics(mc, mc.renderBuffers().bufferSource())
            panorama.render(graphics, mc.window.guiScaledWidth, mc.window.guiScaledHeight, 1f, mc.timer.realtimeDeltaTicks)
            graphics.flush()
        } finally {
            state.restore()
            BufferUploader.invalidate()
        }
        return true
    }

    fun pushIdentityModelView() {
        val mv = RenderSystem.getModelViewStack()
        mv.pushMatrix()
        mv.identity()
        RenderSystem.applyModelViewMatrix()
    }

    fun popModelView() {
        RenderSystem.getModelViewStack().popMatrix()
        RenderSystem.applyModelViewMatrix()
    }

    fun projection(): Matrix4f = RenderSystem.getProjectionMatrix()

    fun pushScreenProjection(m: Matrix4f) {
        RenderSystem.backupProjectionMatrix()
        RenderSystem.setProjectionMatrix(m, VertexSorting.ORTHOGRAPHIC_Z)
    }

    fun popScreenProjection() {
        RenderSystem.restoreProjectionMatrix()
    }

    fun modelView(): Matrix4fc = RenderSystem.getModelViewMatrix()

    fun drawText(text: String, x: Float, y: Float, argb: Int, pose: Matrix4f) {
        val mc = Minecraft.getInstance()
        val buffers = mc.renderBuffers().bufferSource()
        mc.font.drawInBatch(
            text, x, y, argb, false, pose, buffers,
            Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT,
        )
        BufferUploader.invalidate()
        buffers.endBatch()
    }

    fun drawTexts(items: List<VanillaText>) {
        val mc = Minecraft.getInstance()
        val buffers = mc.renderBuffers().bufferSource()
        for (t in items) {
            mc.font.drawInBatch(
                t.text, t.x, t.y, t.argb, false, t.pose, buffers,
                Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT,
            )
        }
        BufferUploader.invalidate()
        buffers.endBatch()
    }
}

abstract class VersionScreen(title: Component) : Screen(title) {
    abstract fun onWheel(x: Double, y: Double, delta: Double): Boolean
    override fun renderBackground(graphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {}
    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double) =
        onWheel(mouseX, mouseY, scrollY)
}
