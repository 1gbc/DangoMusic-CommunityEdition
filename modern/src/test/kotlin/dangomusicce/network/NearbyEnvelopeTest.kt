package dangomusicce.network

import dangomusicce.multiplayer.NearbyProtocol
import io.netty.buffer.Unpooled
import io.netty.handler.codec.DecoderException
import net.minecraft.network.FriendlyByteBuf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class NearbyEnvelopeTest {
    private fun buffer(block: (FriendlyByteBuf) -> Unit) {
        val buf = FriendlyByteBuf(Unpooled.buffer())
        try {
            block(buf)
        } finally {
            buf.release()
        }
    }

    @Test fun channelUsesTheExistingIdentifier() {
        assertEquals("dangomusicce:nearby", NearbyEnvelope.channelId.toString())
    }

    @Test fun framesAreUtf8AndDelimited() = buffer { buf ->
        val json = """{"song":"和你一起听 🎧"}"""
        val limit = "a".repeat(NearbyProtocol.MAX_PACKET_BYTES)
        NearbyEnvelope.write(buf, NearbyProtocol.C2S.NOW_PLAYING, json)
        NearbyEnvelope.write(buf, NearbyProtocol.S2C.RELAY_DATA, limit)
        assertEquals(NearbyProtocol.C2S.NOW_PLAYING to json, NearbyEnvelope.read(buf, ::Pair))
        assertEquals(NearbyProtocol.S2C.RELAY_DATA to limit, NearbyEnvelope.read(buf, ::Pair))
        assertEquals(0, buf.readableBytes())
    }

    @Test fun rejectOversizeBeforeWritingOrAllocating() = buffer { buf ->
        val tooLong = "乐".repeat(NearbyProtocol.MAX_PACKET_BYTES / 3 + 1)
        assertThrows(IllegalArgumentException::class.java) { NearbyEnvelope.write(buf, 4, tooLong) }
        assertEquals(0, buf.readableBytes())
        buf.writeVarInt(4)
        buf.writeVarInt(Int.MAX_VALUE)
        assertThrows(DecoderException::class.java) { NearbyEnvelope.read(buf, ::Pair) }
    }

    @Test fun rejectTruncatedFrame() = buffer { buf ->
        buf.writeVarInt(4)
        buf.writeVarInt(100)
        buf.writeByte(0)
        assertThrows(IndexOutOfBoundsException::class.java) { NearbyEnvelope.read(buf, ::Pair) }
    }
}
