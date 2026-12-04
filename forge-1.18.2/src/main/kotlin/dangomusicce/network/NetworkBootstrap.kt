package dangomusicce.network

import com.google.gson.Gson
import dangomusicce.DangoLogger
import dangomusicce.multiplayer.NearbyProtocol
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraftforge.api.distmarker.Dist
import net.minecraftforge.fml.DistExecutor
import net.minecraftforge.network.NetworkDirection
import net.minecraftforge.network.NetworkEvent
import net.minecraftforge.network.NetworkRegistry
import net.minecraftforge.network.PacketDistributor
import java.util.Optional
import java.util.function.Supplier

/** Optional play channel: clients may join servers with no DangoMusic installed. */
object NetworkBootstrap {
    val gson = Gson()
    private val channel = NetworkRegistry.newSimpleChannel(
        ResourceLocation("dangomusicce", "nearby"),
        { NearbyProtocol.VERSION.toString() },
        { it == NearbyProtocol.VERSION.toString() || it == NetworkRegistry.ABSENT || it == NetworkRegistry.ACCEPTVANILLA },
        { it == NearbyProtocol.VERSION.toString() || it == NetworkRegistry.ABSENT || it == NetworkRegistry.ACCEPTVANILLA },
    )

    @JvmStatic
    fun init() {
        channel.registerMessage(0, ToServer::class.java, ::encodeServer, ::decodeServer,
            ::receiveServer, Optional.of(NetworkDirection.PLAY_TO_SERVER))
        channel.registerMessage(1, ToClient::class.java, ::encodeClient, ::decodeClient,
            ::receiveClient, Optional.of(NetworkDirection.PLAY_TO_CLIENT))
    }

    data class ToServer(val type: Int, val json: String)
    data class ToClient(val type: Int, val json: String)

    private fun fits(json: String): Boolean {
        val bytes = json.toByteArray(Charsets.UTF_8).size
        if (bytes <= NearbyProtocol.MAX_PACKET_BYTES) return true
        DangoLogger.warn("DangoMusic packet dropped: {} bytes", bytes)
        return false
    }

    fun sendToServer(type: Int, payload: Any) {
        val json = gson.toJson(payload)
        if (fits(json)) ClientNetwork.sendWhenPresent { channel.sendToServer(ToServer(type, json)) }
    }

    fun sendTo(player: ServerPlayer, type: Int, payload: Any) = sendJsonTo(player, type, gson.toJson(payload))

    fun sendJsonTo(player: ServerPlayer, type: Int, json: String) {
        if (fits(json) && channel.isRemotePresent(player.connection.connection)) {
            channel.send(PacketDistributor.PLAYER.with { player }, ToClient(type, json))
        }
    }

    fun isPresent(connection: net.minecraft.network.Connection) = channel.isRemotePresent(connection)

    private fun write(type: Int, json: String, buf: FriendlyByteBuf) {
        require(fits(json)) { "DangoMusic payload exceeds protocol limit" }
        buf.writeVarInt(type)
        buf.writeByteArray(json.toByteArray(Charsets.UTF_8))
    }

    private fun encodeServer(packet: ToServer, buf: FriendlyByteBuf) = write(packet.type, packet.json, buf)
    private fun encodeClient(packet: ToClient, buf: FriendlyByteBuf) = write(packet.type, packet.json, buf)
    private fun decodeServer(buf: FriendlyByteBuf) =
        ToServer(buf.readVarInt(), String(buf.readByteArray(NearbyProtocol.MAX_PACKET_BYTES), Charsets.UTF_8))
    private fun decodeClient(buf: FriendlyByteBuf) =
        ToClient(buf.readVarInt(), String(buf.readByteArray(NearbyProtocol.MAX_PACKET_BYTES), Charsets.UTF_8))

    private fun receiveServer(packet: ToServer, supplied: Supplier<NetworkEvent.Context>) {
        val context = supplied.get()
        context.enqueueWork { context.sender?.let { NearbyServer.handle(it, packet.type, packet.json) } }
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
