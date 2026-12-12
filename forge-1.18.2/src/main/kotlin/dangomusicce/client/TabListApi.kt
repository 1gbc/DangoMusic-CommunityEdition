package dangomusicce.client

import net.minecraft.client.gui.components.PlayerTabOverlay
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.multiplayer.PlayerInfo

internal object TabListApi : ForgeTabListApi() {
    fun listed(connection: ClientPacketListener) = connection.onlinePlayers

    // Forge 1.18 exposes the full connection list, not a filtered Tab view.
    fun visible(tab: PlayerTabOverlay): List<PlayerInfo>? = null
}
