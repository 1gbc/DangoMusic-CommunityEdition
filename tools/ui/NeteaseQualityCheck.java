import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dangomusicce.i18n.I18n;
import dangomusicce.music.AudioLimits;
import dangomusicce.music.AudioPace;
import dangomusicce.music.FlacReader;
import dangomusicce.music.NeteaseApi;
import dangomusicce.music.NeteaseFallback;
import dangomusicce.music.NeteasePlayback;
import dangomusicce.music.NeteaseQuality;
import dangomusicce.music.NeteaseQualityKt;
import dangomusicce.music.NeteaseStream;
import kotlin.jvm.functions.Function2;

/** The NetEase quality ladder, the size limit behind it, download timing and the text that explains a lower tier. */
public final class NeteaseQualityCheck {
    private static final long MIB = 1024L * 1024L;
    private static final long GIB = 1024L * MIB;
    private static final long SECOND = 1_000_000_000L;
    private static final long SONG = 123456L;
    private static final List<Long> NO_ALIASES = Collections.emptyList();

    public static void main(String[] args) {
        savedOrder();
        limitFollowsTheHeap();
        oversizedTierIsSkippedWithItsSize();
        serviceAnswersWithALowerTier();
        itemErrorsDoNotSettleAsMissingAudio();
        timeoutFallsToTheNextTier();
        unknownLevelPlaysWithoutALabel();
        unsupportedContainer();
        checkAsksOnlyAboveTheCachedTier();
        noticeSaysOnlyWhatIsKnown();
        largeDownloadsGetTimeButMustKeepMoving();
        System.out.println("NetEase tiers follow the heap limit and explain every lower result.");
    }

    /** Settings store the ordinal, so a new or moved entry would silently change what players selected. */
    private static void savedOrder() {
        List<String> ids = new ArrayList<>();
        for (NeteaseQuality quality : NeteaseQuality.values()) ids.add(quality.getId());
        check(ids.equals(Arrays.asList("standard", "higher", "exhigh", "lossless", "hires", "jymaster")),
            "saved quality ordinals keep their meaning");
    }

    private static void limitFollowsTheHeap() {
        check(AudioLimits.trackBytes(512 * MIB) == 64 * MIB && AudioLimits.trackBytes(2 * GIB) == 64 * MIB,
            "small heaps keep the 64 MiB limit");
        check(AudioLimits.trackBytes(4 * GIB) == 128 * MIB && AudioLimits.trackBytes(6 * GIB) == 192 * MIB,
            "larger heaps allow a thirty-second of their size");
        check(AudioLimits.trackBytes(8 * GIB) == 255 * MIB && AudioLimits.trackBytes(64 * GIB) == 255 * MIB
            && AudioLimits.trackBytes(Long.MAX_VALUE) == 255 * MIB, "the limit stops at the ceiling");
        check(AudioLimits.CEILING <= FlacReader.MAX_BYTES, "the ceiling stays inside the FLAC reader's range");
        check(AudioLimits.trackBytes(8 * GIB, true) == 64 * MIB, "Android keeps the 64 MiB limit");
        // The playing track, the preloaded next one and a song request being cached can be alive together.
        for (long heap = 2 * GIB; heap <= 32 * GIB; heap += GIB / 2) {
            check(3 * AudioLimits.trackBytes(heap) <= heap / 10, "three tracks stay under a tenth of a " + heap / MIB + " MiB heap");
        }
        check(AudioLimits.INSTANCE.getTrackBytes() >= 64 * MIB && AudioLimits.INSTANCE.getTrackBytes() <= AudioLimits.CEILING,
            "this session has a limit in range");
    }

