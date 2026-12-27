import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import dangomusicce.music.AudioHttpFailure;
import dangomusicce.music.AudioSizeFailure;
import dangomusicce.music.NeteaseApi;
import dangomusicce.music.NeteaseAudioFetch;
import dangomusicce.music.NeteaseDiskCache;
import dangomusicce.music.NeteaseFallback;
import dangomusicce.music.NeteasePlayback;
import dangomusicce.music.NeteaseQuality;
import dangomusicce.music.NeteaseStream;
import dangomusicce.music.SourceAccessException;
import kotlin.Pair;
import kotlin.jvm.functions.Function0;

/** A cached tier below the requested one is checked against NetEase and replaced only by something better. */
public final class NeteaseCacheCheck {
    private static final NeteaseQuality MASTER = NeteaseQuality.MASTER, HIRES = NeteaseQuality.HIRES, LOSSLESS = NeteaseQuality.LOSSLESS;
    private static final Function0<Boolean> PLAYING = () -> true;
    private static final int LIMIT = 1024 * 1024;
    private static Path directory;

    public static void main(String[] args) throws Exception {
        Path sandbox = Paths.get(args[0]).toAbsolutePath().normalize();
        directory = NeteaseDiskCache.INSTANCE.getDirectory().toAbsolutePath().normalize();
        if (!directory.startsWith(sandbox)) throw new AssertionError("Requires an isolated cache directory");

        lowerTierIsCheckedNotDownloadedAgain();
        unansweredCheckPlaysTheCache();
        failedUpgradeKeepsTheCache();
        oversizedDownloadStepsDown();
        unknownCachedTier();
        largerEntrySurvivesASmallerLimit();
        refusedDownloadStepsDown();
        invalidUpgradeKeepsTheCache();
        System.out.println("Cached NetEase audio is rechecked without repeated downloads.");
    }

    private static void lowerTierIsCheckedNotDownloadedAgain() {
        Session session = new Session('a');
        byte[] lossless = audio(1, 12_000), master = audio(2, 14_000);
        session.service.resolved.put(MASTER, url("lossless", LOSSLESS, MASTER, NeteaseFallback.NOT_OFFERED));
        session.service.files.put("lossless", lossless);
        session.service.files.put("master", master);

        Pair<NeteaseApi.SongUrl, byte[]> first = session.play();
        check(Arrays.equals(first.getSecond(), lossless) && session.service.counts(1, 0, 1), "the first play downloads what NetEase offers");

        Pair<NeteaseApi.SongUrl, byte[]> replay = session.play();
        check(Arrays.equals(replay.getSecond(), lossless) && session.service.counts(1, 0, 1), "a replay neither asks NetEase nor downloads");
        check(tier(replay) == LOSSLESS && stream(replay).getRequested() == MASTER && stream(replay).getFallback() == NeteaseFallback.NOT_OFFERED,
            "the cached file still says why it is below the request");

        session.later(NeteaseAudioFetch.SETTLED_MS + 1);
        session.service.better = found(url("lossless", LOSSLESS, MASTER, NeteaseFallback.NOT_OFFERED), NeteaseFallback.NOT_OFFERED, false);
        Pair<NeteaseApi.SongUrl, byte[]> same = session.play();
        check(Arrays.equals(same.getSecond(), lossless) && session.service.counts(1, 1, 1), "the same tier is asked about but not downloaded again");
        check(session.service.checkedAbove == LOSSLESS, "the question covers only tiers above the cached one");
        session.play();
        check(session.service.counts(1, 1, 1), "the answer stands for a while");

        session.later(NeteaseAudioFetch.SETTLED_MS + 1);
        session.service.better = found(url("master", MASTER, null, null), null, false);
        Pair<NeteaseApi.SongUrl, byte[]> upgraded = session.play();
        check(Arrays.equals(upgraded.getSecond(), master) && session.service.counts(1, 2, 2), "a better tier replaces the cached one");
        check(tier(upgraded) == MASTER && stream(upgraded).getFallback() == null, "and needs no explanation");

        session.later(NeteaseAudioFetch.SETTLED_MS + 1);
        Pair<NeteaseApi.SongUrl, byte[]> cached = session.play();
        check(Arrays.equals(cached.getSecond(), master) && session.service.counts(1, 2, 2) && tier(cached) == MASTER,
            "the requested tier plays from the cache without any request");
    }

