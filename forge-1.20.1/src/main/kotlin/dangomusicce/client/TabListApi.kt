package dangomusicce.client

import net.minecraft.client.gui.components.PlayerTabOverlay
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraftforge.fml.util.ObfuscationReflectionHelper

internal object TabListApi : ForgeTabListApi() {
    private val getPlayerInfos by lazy {
        runCatching { ObfuscationReflectionHelper.findMethod(PlayerTabOverlay::class.java, "m_264246_") }.getOrNull()
    }

    fun listed(connection: ClientPacketListener) = connection.listedOnlinePlayers

    @Suppress("UNCHECKED_CAST")
    fun visible(tab: PlayerTabOverlay) = runCatching { getPlayerInfos?.invoke(tab) as? List<PlayerInfo> }.getOrNull()
}