    private static void oversizedTierIsSkippedWithItsSize() {
        Service service = new Service()
            .answer("jymaster", row("jymaster", "flac", 150 * MIB))
            .answer("hires", row("hires", "flac", 80 * MIB))
            .answer("lossless", row("lossless", "flac", 30 * MIB));
        NeteaseStream small = new NeteasePlayback(service, true, 64 * MIB).resolve(SONG, NO_ALIASES, NeteaseQuality.MASTER).getNeteaseStream();
        check(service.asked.equals(Arrays.asList("jymaster/flac", "hires/flac", "lossless/flac")), "tiers are tried from the top: " + service.asked);
        check(small.getQuality() == NeteaseQuality.LOSSLESS, "files over the limit are passed over");
        check(small.getRequested() == NeteaseQuality.MASTER && small.getFallback() == NeteaseFallback.TOO_LARGE
            && small.getSkippedBytes() == 150 * MIB && small.getLimitBytes() == 64 * MIB,
            "the result carries the size of the requested tier and the limit");

        service.asked.clear();
        NeteaseStream roomy = new NeteasePlayback(service, true, 192 * MIB).resolve(SONG, NO_ALIASES, NeteaseQuality.MASTER).getNeteaseStream();
        check(roomy.getQuality() == NeteaseQuality.MASTER && service.asked.equals(Collections.singletonList("jymaster/flac")),
            "a Master file plays when the heap allows it");
        check(roomy.getRequested() == null && roomy.getFallback() == null, "the requested tier needs no explanation");

        service.asked.clear();
        NeteaseStream middle = new NeteasePlayback(service, true, 128 * MIB).resolve(SONG, NO_ALIASES, NeteaseQuality.MASTER).getNeteaseStream();
        check(middle.getQuality() == NeteaseQuality.HIRES && middle.getFallback() == NeteaseFallback.TOO_LARGE
            && middle.getSkippedBytes() == 150 * MIB, "only the tiers that do not fit are skipped");
    }

    private static void serviceAnswersWithALowerTier() {
        Service service = new Service().answer("jymaster", row("lossless", "flac", 30 * MIB));
        NeteaseStream stream = new NeteasePlayback(service, true, 192 * MIB).resolve(SONG, NO_ALIASES, NeteaseQuality.MASTER).getNeteaseStream();
        check(service.asked.size() == 1, "the service's own choice ends the walk");
        check(stream.getQuality() == NeteaseQuality.LOSSLESS && stream.getRequested() == NeteaseQuality.MASTER
            && stream.getFallback() == NeteaseFallback.LOWER_TIER, "a direct downgrade is distinct from a missing stream");
    }

    private static void itemErrorsDoNotSettleAsMissingAudio() {
        JsonObject failed = row("jymaster", "flac", 0);
        failed.addProperty("code", 503);
        failed.remove("url");
        Service service = new Service().answer("jymaster", failed).answer("hires", row("lossless", "flac", 41636683));
        NeteasePlayback.Found found = new NeteasePlayback(service, true, 255 * MIB)
            .better(SONG, NO_ALIASES, NeteaseQuality.MASTER, NeteaseQuality.LOSSLESS);
        check(found.getUnreachable() && found.getReason() == NeteaseFallback.NETWORK, "an item error is a transient service failure");
        check(found.getUrl().getExpectedBytes() == 41636683L, "labelling a lower stream retains the expected file length");
    }

    private static void timeoutFallsToTheNextTier() {
        Service service = new Service()
            .answer("jymaster", new SocketTimeoutException())
            .answer("hires", row("hires", "flac", 80 * MIB));
        NeteasePlayback playback = new NeteasePlayback(service, true, 192 * MIB);
        NeteaseStream stream = playback.resolve(SONG, NO_ALIASES, NeteaseQuality.MASTER).getNeteaseStream();
        check(stream.getQuality() == NeteaseQuality.HIRES && stream.getFallback() == NeteaseFallback.NETWORK
            && stream.getRequested() == NeteaseQuality.MASTER, "a timeout is reported as a network problem");
        NeteasePlayback.Found found = playback.better(SONG, NO_ALIASES, NeteaseQuality.MASTER, NeteaseQuality.LOSSLESS);
        check(found.getUnreachable(), "a failed request leaves the answer open");
    }

    private static void unknownLevelPlaysWithoutALabel() {
        Service service = new Service().answer("jymaster", row("jyeffect", "flac", 60 * MIB));
        NeteaseApi.SongUrl url = new NeteasePlayback(service, true, 192 * MIB).resolve(SONG, NO_ALIASES, NeteaseQuality.MASTER);
        NeteaseStream stream = url.getNeteaseStream();
        check(!url.getTrialOnly() && stream.getQuality() == null && stream.getBitrate() == 999000L && stream.getFormat().equals("flac"),
            "a level this client does not know still plays");
        check(stream.getRequested() == NeteaseQuality.MASTER && stream.getFallback() == NeteaseFallback.UNKNOWN_TIER,
            "and is not mistaken for the requested tier");
    }

