package dangomusicce.platform

import com.mojang.blaze3d.systems.RenderSystem
import java.lang.reflect.Modifier
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.renderer.PanoramaRenderer
import net.minecraft.network.chat.Component

internal typealias KeyModifier = net.neoforged.neoforge.client.settings.KeyModifier
internal typealias KeyConflictContext = net.neoforged.neoforge.client.settings.KeyConflictContext

internal open class ClientApi : GuiGraphicsApi() {
    fun imeInput(font: Font) = EditBox(font, 1, 1, Component.empty())
    fun activeKeyModifier() = KeyModifier.getActiveModifiers().firstNotNullOfOrNull {
        McCompat.supportedKeyModifier(it.name)
    }
    fun frameTime(mc: Minecraft) = mc.timer.getGameTimeDeltaPartialTick(false)
    fun clipSource(mc: Minecraft) = net.minecraft.world.phys.shapes.CollisionContext.empty()

    private val panoramaField by lazy {
        runCatching {
            Screen::class.java.declaredFields.firstOrNull {
                it.type == PanoramaRenderer::class.java && Modifier.isStatic(it.modifiers)
            }?.apply { isAccessible = true }
        }.getOrNull()
    }

    fun menuPanorama(parent: TitleScreen) = panoramaField?.get(null) as? PanoramaRenderer

    fun renderPanorama(mc: Minecraft, panorama: PanoramaRenderer) {
        val graphics = GuiGraphics(mc, mc.renderBuffers().bufferSource())
        panorama.render(graphics, mc.window.guiScaledWidth, mc.window.guiScaledHeight, 1f, mc.timer.realtimeDeltaTicks)
        graphics.flush()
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
}

abstract class VersionScreen(title: Component) : Screen(title) {
    abstract fun onWheel(x: Double, y: Double, delta: Double): Boolean
    override fun renderBackground(graphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {}
    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double) =
        onWheel(mouseX, mouseY, scrollY)
}
