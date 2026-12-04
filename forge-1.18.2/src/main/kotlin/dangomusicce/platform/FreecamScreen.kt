package dangomusicce.platform

import com.mojang.authlib.GameProfile
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.vertex.PoseStack
import dangomusicce.DangoMusic
import dangomusicce.i18n.I18n
import dangomusicce.module.impls.music.NeteaseMusicModule
import net.minecraft.client.CameraType
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.player.RemotePlayer
import net.minecraft.network.chat.TextComponent
import net.minecraft.world.entity.Entity
import org.lwjgl.glfw.GLFW
import java.util.UUID
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Local preview camera; never inserted into the world or synchronized to the server. */
class FreecamScreen(private val parent: Screen) : Screen(TextComponent("DangoMusic")) {
    private val mc get() = Minecraft.getInstance()
    private var camera: RemotePlayer? = null
    private var oldCamera: Entity? = null
    private var oldPerspective = CameraType.FIRST_PERSON
    private var entryPlayer: Entity? = null
    private var entryLevel: Any? = null
    private var lastX = Double.NaN
    private var lastY = Double.NaN
    private var cleaned = false
    private val heldKeys = mutableSetOf<Int>()

    override fun isPauseScreen() = false

    override fun init() {
        if (camera != null) return
        if (!canEnter()) { mc.setScreen(parent); return }
        val level = mc.level ?: return
        val player = mc.player ?: return
        val copy = RemotePlayer(level, GameProfile(UUID.randomUUID(), "DangoFreecam"))
        copy.moveTo(player.x, player.y, player.z, player.yRot, player.xRot)
        copy.xo = player.x; copy.yo = player.y; copy.zo = player.z
        copy.yRotO = player.yRot; copy.xRotO = player.xRot
        oldCamera = mc.cameraEntity
        oldPerspective = mc.options.cameraType
        entryPlayer = player
        entryLevel = level
        camera = copy
        active = this
        mc.options.cameraType = CameraType.FIRST_PERSON
        mc.cameraEntity = copy
        KeyMapping.releaseAll()
        // MouseHandler.grabMouse() calls setScreen(null), which removes this preview.
        InputConstants.grabOrReleaseMouse(mc.window.window, GLFW.GLFW_CURSOR_DISABLED,
            mc.mouseHandler.xpos(), mc.mouseHandler.ypos())
    }

    private fun valid() = mc.level === entryLevel && mc.player === entryPlayer &&
        mc.player?.isAlive == true && mc.cameraEntity === camera && mc.isWindowActive

    private fun key(mapping: KeyMapping): Boolean {
        val input = mapping.key
        return when (input.type) {
            com.mojang.blaze3d.platform.InputConstants.Type.MOUSE -> McCompat.isMouseDown(input.value)
            com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM ->
                input.value > 0 && McCompat.isGlfwKeyDown(input.value)
            else -> false
        }
    }

    override fun tick() {
        val c = camera ?: return
        if (!valid()) { leave(); return }
        c.xo = c.x; c.yo = c.y; c.zo = c.z
        c.yRotO = c.yRot; c.xRotO = c.xRot
        val options = mc.options
        var forward = (if (key(options.keyUp)) 1.0 else 0.0) - (if (key(options.keyDown)) 1.0 else 0.0)
        var side = (if (key(options.keyLeft)) 1.0 else 0.0) - (if (key(options.keyRight)) 1.0 else 0.0)
        val up = (if (key(options.keyJump)) 1.0 else 0.0) - (if (key(options.keyShift)) 1.0 else 0.0)
        val length = hypot(forward, side)
        if (length > 1) { forward /= length; side /= length }
        val speed = if (key(options.keySprint)) 1.1 else 0.45
        val yaw = Math.toRadians(c.yRot.toDouble())
        c.setPos(c.x + (side * cos(yaw) - forward * sin(yaw)) * speed,
            c.y + up * speed, c.z + (forward * cos(yaw) + side * sin(yaw)) * speed)
    }

    override fun render(pose: PoseStack, mouseX: Int, mouseY: Int, partialTick: Float) {
        val c = camera ?: return
        val x = DoubleArray(1)
        val y = DoubleArray(1)
        GLFW.glfwGetCursorPos(mc.window.window, x, y)
        if (lastX.isFinite() && lastY.isFinite()) {
            val sensitivity = mc.options.sensitivity * 0.6 + 0.2
            val scale = sensitivity * sensitivity * sensitivity * 8 * 0.15
            c.yRot += ((x[0] - lastX) * scale).toFloat()
            val invert = if (mc.options.invertYMouse) -1 else 1
            c.xRot = (c.xRot + ((y[0] - lastY) * scale * invert).toFloat()).coerceIn(-90f, 90f)
        }
        lastX = x[0]; lastY = y[0]
        val badge = I18n.text("Freecam · WASD/Space/Shift to move · Mouse to look · Tab/Esc to return")
        fill(pose, 4, 4, font.width(badge) + 12, 19, 0x80000000.toInt())
        font.drawShadow(pose, badge, 8f, 7f, -1)
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_TAB) leave()
        else if (heldKeys.add(keyCode)) dispatchHotkey(KeyMap.fromGlfw(keyCode))
        return true
    }

    override fun keyReleased(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        heldKeys.remove(keyCode)
        return true
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        dispatchHotkey(button - 100)
        return true
    }

    private fun dispatchHotkey(code: Int) {
        val options = mc.options
        val movement = listOf(options.keyUp, options.keyDown, options.keyLeft, options.keyRight,
            options.keyJump, options.keyShift, options.keySprint)
        if (ModernKeyBindings.activeModifier() == null &&
            movement.any { McCompat.commonBindingKey(it.key) == code }) return
        DangoMusic.instance.moduleManager.get(NeteaseMusicModule::class.java).handleHotkey(code)
    }

    private fun leave() {
        cleanup()
        mc.setScreen(if (mc.level != null && mc.player?.isAlive == true) parent else null)
    }

    override fun removed() { cleanup(); super.removed() }

    private fun cleanup() {
        if (cleaned) return
        cleaned = true
        if (mc.cameraEntity === camera) {
            mc.cameraEntity = oldCamera?.takeIf { it.level === mc.level } ?: mc.player
        }
        mc.options.cameraType = oldPerspective
        InputConstants.grabOrReleaseMouse(mc.window.window, GLFW.GLFW_CURSOR_NORMAL,
            mc.window.screenWidth / 2.0, mc.window.screenHeight / 2.0)
        KeyMapping.releaseAll()
        heldKeys.clear()
        if (active === this) active = null
        camera = null
    }

    companion object {
        private var active: FreecamScreen? = null
        fun canEnter(): Boolean {
            val mc = Minecraft.getInstance()
            return mc.level != null && mc.player?.isAlive == true &&
                (mc.cameraEntity == null || mc.cameraEntity === mc.player)
        }

        fun guardTick(mc: Minecraft) {
            val screen = active ?: return
            if (mc.screen !== screen) screen.cleanup()
            else if (!screen.valid()) screen.leave()
        }
    }
}