    private static void unsupportedContainer() {
        Service service = new Service()
            .answer("jymaster", row("jymaster", "mp4", 60 * MIB))
            .answer("hires", row("hires", "flac", 60 * MIB));
        NeteaseStream stream = new NeteasePlayback(service, true, 192 * MIB).resolve(SONG, NO_ALIASES, NeteaseQuality.MASTER).getNeteaseStream();
        check(stream.getQuality() == NeteaseQuality.HIRES && stream.getFallback() == NeteaseFallback.FORMAT,
            "a container the player cannot decode is reported as a format problem");
    }

    private static void checkAsksOnlyAboveTheCachedTier() {
        Service service = new Service()
            .answer("jymaster", row("jymaster", "flac", 150 * MIB))
            .answer("hires", row("hires", "flac", 80 * MIB))
            .answer("lossless", row("lossless", "flac", 30 * MIB));
        NeteasePlayback.Found none = new NeteasePlayback(service, true, 64 * MIB)
            .better(SONG, NO_ALIASES, NeteaseQuality.MASTER, NeteaseQuality.LOSSLESS);
        check(service.asked.equals(Arrays.asList("jymaster/flac", "hires/flac")), "the cached tier and the legacy endpoint are not asked: " + service.asked);
        check(none.getUrl() == null && none.getReason() == NeteaseFallback.TOO_LARGE && none.getSkippedBytes() == 150 * MIB
            && none.getLimitBytes() == 64 * MIB && !none.getUnreachable(), "nothing better fits, and the answer is final");

        service.asked.clear();
        NeteasePlayback.Found hires = new NeteasePlayback(service, true, 128 * MIB)
            .better(SONG, NO_ALIASES, NeteaseQuality.MASTER, NeteaseQuality.LOSSLESS);
        check(hires.getUrl().getNeteaseStream().getQuality() == NeteaseQuality.HIRES, "a tier between the two is found");

        service.asked.clear();
        new NeteasePlayback(service, true, 64 * MIB).better(SONG, NO_ALIASES, NeteaseQuality.MASTER, null);
        check(service.asked.equals(Collections.singletonList("jymaster/flac")), "an unknown cached tier is only compared with the requested one");
    }

