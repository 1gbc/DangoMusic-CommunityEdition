package dangomusicce.client

import dangomusicce.platform.PlayerPose
import dangomusicce.platform.McCompat
import net.minecraft.client.Minecraft
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity

internal object RenderCameraPose {
    fun activeViewEntity(mc: Minecraft): Entity? =
        mc.cameraEntity?.takeIf { McCompat.sameLevel(it, mc) } ?: mc.player

    fun pose(mc: Minecraft, partialTicks: Float = McCompat.frameTime(mc)): PlayerPose? {
        val entity = activeViewEntity(mc) ?: return null
        val eye = entity.getEyePosition(partialTicks)
        return PlayerPose(eye.x, eye.y, eye.z,
            Mth.rotLerp(partialTicks, entity.yRotO, entity.yRot),
            Mth.lerp(partialTicks, entity.xRotO, entity.xRot))
    }
}
