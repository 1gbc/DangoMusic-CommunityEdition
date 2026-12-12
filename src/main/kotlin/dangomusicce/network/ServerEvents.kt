package dangomusicce.network

import cpw.mods.fml.common.eventhandler.SubscribeEvent
import cpw.mods.fml.common.gameevent.PlayerEvent
import cpw.mods.fml.common.gameevent.TickEvent
import net.minecraft.entity.player.EntityPlayerMP
import net.minecraft.server.MinecraftServer
import net.minecraft.util.ChatComponentText
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue

internal fun EntityPlayerMP.snapshot() = NearbyPlayer(uniqueID, displayName, dimension, posX, posY, posZ)

object ServerEvents : NearbyServerBridge {
    override val policy: ServerPolicy get() = ServerConfig.policy
    private val online get() = MinecraftServer.getServer().configurationManager.playerEntityList
    override fun players() = online.map { it.snapshot() }

    override fun send(player: UUID, type: Int, json: String) {
        val recipient = online.firstOrNull { it.uniqueID == player } ?: return
        NetworkBootstrap.sendJsonTo(recipient, type, json)
    }

    override fun message(player: UUID, text: String) {
        online.firstOrNull { it.uniqueID == player }?.addChatMessage(ChatComponentText(text))
    }

    // FML 1.7 calls the handler on Netty threads. Sample the live player on the next
    // server tick and discard packets for a connection that has already gone away.
    private val inbox = ArrayBlockingQueue<Pair<EntityPlayerMP, C2SMessage>>(256)

    fun receive(sender: EntityPlayerMP, packet: C2SMessage) {
        inbox.offer(sender to packet)
    }

    fun clear() = inbox.clear()

    @SubscribeEvent
    fun onServerTick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        repeat(inbox.size) {
            val (sender, packet) = inbox.poll() ?: return@repeat
            if (sender in online) NearbyServer.handle(sender.snapshot(), packet.type, packet.json)
        }
        NearbyServer.tick()
    }

    @SubscribeEvent
    fun onPlayerLogout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.player as? EntityPlayerMP)?.let { NearbyServer.onLogout(it.uniqueID) }
    }
}
