package dangomusicce.platform

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

internal open class ClientApi : GuiGraphicsApi(), ForgeClientApi

abstract class VersionScreen(title: Component) : Screen(title) {
    abstract fun onWheel(x: Double, y: Double, delta: Double): Boolean
    override fun renderBackground(graphics: GuiGraphics) {}
    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollY: Double) =
        onWheel(mouseX, mouseY, scrollY)
}
