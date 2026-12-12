package dangomusicce.network

import dangomusicce.multiplayer.NearbyProtocol
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.PacketFlow
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent

/** One negotiated, optional play channel. NeoForge dispatches handlers on the main thread by default. */
object NetworkBootstrap {
    @JvmStatic
    fun register(event: RegisterPayloadHandlersEvent) {
        event.registrar(NearbyProtocol.VERSION.toString()).optional()
            .playBidirectional(NearbyPayload.TYPE, NearbyPayload) { packet, context ->
                if (context.flow() == PacketFlow.SERVERBOUND) {
                    val sender = context.player() as? ServerPlayer ?: return@playBidirectional
                    NearbyServer.handle(sender.snapshot(), packet.kind, packet.json)
                } else {
                    NearbyClient.handle(packet.kind, packet.json)
                }
            }
    }

    fun sendToServer(type: Int, json: String) {
        if (ClientChannel.present()) PacketDistributor.sendToServer(NearbyPayload(type, json))
    }

    fun sendJsonTo(player: ServerPlayer, type: Int, json: String) {
        if (player.connection.hasChannel(NearbyPayload.TYPE)) {
            PacketDistributor.sendToPlayer(player, NearbyPayload(type, json))
        }
    }
}

private object ClientChannel {
    fun present() = net.minecraft.client.Minecraft.getInstance().connection?.hasChannel(NearbyPayload.TYPE) == true
}

internal data class NearbyPayload(val kind: Int, val json: String) : CustomPacketPayload {
    override fun type() = TYPE

    companion object : StreamCodec<FriendlyByteBuf, NearbyPayload> {
        val TYPE = CustomPacketPayload.Type<NearbyPayload>(NearbyEnvelope.channelId)

        override fun encode(buffer: FriendlyByteBuf, value: NearbyPayload) =
            NearbyEnvelope.write(buffer, value.kind, value.json)

        override fun decode(buffer: FriendlyByteBuf) = NearbyEnvelope.read(buffer, ::NearbyPayload)
    }
}
