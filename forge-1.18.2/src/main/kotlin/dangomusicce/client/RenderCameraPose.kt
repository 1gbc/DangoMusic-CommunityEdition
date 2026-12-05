package dangomusicce.client

import dangomusicce.platform.PlayerPose
import net.minecraft.client.Minecraft
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity

internal object RenderCameraPose {
    fun activeViewEntity(mc: Minecraft): Entity? =
        mc.cameraEntity?.takeIf { it.level === mc.level } ?: mc.player

    fun pose(mc: Minecraft, partialTicks: Float = mc.frameTime): PlayerPose? {
        val entity = activeViewEntity(mc) ?: return null
        val eye = entity.getEyePosition(partialTicks)
        return PlayerPose(eye.x, eye.y, eye.z,
            Mth.rotLerp(partialTicks, entity.yRotO, entity.yRot),
            Mth.lerp(partialTicks, entity.xRotO, entity.xRot))
    }
}
