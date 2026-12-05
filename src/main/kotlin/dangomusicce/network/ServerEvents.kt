package dangomusicce.network

import cpw.mods.fml.common.eventhandler.SubscribeEvent
import cpw.mods.fml.common.gameevent.PlayerEvent
import cpw.mods.fml.common.gameevent.TickEvent
import net.minecraft.entity.player.EntityPlayerMP

object ServerEvents {
    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        NearbyServer.tick()
        // 听歌房的改动攒着写：不放进 NearbyServer.tick()，那边在功能关闭时会提前返回
        MusicGroups.flushIfDue()
    }

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.player as? EntityPlayerMP)?.let(NearbyServer::onLogout)
    }
}
