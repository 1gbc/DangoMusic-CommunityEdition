package dangomusicce.platform

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.LightTexture
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextComponent
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.SoundType
import org.joml.Matrix4f
import org.joml.Matrix4fc

typealias ScreenGraphics = com.mojang.blaze3d.vertex.PoseStack
internal typealias GameMatrix = com.mojang.math.Matrix4f
internal typealias GameNormal = com.mojang.math.Matrix3f

internal open class ClientApi : ForgeClientApi {
    fun literal(text: String) = TextComponent(text)
    fun setKeyRepeat(enabled: Boolean) = Minecraft.getInstance().keyboardHandler.setSendRepeatsToGui(enabled)
    fun fps(mc: Minecraft) = mc.fpsString.substringBefore(' ').toIntOrNull() ?: 0
    fun fov(mc: Minecraft) = mc.options.fov.toFloat()
    fun sensitivity(mc: Minecraft) = mc.options.sensitivity
    fun invertY(mc: Minecraft) = mc.options.invertYMouse
    fun sameLevel(entity: Entity, mc: Minecraft) = entity.level === mc.level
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

    fun projection(): Matrix4f = MatrixCompat.fromGame(RenderSystem.getProjectionMatrix())

    fun pushScreenProjection(m: Matrix4f) {
        RenderSystem.backupProjectionMatrix()
        RenderSystem.setProjectionMatrix(MatrixCompat.toGame(m))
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

    fun drawTexts(items: List<VanillaText>, depthTested: Boolean) {
        val mc = Minecraft.getInstance()
        val buffers = mc.renderBuffers().bufferSource()
        for (t in items) {
            mc.font.drawInBatch(
                t.text, t.x, t.y, t.argb, false, MatrixCompat.toGame(t.pose), buffers,
                !depthTested, 0, LightTexture.FULL_BRIGHT,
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
