package dangomusicce.platform

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.PanoramaRenderer
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextComponent
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.SoundType
import org.joml.Matrix4f
import org.joml.Matrix4fc

typealias ScreenGraphics = com.mojang.blaze3d.vertex.PoseStack
internal typealias GameMatrix = com.mojang.math.Matrix4f
internal typealias GameNormal = com.mojang.math.Matrix3f
internal typealias KeyModifier = net.minecraftforge.client.settings.KeyModifier
internal typealias KeyConflictContext = net.minecraftforge.client.settings.KeyConflictContext

internal open class ClientApi {
    fun literal(text: String) = TextComponent(text)
    fun imeInput(font: Font) = EditBox(font, 0, 0, 1, 1, literal(""))
    fun activeKeyModifier() = McCompat.supportedKeyModifier(KeyModifier.getActiveModifier().name)
    fun setKeyRepeat(enabled: Boolean) = Minecraft.getInstance().keyboardHandler.setSendRepeatsToGui(enabled)
    fun fps(mc: Minecraft) = mc.fpsString.substringBefore(' ').toIntOrNull() ?: 0
    fun fov(mc: Minecraft) = mc.options.fov.toFloat()
    fun sensitivity(mc: Minecraft) = mc.options.sensitivity
    fun invertY(mc: Minecraft) = mc.options.invertYMouse
    fun sameLevel(entity: Entity, mc: Minecraft) = entity.level === mc.level
    fun frameTime(mc: Minecraft) = mc.frameTime
    fun clipSource(mc: Minecraft) = mc.player
    fun extraAbsorption(sound: SoundType) = 0.1f

    fun restore(pose: PoseStack.Pose, matrix: GameMatrix, normal: GameNormal) {
        pose.pose().load(matrix)
        pose.normal().load(normal)
    }

    fun badge(graphics: ScreenGraphics, font: Font, text: String) {
        net.minecraft.client.gui.GuiComponent.fill(graphics, 4, 4, font.width(text) + 12, 19, 0x80000000.toInt())
        font.drawShadow(graphics, text, 8f, 7f, -1)
    }

    fun resetBuffers() = BufferUploader.reset()
    fun flushGraphics(graphics: Any) = Minecraft.getInstance().renderBuffers().bufferSource().endBatch()

    private val panoramaField by lazy {
        runCatching {
            TitleScreen::class.java.declaredFields.firstOrNull {
                it.type == PanoramaRenderer::class.java
            }?.apply { isAccessible = true }
        }.getOrNull()
    }

    fun renderMenuBackdrop(parent: Screen?): Boolean {
        val mc = Minecraft.getInstance()
        if (mc.level != null || parent !is TitleScreen) return false
        val panorama = panoramaField?.get(parent) as? PanoramaRenderer ?: return false
        val state = GlState()
        try {
            mc.mainRenderTarget.bindWrite(true)
            Gl.viewport(0, 0, mc.window.width, mc.window.height)
            Gl.scissor(false)
            Gl.colorMask(true, true, true, true)
            Gl.depthTest(false)
            BufferUploader.reset()
            panorama.render(mc.frameTime, 1f)
        } finally {
            state.restore()
            BufferUploader.reset()
        }
        return true
    }

    fun pushIdentityModelView() {
        val mv = RenderSystem.getModelViewStack()
        mv.pushPose()
        mv.setIdentity()
        RenderSystem.applyModelViewMatrix()
    }

    fun popModelView() {
        RenderSystem.getModelViewStack().popPose()
        RenderSystem.applyModelViewMatrix()
    }

    fun projection(): Matrix4f = MatrixCompat.fromGame(RenderSystem.getProjectionMatrix())

    fun pushScreenProjection(m: Matrix4f) {
        RenderSystem.backupProjectionMatrix()
        RenderSystem.setProjectionMatrix(MatrixCompat.toGame(m))
    }

    fun popScreenProjection() {
        RenderSystem.restoreProjectionMatrix()
    }

    fun modelView(): Matrix4fc = MatrixCompat.fromGame(RenderSystem.getModelViewMatrix())

    fun drawText(text: String, x: Float, y: Float, argb: Int, pose: Matrix4f) {
        val mc = Minecraft.getInstance()
        val buffers = mc.renderBuffers().bufferSource()
        mc.font.drawInBatch(
            text, x, y, argb, false, MatrixCompat.toGame(pose), buffers,
            true, 0, LightTexture.FULL_BRIGHT,
        )
        BufferUploader.reset()
        buffers.endBatch()
    }

    fun drawTexts(items: List<VanillaText>) {
        val mc = Minecraft.getInstance()
        val buffers = mc.renderBuffers().bufferSource()
        for (t in items) {
            mc.font.drawInBatch(
                t.text, t.x, t.y, t.argb, false, MatrixCompat.toGame(t.pose), buffers,
                true, 0, LightTexture.FULL_BRIGHT,
            )
        }
        BufferUploader.reset()
        buffers.endBatch()
    }
}

abstract class VersionScreen(title: Component) : Screen(title) {
    abstract fun onWheel(x: Double, y: Double, delta: Double): Boolean
    override fun renderBackground(pose: PoseStack) {}
    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollY: Double) =
        onWheel(mouseX, mouseY, scrollY)
}
