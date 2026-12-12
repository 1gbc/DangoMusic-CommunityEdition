package dangomusicce.network

import dangomusicce.multiplayer.NearbyProtocol
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.fml.DistExecutor
import net.minecraftforge.network.NetworkDirection
import net.minecraftforge.network.NetworkEvent
import net.minecraftforge.network.NetworkRegistry
import net.minecraftforge.network.PacketDistributor
import java.util.function.BiConsumer
import java.util.function.Supplier

/** Optional play channel: clients may join servers with no DangoMusic installed. */
object NetworkBootstrap {
    private val channel = NetworkRegistry.newSimpleChannel(
        NearbyEnvelope.channelId,
        { NearbyProtocol.VERSION.toString() },
        { it == NearbyProtocol.VERSION.toString() || it == NetworkRegistry.ABSENT || it == NetworkRegistry.ACCEPTVANILLA },
        { it == NearbyProtocol.VERSION.toString() || it == NetworkRegistry.ABSENT || it == NetworkRegistry.ACCEPTVANILLA },
    )

    @JvmStatic
    fun init() {
        channel.messageBuilder(ToServer::class.java, 0, NetworkDirection.PLAY_TO_SERVER)
            .encoder(::encodeServer).decoder(::decodeServer).consumer(BiConsumer(::receiveServer)).add()
        channel.messageBuilder(ToClient::class.java, 1, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(::encodeClient).decoder(::decodeClient).consumer(BiConsumer(::receiveClient)).add()
    }

    data class ToServer(val type: Int, val json: String)
    data class ToClient(val type: Int, val json: String)

    fun sendToServer(type: Int, json: String) {
        ClientNetwork.sendWhenPresent { channel.sendToServer(ToServer(type, json)) }
    }

    fun sendJsonTo(player: ServerPlayer, type: Int, json: String) {
        if (channel.isRemotePresent(player.connection.connection)) {
            channel.send(PacketDistributor.PLAYER.with { player }, ToClient(type, json))
        }
    }

    fun isPresent(connection: net.minecraft.network.Connection) = channel.isRemotePresent(connection)

    private fun encodeServer(packet: ToServer, buf: FriendlyByteBuf) = NearbyEnvelope.write(buf, packet.type, packet.json)
    private fun encodeClient(packet: ToClient, buf: FriendlyByteBuf) = NearbyEnvelope.write(buf, packet.type, packet.json)
    private fun decodeServer(buf: FriendlyByteBuf) = NearbyEnvelope.read(buf, ::ToServer)
    private fun decodeClient(buf: FriendlyByteBuf) = NearbyEnvelope.read(buf, ::ToClient)

    private fun receiveServer(packet: ToServer, supplied: Supplier<NetworkEvent.Context>) {
        val context = supplied.get()
        context.enqueueWork { context.sender?.let { NearbyServer.handle(it.snapshot(), packet.type, packet.json) } }
        context.packetHandled = true
    }

    private fun receiveClient(packet: ToClient, supplied: Supplier<NetworkEvent.Context>) {
        val context = supplied.get()
        context.enqueueWork {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT) { Runnable { NearbyClient.handle(packet.type, packet.json) } }
        }
        context.packetHandled = true
    }
}

/** Loaded only by client send operations. */
private object ClientNetwork {
    fun sendWhenPresent(action: () -> Unit) {
        val connection = net.minecraft.client.Minecraft.getInstance().connection?.connection ?: return
        if (NetworkBootstrap.isPresent(connection)) action()
    }
}
