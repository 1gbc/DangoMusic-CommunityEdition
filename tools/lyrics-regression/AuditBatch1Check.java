import dangomusicce.music.FlacReader;
import dangomusicce.music.Mp3Probe;
import dangomusicce.music.NearbyAudioPlayer;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

public final class AuditBatch1Check {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static int crc8(byte[] data, int start, int end) {
        int v = 0;
        for (int i = start; i < end; i++) {
            v ^= data[i] & 0xFF;
            for (int b = 0; b < 8; b++) v = (v & 0x80) != 0 ? ((v << 1) ^ 0x07) & 0xFF : (v << 1) & 0xFF;
        }
        return v;
    }

    private static int crc16(byte[] data, int start, int end) {
        int v = 0;
        for (int i = start; i < end; i++) {
            v ^= (data[i] & 0xFF) << 8;
            for (int b = 0; b < 8; b++) v = (v & 0x8000) != 0 ? ((v << 1) ^ 0x8005) & 0xFFFF : (v << 1) & 0xFFFF;
        }
        return v;
    }

    private static byte[] buildTaggedFlac(long declaredSamples, boolean appendTag) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {'I', 'D', '3', 3, 0, 0, 0, 0, 0, 4, 1, 2, 3, 4});
        out.writeBytes(new byte[] {'f', 'L', 'a', 'C', (byte) 0x80, 0, 0, 34});
        byte[] info = new byte[34];
        info[0] = 0; info[1] = 16; info[2] = 0; info[3] = 16;
        long packed = (44100L << 44) | (15L << 36) | declaredSamples;
        for (int i = 0; i <= 7; i++) info[10 + i] = (byte) ((packed >>> (56 - i * 8)) & 0xFF);
        for (int i = 18; i <= 33; i++) info[i] = (byte) 0x5A;
        out.writeBytes(info);

        byte[] frame = new byte[10];
        frame[0] = (byte) 0xFF; frame[1] = (byte) 0xF8;
        frame[2] = (byte) 0x69; frame[3] = (byte) 0x08;
        frame[4] = 0; frame[5] = 15;
        frame[6] = (byte) crc8(frame, 0, 6);
        frame[7] = 0; frame[8] = 0; frame[9] = 42;
        int fCrc = crc16(frame, 0, 10);
        out.writeBytes(frame);
        out.write((fCrc >>> 8) & 0xFF);
        out.write(fCrc & 0xFF);
        if (appendTag) {
            byte[] tag = new byte[128];
            tag[0] = 'T'; tag[1] = 'A'; tag[2] = 'G';
            out.writeBytes(tag);
        }
        return out.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        byte[] tagged = buildTaggedFlac(16L, true);
        check("flac".equals(Mp3Probe.INSTANCE.kind(tagged)), "ID3v2-prefixed FLAC must probe as flac");
        try (FlacReader reader = new FlacReader(tagged)) {
            FlacReader.Block block = reader.readFrame();
            check(block != null && block.samples.length == 16 && block.samples[0] == 42, "Tagged FLAC sample decode");
            check(reader.readFrame() == null, "Tagged FLAC EOF should return null without throwing");
        }

        byte[] truncated = buildTaggedFlac(32L, false);
        try (FlacReader reader = new FlacReader(truncated)) {
            check(reader.readFrame() != null, "First frame of truncated FLAC should decode");
            boolean threw = false;
            try {
                reader.readFrame();
            } catch (IllegalArgumentException expected) {
                threw = true;
            }
            check(threw, "Truly truncated FLAC must still fail");
        }

        AtomicInteger cancelCount = new AtomicInteger();
        NearbyAudioPlayer.INSTANCE.setRelay(new NearbyAudioPlayer.Relay() {
            @Override
            public byte[] request(String trackKey, String url, long timeoutMs) {
                return null;
            }

            @Override
            public void cancelAll() {
                cancelCount.incrementAndGet();
            }
        });
        try {
            NearbyAudioPlayer.INSTANCE.stop();
            check(cancelCount.get() >= 1, "NearbyAudioPlayer.stop() must cancel pending relays");
        } finally {
            NearbyAudioPlayer.INSTANCE.setRelay(null);
        }

        System.out.println("Batch 1 FLAC probe/tail and relay cancellation checks passed.");
    }
}
