package dangomusicce.platform

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexSorting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.renderer.LightTexture
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.SoundType
import org.joml.Matrix4f
import org.joml.Matrix4fc

typealias ScreenGraphics = net.minecraft.client.gui.GuiGraphics
internal typealias GameMatrix = org.joml.Matrix4f
internal typealias GameNormal = org.joml.Matrix3f

internal open class GuiGraphicsApi {
    fun literal(text: String) = Component.literal(text)
    fun setKeyRepeat(enabled: Boolean) = Unit // GLFW repeats are always delivered on these versions.
    fun fps(mc: Minecraft) = mc.fps
    fun fov(mc: Minecraft) = mc.options.fov().get().toFloat()
    fun sensitivity(mc: Minecraft) = mc.options.sensitivity().get()
    fun invertY(mc: Minecraft) = mc.options.invertYMouse().get()
    fun sameLevel(entity: Entity, mc: Minecraft) = entity.level() === mc.level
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

    fun projection(): Matrix4f = RenderSystem.getProjectionMatrix()

    fun pushScreenProjection(m: Matrix4f) {
        RenderSystem.backupProjectionMatrix()
        RenderSystem.setProjectionMatrix(m, VertexSorting.ORTHOGRAPHIC_Z)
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

    fun drawTexts(items: List<VanillaText>, depthTested: Boolean) {
        val mc = Minecraft.getInstance()
        val buffers = mc.renderBuffers().bufferSource()
        for (t in items) {
            mc.font.drawInBatch(
                t.text, t.x, t.y, t.argb, false, t.pose, buffers,
                if (depthTested) Font.DisplayMode.NORMAL else Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT,
            )
        }
        BufferUploader.invalidate()
        buffers.endBatch()
    }
}
