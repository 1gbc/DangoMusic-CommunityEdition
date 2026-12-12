package dangomusicce.client

import dangomusicce.platform.VersionScreen
import dangomusicce.platform.ScreenGraphics
import dangomusicce.platform.McCompat
import dangomusicce.platform.ModernKeyBindings
import dangomusicce.platform.ModernPlatform
import dangomusicce.platform.PlayerAction
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import org.lwjgl.glfw.GLFW
import kotlin.math.roundToInt

/** 按住 HUD 交互键时打开透明指针屏，按点歌卡片 > 灵动岛 > 驾驶舱歌词顺序分发点击/拖拽/滚轮。 */
internal object HudPointerInput {
    private var wasHeld = false

    private fun held() = ModernKeyBindings.isHeld(PlayerAction.BILIBILI_REQUESTS)

    fun startTick(mc: Minecraft) {
        val held = held()
        val newlyHeld = held && !wasHeld
        wasHeld = held
        if (newlyHeld && mc.isWindowActive && mc.mouseHandler.isMouseGrabbed &&
            mc.screen == null && mc.level != null &&
            mc.player?.let { it.isAlive && !it.isSleeping } == true
        ) {
            mc.setScreen(PointerScreen())
        }
    }

    fun endTick(mc: Minecraft) {
        val screen = mc.screen as? PointerScreen ?: return
        // Re-grabbing after queued screen inputs drain avoids leaking clicks or scrolls into the world.
        if (!screen.interacting()) mc.setScreen(null) else screen.updateHover()
    }

    fun owns(screen: Screen?) = screen is PointerScreen

    fun interacting(screen: Screen?) = (screen as? PointerScreen)?.interacting() == true

    private class PointerScreen : VersionScreen(McCompat.literal("")) {
        override fun render(pose: ScreenGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {}

        private var cancelled = false
        private val session = HudPointerSession()

        private val mc get() = Minecraft.getInstance()

        private fun toPixelX(guiX: Double): Int {
            val guiW = mc.window.guiScaledWidth
            return if (guiW > 0) (guiX * mc.window.width / guiW).roundToInt() else ModernPlatform.mouseX
        }

        private fun toPixelY(guiY: Double): Int {
            val guiH = mc.window.guiScaledHeight
            return if (guiH > 0) (guiY * mc.window.height / guiH).roundToInt() else ModernPlatform.mouseY
        }

        override fun init() {
            session.begin(ModernPlatform.isMouseDown(0))
            updateHover()
        }

        fun updateHover() = session.hover(ModernPlatform.mouseX, ModernPlatform.mouseY)

        fun interacting() = mc.screen === this && !cancelled && mc.isWindowActive &&
            held() && mc.level != null &&
            mc.player?.let { it.isAlive && !it.isSleeping } == true

        override fun isPauseScreen() = false

        override fun shouldCloseOnEsc() = false

        override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) cancelled = true
            return true
        }

        private fun input(x: Double, y: Double, left: Boolean? = null, wheel: Int = 0): Boolean {
            if (interacting()) session.input(toPixelX(x), toPixelY(y), left, wheel) else session.reset()
            return true
        }

        override fun mouseMoved(mouseX: Double, mouseY: Double) {
            input(mouseX, mouseY)
        }

        override fun mouseDragged(mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double) =
            input(mouseX, mouseY)

        override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int) =
            button != 0 || input(mouseX, mouseY, true)

        override fun mouseReleased(mouseX: Double, mouseY: Double, button: Int) =
            button != 0 || input(mouseX, mouseY, false)

        override fun onWheel(x: Double, y: Double, delta: Double) =
            input(x, y, wheel = (delta * 120.0).roundToInt())

        override fun removed() {
            session.reset()
            super.removed()
        }
    }
}
