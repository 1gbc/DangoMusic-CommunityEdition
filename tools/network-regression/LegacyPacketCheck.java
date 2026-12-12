import dangomusicce.multiplayer.NearbyProtocol;
import dangomusicce.network.C2SMessage;
import dangomusicce.network.S2CMessage;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

/** Retain the 1.7.10 fixed-width length and type fields when sharing JSON with modern loaders. */
public final class LegacyPacketCheck {
    public static void main(String[] args) {
        ByteBuf buf = Unpooled.buffer();
        try {
            String json = "{\"track\":\"中文 🎶\"}";
            int type = NearbyProtocol.C2S.NOW_PLAYING;
            new C2SMessage(type, json).toBytes(buf);
            if (buf.getInt(0) != type || buf.getInt(4) != json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length) {
                throw new AssertionError("Changed 1.7.10 envelope");
            }
            String limit = "a".repeat(NearbyProtocol.MAX_PACKET_BYTES);
            new S2CMessage(NearbyProtocol.S2C.RELAY_DATA, limit).toBytes(buf);
            C2SMessage first = new C2SMessage();
            S2CMessage second = new S2CMessage();
            first.fromBytes(buf);
            second.fromBytes(buf);
            if (!json.equals(first.getJson()) || !limit.equals(second.getJson()) || buf.isReadable()) {
                throw new AssertionError("UTF-8 packet round trip failed");
            }
            for (int size : new int[] {-1, 100, Integer.MAX_VALUE}) {
                buf.clear().writeInt(type).writeInt(size).writeByte(1);
                expectInvalid(() -> first.fromBytes(buf));
            }
            buf.clear();
            expectInvalid(() -> new C2SMessage(type, limit + "歌").toBytes(buf));
            if (buf.isReadable()) throw new AssertionError("Oversize packet partially written");
        } finally {
            buf.release();
        }
        System.out.println("Legacy C2S/S2C envelope, UTF-8 bounds and malformed lengths passed.");
    }

    private static void expectInvalid(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Invalid packet was accepted");
    }
}
