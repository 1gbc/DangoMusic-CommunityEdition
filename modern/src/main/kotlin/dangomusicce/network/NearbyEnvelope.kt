package dangomusicce.network

import dangomusicce.multiplayer.NearbyProtocol
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation

/** Modern loaders use the same VarInt + length-prefixed UTF-8 framing in both directions. */
internal object NearbyEnvelope {
    val channelId: ResourceLocation = requireNotNull(ResourceLocation.tryParse("dangomusicce:nearby"))

    fun write(buffer: FriendlyByteBuf, type: Int, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(bytes.size <= NearbyProtocol.MAX_PACKET_BYTES) { "DangoMusic packet too large" }
        buffer.writeVarInt(type)
        buffer.writeByteArray(bytes)
    }

    inline fun <T> read(buffer: FriendlyByteBuf, packet: (Int, String) -> T): T {
        val type = buffer.readVarInt()
        val bytes = buffer.readByteArray(NearbyProtocol.MAX_PACKET_BYTES)
        return packet(type, String(bytes, Charsets.UTF_8))
    }
}