    private static void unansweredCheckPlaysTheCache() {
        Session session = new Session('c');
        byte[] lossless = audio(3, 12_000);
        // A network reason is not remembered, so the next play asks straight away.
        session.service.resolved.put(MASTER, url("lossless", LOSSLESS, MASTER, NeteaseFallback.NETWORK));
        session.service.files.put("lossless", lossless);
        session.play();

        session.service.refusal = new SourceAccessException("NetEase rejected the playback request. Please retry later.");
        Pair<NeteaseApi.SongUrl, byte[]> refused = session.play();
        check(Arrays.equals(refused.getSecond(), lossless) && session.service.counts(1, 1, 1), "a refusal plays the cached file");
        check(stream(refused).getFallback() == NeteaseFallback.NETWORK, "and is shown as a network or service problem");
        session.play();
        check(session.service.counts(1, 1, 1), "an unanswered check is not repeated on the next play");

        Session other = new Session('e', session);
        other.service.resolved.put(MASTER, url("lossless", LOSSLESS, MASTER, NeteaseFallback.NETWORK));
        other.service.files.put("lossless", lossless);
        other.play();
        other.service.better = found(url("master", MASTER, null, null), null, false);
        other.play();
        check(other.service.counts(1, 0, 1), "nor is another track checked while the service is not answering");

        session.later(NeteaseAudioFetch.PAUSE_MS + 1);
        session.service.refusal = null;
        session.service.better = found(null, NeteaseFallback.NETWORK, true);
        Pair<NeteaseApi.SongUrl, byte[]> offline = session.play();
        check(Arrays.equals(offline.getSecond(), lossless) && session.service.counts(1, 2, 1), "an unreachable service plays the cached file");
        session.play();
        check(session.service.counts(1, 2, 1), "and pauses the checks again");

        session.later(NeteaseAudioFetch.PAUSE_MS + 1);
        session.service.better = new NeteasePlayback.Found(null, NeteaseFallback.TOO_LARGE, 5_000_000L, LIMIT, false, false);
        Pair<NeteaseApi.SongUrl, byte[]> large = session.play();
        check(session.service.counts(1, 3, 1) && stream(large).getFallback() == NeteaseFallback.TOO_LARGE
            && stream(large).getSkippedBytes() == 5_000_000L && stream(large).getLimitBytes() == LIMIT,
            "an answered check passes its reason on to the cached stream");
        session.play();
        check(session.service.counts(1, 3, 1), "and then stands");
    }

    private static void failedUpgradeKeepsTheCache() {
        Session session = new Session('1');
        byte[] lossless = audio(4, 12_000), master = audio(5, 14_000);
        session.service.resolved.put(MASTER, url("lossless", LOSSLESS, MASTER, NeteaseFallback.NETWORK));
        session.service.files.put("lossless", lossless);
        session.play();

        session.service.better = found(url("master", MASTER, null, null), null, false);
        session.service.files.put("master", new SourceAccessException("timeout"));
        Pair<NeteaseApi.SongUrl, byte[]> kept = session.play();
        check(Arrays.equals(kept.getSecond(), lossless) && session.service.counts(1, 1, 2), "a better tier that fails to download leaves the cached file playing");
        check(tier(kept) == LOSSLESS && stream(kept).getFallback() == NeteaseFallback.NETWORK, "with a network reason");
        session.play();
        check(session.service.counts(1, 1, 2), "the failed download is not retried on every play");

        session.later(NeteaseAudioFetch.RETRY_MS + 1);
        session.service.files.put("master", master);
        Pair<NeteaseApi.SongUrl, byte[]> upgraded = session.play();
        check(Arrays.equals(upgraded.getSecond(), master) && session.service.counts(1, 2, 3), "it is tried again later");
    }

    private static void invalidUpgradeKeepsTheCache() throws Exception {
        Session session = new Session('8');
        byte[] playable = audio(11, 12_000);
        session.service.resolved.put(MASTER, url("lossless", LOSSLESS, MASTER, NeteaseFallback.NETWORK));
        session.service.files.put("lossless", playable);
        session.play();
        Path file = directory.resolve(session.key + ".audio");
        byte[] original = Files.readAllBytes(file);
        byte[] corrupt = new byte[24_000];
        System.arraycopy(playable, 0, corrupt, 0, 4);
        for (Object response : new Object[] { "<html>failed</html>".getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                corrupt, audio(12, 20_000), new AudioSizeFailure(LIMIT + 1, LIMIT) }) {
            NeteaseApi.SongUrl offered = new NeteaseApi.SongUrl("https://media.invalid/master", false, 0f, 0f, false,
                new NeteaseStream(MASTER, 5_729_691L, "flac"), 24_000L);
            session.service.better = found(offered, null, false);
            session.service.files.put("master", response);
            Pair<NeteaseApi.SongUrl, byte[]> result = session.play();
            check(tier(result) == LOSSLESS && Arrays.equals(result.getSecond(), playable), "keep the playable copy");
            check(Arrays.equals(Files.readAllBytes(file), original), "invalid upgrade did not modify the file");
            check(stream(result).getFallback() == (response instanceof AudioSizeFailure ? NeteaseFallback.TOO_LARGE : NeteaseFallback.NETWORK),
                "show the reason the upgrade could not be used");
            int count = session.service.downloads;
            session.play();
            check(session.service.downloads == count, "do not retry a damaged response on every play");
            session.later(NeteaseAudioFetch.RETRY_MS + 1);
        }
        session.service.files.put("master", audio(13, 24_000));
        check(tier(session.play()) == MASTER, "a valid upgrade can still replace the file");
    }

