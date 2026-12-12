package dangomusicce.network

import dangomusicce.multiplayer.NearbyProtocol
import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NearbyPayloadTest {
    @Test fun neoForgeCodecUsesTheNegotiatedIdentifierAndSharedFraming() {
        val buffer = FriendlyByteBuf(Unpooled.buffer())
        try {
            val packet = NearbyPayload(NearbyProtocol.C2S.HELLO, """{"version":1}""")
            assertEquals("dangomusicce:nearby", packet.type().id().toString())
            NearbyPayload.encode(buffer, packet)
            assertEquals(packet, NearbyPayload.decode(buffer))
            assertEquals(0, buffer.readableBytes())
        } finally {
            buffer.release()
        }
    }
}