    private static void noticeSaysOnlyWhatIsKnown() {
        NeteaseStream large = stream(NeteaseFallback.TOO_LARGE, 150 * MIB, 128 * MIB);
        NeteaseStream edge = stream(NeteaseFallback.TOO_LARGE, 128 * MIB + 1, 128 * MIB);
        NeteaseStream ceiling = stream(NeteaseFallback.TOO_LARGE, 300 * MIB, AudioLimits.CEILING);
        int language = I18n.INSTANCE.getLanguage();
        try {
            I18n.INSTANCE.setLanguage(I18n.ENGLISH);
            check("Master is 150 MB; the game's memory allows 128 MB".equals(NeteaseQualityKt.fallbackNotice(large)), "English size notice");
            check("Master is 129 MB; the game's memory allows 128 MB".equals(NeteaseQualityKt.fallbackNotice(edge)), "sizes never round to the limit");
            check("Master is 300 MB; this player loads at most 255 MB".equals(NeteaseQualityKt.fallbackNotice(ceiling)),
                "memory is not blamed once more of it would not help");
            check("NetEase did not offer Master for this account or track".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.NOT_OFFERED, 0, 0))),
                "the service does not say whether the account or the track is the reason");
            check("Network or service error while requesting Master".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.NETWORK, 0, 0))), "English network notice");
            check("Master came in an audio format this player cannot play".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.FORMAT, 0, 0))), "English format notice");

            I18n.INSTANCE.setLanguage(I18n.CHINESE);
            check("超清母带文件 150 MB，游戏当前的内存只能载入 128 MB".equals(NeteaseQualityKt.fallbackNotice(large)), "Chinese size notice");
            check("超清母带文件 300 MB，本播放器最多载入 255 MB".equals(NeteaseQualityKt.fallbackNotice(ceiling)), "Chinese ceiling notice");
            check("网易云没有为此账号或这首歌提供超清母带".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.NOT_OFFERED, 0, 0))), "Chinese service notice");
            check("请求超清母带时，网易云直接返回了较低音质".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.LOWER_TIER, 0, 0))), "Chinese direct downgrade");
            check("请求超清母带时，网易云返回的音质标记无法识别".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.UNKNOWN_TIER, 0, 0))), "Chinese unknown tier");
            check("请求超清母带时网络或服务出错".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.NETWORK, 0, 0))), "Chinese network notice");
            check("超清母带的音频格式本播放器暂不支持".equals(NeteaseQualityKt.fallbackNotice(stream(NeteaseFallback.FORMAT, 0, 0))), "Chinese format notice");
            check(NeteaseQualityKt.fallbackNotice(new NeteaseStream(NeteaseQuality.MASTER, 4_000_000L, "flac")) == null,
                "the requested tier has no notice");
        } finally {
            I18n.INSTANCE.setLanguage(language);
        }
    }

    private static void largeDownloadsGetTimeButMustKeepMoving() {
        long base = 75 * SECOND;
        long pace = AudioPace.BYTES_PER_SECOND;

        AudioPace small = new AudioPace(base, 0L);
        small.expect(30 * MIB, 0L);
        check(!small.expired(base - 1, 0L) && small.expired(base, 30 * MIB - 1), "files up to 64 MiB keep the 75 second limit");

        // 192 MiB is three times the old limit: 75 seconds, plus 150 for the part beyond 64 MiB.
        AudioPace large = new AudioPace(base, 0L);
        large.expect(192 * MIB, 0L);
        boolean cut = false;
        for (long second = 1; second < 225 && !cut; second++) cut = large.expired(second * SECOND, second * pace);
        check(!cut, "a 192 MiB file arriving at the old pace is not cut off");
        check(large.expired(225 * SECOND, 192 * MIB - 1), "but its allowance still ends");

        AudioPace stalled = new AudioPace(base, 0L);
        stalled.expect(192 * MIB, 0L);
        long failedAt = -1;
        for (long second = 1; second < 225 && failedAt < 0; second++) {
            // Full pace for a minute, then the transfer all but stops.
            long received = Math.min(second, 60) * pace + Math.max(0, second - 60) * 1024L;
            if (stalled.expired(second * SECOND, received)) failedAt = second;
        }
        check(failedAt > 75 && failedAt <= 75 + 2 * 20, "a stalled large download fails soon after the fixed part: " + failedAt);

        AudioPace slowStart = new AudioPace(base, 0L);
        slowStart.expect(192 * MIB, 0L);
        boolean early = false;
        for (long second = 1; second <= 75 && !early; second++) early = slowStart.expired(second * SECOND - 1, second * 1024L);
        check(!early, "the first 75 seconds are judged as before");

        AudioPace restarted = new AudioPace(base, 0L);
        restarted.expect(192 * MIB, 0L);
        check(!restarted.expired(80 * SECOND, 80 * pace), "on pace before the transfer starts over");
        restarted.expect(192 * MIB, 81 * SECOND);
        check(!restarted.expired(100 * SECOND, 19 * pace), "starting over from the first byte is not taken for a stall");
    }

    private static NeteaseStream stream(NeteaseFallback why, long skipped, long limit) {
        return new NeteaseStream(NeteaseQuality.LOSSLESS, 900_000L, "flac", NeteaseQuality.MASTER, why, skipped, limit);
    }

    private static JsonObject row(String level, String type, long size) {
        JsonObject row = new JsonObject();
        row.addProperty("id", SONG);
        row.addProperty("code", 200);
        row.addProperty("url", "https://media.invalid/" + level + "." + type);
        row.addProperty("type", type);
        row.addProperty("level", level);
        row.addProperty("br", 999000);
        row.addProperty("size", size);
        return row;
    }

    /** Stands in for the playback endpoint. Each level has one answer: a row, an error, or no row at all. */
    private static final class Service implements Function2<String, JsonObject, JsonObject> {
        final Map<String, Object> answers = new HashMap<>();
        final List<String> asked = new ArrayList<>();

        Service answer(String level, Object answer) {
            answers.put(level, answer);
            return this;
        }

        @Override public JsonObject invoke(String stage, JsonObject body) {
            String level = stage.equals("legacy") ? "legacy" : body.get("level").getAsString();
            asked.add(body.has("encodeType") ? level + "/" + body.get("encodeType").getAsString() : level);
            Object answer = answers.get(level);
            if (answer instanceof Throwable) throw NeteaseQualityCheck.<RuntimeException>unchecked((Throwable) answer);
            JsonObject root = new JsonObject();
            root.addProperty("code", 200);
            JsonArray data = new JsonArray();
            if (answer != null) data.add((JsonObject) answer);
            root.add("data", data);
            return root;
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> E unchecked(Throwable error) throws E {
        throw (E) error;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
