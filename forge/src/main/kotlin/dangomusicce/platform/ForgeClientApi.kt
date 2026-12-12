package dangomusicce.platform

import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.renderer.PanoramaRenderer

internal typealias KeyModifier = net.minecraftforge.client.settings.KeyModifier
internal typealias KeyConflictContext = net.minecraftforge.client.settings.KeyConflictContext

internal interface ForgeClientApi {
    fun imeInput(font: Font) = EditBox(font, 0, 0, 1, 1, McCompat.literal(""))
    fun activeKeyModifier() = McCompat.supportedKeyModifier(KeyModifier.getActiveModifier().name)
    fun frameTime(mc: Minecraft) = mc.frameTime
    fun clipSource(mc: Minecraft) = mc.player

    companion object {
        private val panoramaField by lazy {
            runCatching {
                TitleScreen::class.java.declaredFields.firstOrNull {
                    it.type == PanoramaRenderer::class.java
                }?.apply { isAccessible = true }
            }.getOrNull()
        }
    }

    fun menuPanorama(parent: TitleScreen) = panoramaField?.get(parent) as? PanoramaRenderer
    fun renderPanorama(mc: Minecraft, panorama: PanoramaRenderer) = panorama.render(mc.frameTime, 1f)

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
}
