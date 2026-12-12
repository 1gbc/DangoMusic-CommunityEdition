package dangomusicce.client

import dangomusicce.legacy.LegacyKeyBindings
import dangomusicce.platform.PlayerAction
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiScreen
import org.lwjgl.input.Keyboard
import org.lwjgl.input.Mouse
import org.lwjgl.opengl.Display

internal object HudPointerInput {
    private var wasHeld = false

    private fun held() = LegacyKeyBindings.isHeld(PlayerAction.BILIBILI_REQUESTS)

    fun startTick(mc: Minecraft) {
        val held = held()
        val newlyHeld = held && !wasHeld
        wasHeld = held
        if (newlyHeld && Display.isActive() && mc.inGameHasFocus &&
            mc.currentScreen == null && mc.theWorld != null &&
            mc.thePlayer?.let { it.isEntityAlive && !it.isPlayerSleeping } == true
        ) {
            mc.displayGuiScreen(PointerScreen())
        }
    }

    fun endTick(mc: Minecraft) {
        val screen = mc.currentScreen as? PointerScreen ?: return
        // Forge's END phase runs after GuiScreen drains the LWJGL event queues.
        // Re-grabbing at START could deliver a queued click or wheel event to the world.
        if (!screen.interacting()) mc.displayGuiScreen(null) else screen.updateHover()
    }

    fun owns(screen: GuiScreen?) = screen is PointerScreen

    fun interacting(screen: GuiScreen?) = (screen as? PointerScreen)?.interacting() == true

    private class PointerScreen : GuiScreen() {
        private var cancelled = false
        private val session = HudPointerSession()

        override fun initGui() {
            session.begin(Mouse.isCreated() && Mouse.isButtonDown(0))
            updateHover()
        }

        fun interacting() = mc.currentScreen === this && !cancelled && Display.isActive() &&
            held() && mc.theWorld != null &&
            mc.thePlayer?.let { it.isEntityAlive && !it.isPlayerSleeping } == true

        override fun doesGuiPauseGame() = false

        override fun keyTyped(typedChar: Char, keyCode: Int) {
            if (keyCode == Keyboard.KEY_ESCAPE) cancelled = true
        }

        fun updateHover() {
            if (Mouse.isCreated()) session.hover(Mouse.getX(), mc.displayHeight - Mouse.getY() - 1)
        }

        override fun handleMouseInput() {
            if (!interacting()) return session.reset()
            val left = if (Mouse.getEventButton() == 0) Mouse.getEventButtonState() else null
            session.input(Mouse.getEventX(), mc.displayHeight - Mouse.getEventY() - 1, left, Mouse.getEventDWheel())
        }

        override fun onGuiClosed() = session.reset()
    }
}