    private static void oversizedDownloadStepsDown() {
        Session session = new Session('c');
        session.service.resolved.put(MASTER, url("master", MASTER, null, null));
        session.service.resolved.put(HIRES, url("hires", HIRES, null, null));
        session.service.files.put("master", new AudioSizeFailure(2L * LIMIT, LIMIT));
        session.service.files.put("hires", audio(14, 25_000));
        NeteaseStream stream = stream(session.fetch.fetch(2L, null, null, MASTER, false, PLAYING));
        check(stream.getQuality() == HIRES && stream.getRequested() == MASTER && stream.getFallback() == NeteaseFallback.TOO_LARGE &&
              stream.getSkippedBytes() == 2L * LIMIT && stream.getLimitBytes() == LIMIT && session.service.counts(2, 0, 2),
              "an oversize response from the media server steps down with size information");
    }

    private static void unknownCachedTier() {
        Session session = new Session('3');
        byte[] odd = audio(6, 12_000), master = audio(7, 14_000);
        session.service.resolved.put(MASTER, url("odd", null, MASTER, NeteaseFallback.NOT_OFFERED));
        session.service.files.put("odd", odd);
        session.service.files.put("master", master);
        session.play();

        session.later(NeteaseAudioFetch.SETTLED_MS + 1);
        session.service.better = found(url("hires", HIRES, MASTER, NeteaseFallback.NOT_OFFERED), NeteaseFallback.NOT_OFFERED, false);
        Pair<NeteaseApi.SongUrl, byte[]> kept = session.play();
        check(Arrays.equals(kept.getSecond(), odd) && session.service.counts(1, 1, 1) && session.service.checkedUnknown,
            "a cached tier the client cannot rank is not replaced by a lower known one");

        session.later(NeteaseAudioFetch.SETTLED_MS + 1);
        session.service.better = found(url("master", MASTER, null, null), null, false);
        check(Arrays.equals(session.play().getSecond(), master), "only the requested tier replaces it");
    }

    private static void largerEntrySurvivesASmallerLimit() throws Exception {
        Session roomy = new Session('5');
        byte[] master = audio(8, 300_000), lossless = audio(9, 20_000);
        roomy.service.resolved.put(MASTER, url("master", MASTER, null, null));
        roomy.service.files.put("master", master);
        roomy.play();
        Path main = directory.resolve(roomy.key + ".audio"), spare = directory.resolve(roomy.spare + ".audio");
        long size = Files.size(main);

        // The same request from a session whose heap allows only 100 kB.
        Session tight = new Session('5', 100_000);
        tight.service.resolved.put(MASTER, url("lossless", LOSSLESS, MASTER, NeteaseFallback.TOO_LARGE));
        tight.service.files.put("lossless", lossless);
        Pair<NeteaseApi.SongUrl, byte[]> small = tight.play();
        check(Arrays.equals(small.getSecond(), lossless) && tight.service.counts(1, 0, 1), "an entry over the limit is not loaded");
        check(Files.isRegularFile(main) && Files.size(main) == size, "and is neither deleted as corrupt nor overwritten");
        check(Files.isRegularFile(spare), "the tier that fits is cached beside it");
        check(Arrays.equals(tight.play().getSecond(), lossless) && tight.service.counts(1, 0, 1), "so it is not downloaded again either");

        Pair<NeteaseApi.SongUrl, byte[]> large = roomy.play();
        check(Arrays.equals(large.getSecond(), master) && roomy.service.counts(1, 0, 1), "a session with the memory still plays the larger entry");
        Files.delete(main);
        Session offline = new Session('5', 100_000);
        offline.service.refusal = new SourceAccessException("offline");
        check(Arrays.equals(offline.play().getSecond(), lossless) && offline.service.counts(0, 1, 0),
            "the smaller copy survives independent eviction of the main file");
    }

    private static void refusedDownloadStepsDown() {
        Session session = new Session('7');
        byte[] hires = audio(10, 12_000);
        session.service.resolved.put(MASTER, url("master", MASTER, null, null));
        session.service.resolved.put(HIRES, url("hires", HIRES, null, null));
        session.service.files.put("master", new AudioHttpFailure(403, "media.invalid", "refused"));
        session.service.files.put("hires", hires);
        Pair<NeteaseApi.SongUrl, byte[]> stepped = session.play();
        check(Arrays.equals(stepped.getSecond(), hires) && session.service.counts(3, 0, 3), "a refused file is asked for once more, then the next tier");
        check(tier(stepped) == HIRES && stream(stepped).getRequested() == MASTER && stream(stepped).getFallback() == NeteaseFallback.NETWORK,
            "and the lower tier is explained by the failed download");
    }

    /** One game session: its memory limit, its clock and the answers NetEase would give it. */
    private static final class Session {
        final Service service = new Service();
        final long[] now;
        final String key, spare;
        final NeteaseAudioFetch fetch;

        Session(char name) { this(name, LIMIT, new long[] {0L}, null); }
        Session(char name, int limit) { this(name, limit, new long[] {0L}, null); }
        /** A second track in the same session shares its clock and its record of recent checks. */
        Session(char name, Session shared) { this(name, LIMIT, shared.now, shared.rechecks); }

        final NeteaseAudioFetch.Rechecks rechecks;

        private Session(char name, int limit, long[] now, NeteaseAudioFetch.Rechecks rechecks) {
            this.now = now;
            this.rechecks = rechecks != null ? rechecks : new NeteaseAudioFetch.Rechecks(() -> this.now[0]);
            key = String.join("", Collections.nCopies(64, String.valueOf(name)));
            spare = String.join("", Collections.nCopies(64, String.valueOf((char) (name + 1))));
            fetch = new NeteaseAudioFetch(service, limit, this.rechecks);
        }

        Pair<NeteaseApi.SongUrl, byte[]> play() {
            return fetch.fetch(1L, key, spare, MASTER, false, PLAYING);
        }

        void later(long millis) { now[0] += millis; }
    }

    private static final class Service implements NeteaseAudioFetch.Source {
        final Map<NeteaseQuality, NeteaseApi.SongUrl> resolved = new HashMap<>();
        final Map<String, Object> files = new HashMap<>();
        NeteasePlayback.Found better;
        RuntimeException refusal;
        NeteaseQuality checkedAbove;
        boolean checkedUnknown;
        int resolves, checks, downloads;

        boolean counts(int resolves, int checks, int downloads) {
            return this.resolves == resolves && this.checks == checks && this.downloads == downloads;
        }

        @Override public NeteaseApi.SongUrl resolve(NeteaseQuality tier) {
            resolves++;
            return resolved.get(tier);
        }

        @Override public NeteasePlayback.Found better(NeteaseQuality tier, NeteaseQuality cached) {
            checks++;
            checkedAbove = cached;
            checkedUnknown = cached == null;
            if (refusal != null) throw refusal;
            return better;
        }

        @Override public byte[] download(NeteaseApi.SongUrl url) {
            downloads++;
            Object file = files.get(url.getUrl().substring(url.getUrl().lastIndexOf('/') + 1));
            if (file instanceof RuntimeException) throw (RuntimeException) file;
            return (byte[]) file;
        }
    }

    private static NeteaseApi.SongUrl url(String name, NeteaseQuality actual, NeteaseQuality requested, NeteaseFallback why) {
        return new NeteaseApi.SongUrl("https://media.invalid/" + name, false, 0f, 0f, false,
            new NeteaseStream(actual, 900_000L, "flac", requested, why, 0L, 0L));
    }

    private static NeteasePlayback.Found found(NeteaseApi.SongUrl url, NeteaseFallback reason, boolean unreachable) {
        return new NeteasePlayback.Found(url, reason, 0L, 0L, unreachable, false);
    }

    /** 192 stereo samples of silence, a variable metadata block and one constant FLAC frame with valid CRCs. */
    static byte[] audio(int tag, int size) {
        ByteBuffer out = ByteBuffer.allocate(size);
        out.putInt(0x664c6143).putInt(34);
        out.putShort((short) 192).putShort((short) 192);
        out.position(18);
        out.putLong((44100L << 44) | (1L << 41) | (15L << 36) | 192L);
        out.position(42);
        out.putInt(0x82000000 | (size - 46 - 14)).putInt(0x444d4345).put((byte) tag);
        out.position(size - 14);
        out.putInt(0xfff81918).putShort((short) 0xed).putInt(0).putShort((short) 0).putShort((short) 0x9bba);
        return out.array();
    }

    private static NeteaseStream stream(Pair<NeteaseApi.SongUrl, byte[]> played) {
        return played.getFirst().getNeteaseStream();
    }

    private static NeteaseQuality tier(Pair<NeteaseApi.SongUrl, byte[]> played) {
        return stream(played).getQuality();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
