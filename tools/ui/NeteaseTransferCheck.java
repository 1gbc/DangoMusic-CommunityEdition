import com.google.gson.JsonObject;
import dangomusicce.music.AudioLimits;
import dangomusicce.music.NeteaseApi;
import dangomusicce.music.NeteaseDiskCache;
import dangomusicce.music.NeteaseFallback;
import dangomusicce.music.NeteasePlayerRequest;
import dangomusicce.music.NeteaseQuality;
import dangomusicce.music.NeteaseStream;
import dangomusicce.music.NeteaseTrack;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import kotlin.Pair;
import kotlin.Unit;

/** Exercise the real request, transport and disk paths with synthetic responses only. */
public final class NeteaseTransferCheck {
    private static final NeteaseApi API = NeteaseApi.INSTANCE;
    private static final NeteaseDiskCache CACHE = NeteaseDiskCache.INSTANCE;
    private static final NeteaseQuality MASTER = NeteaseQuality.MASTER;
    private static final NeteaseQuality LOSSLESS = NeteaseQuality.LOSSLESS;
    private static final byte[] MASTER_FILE = NeteaseCacheCheck.audio(31, 24_000);
    private static final byte[] LOWER_FILE = NeteaseCacheCheck.audio(32, 18_000);
    private static final int LIMIT = AudioLimits.INSTANCE.getTrackBytes();
    private static long id = 3_000_000_000L;
    private static int requests, files, percent;
    private enum Case { NORMAL, RECHECK, HEADER_LIMIT, BODY_LIMIT, RESUME, NO_LENGTH }
    private static Case test;

    public static void main(String[] args) throws Exception {
        check(CACHE.getDirectory().normalize().startsWith(Path.of(args[0]).toAbsolutePath().normalize()), "isolated cache");
        URL.setURLStreamHandlerFactory(protocol -> {
            if (!protocol.equals("https") && !protocol.equals("http")) return null;
            return new URLStreamHandler() {
                @Override protected URLConnection openConnection(URL url) { return new OfflineConnection(url); }
            };
        });
        // This JVM is disposable. Never load a real game session or send a network request.
        field("cachedCookie").set(null, "fixture=local");
        field("cookieLoaded").setBoolean(null, true);
        for (Case c : Case.values()) run(c);
        NeteasePlayerRequest.INSTANCE.cloudLyric(new JsonObject(), "");
        System.out.println("PC playback headers, cache upgrades, unknown lengths, size fallback and range resume passed.");
    }

    private static Field field(String name) throws Exception {
        Field field = NeteaseApi.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void run(Case c) {
        test = c;
        id++;
        percent = -1;
        requests = files = 0;
        NeteaseTrack track = new NeteaseTrack(id, "silence", Collections.emptyList(), 1000L, "");
        if (c == Case.RECHECK) {
            String key = CACHE.key$core(id, MASTER, "", false);
            NeteaseApi.SongUrl old = new NeteaseApi.SongUrl("", false, 0f, 0f, false, new NeteaseStream(LOSSLESS, 900_000L, "flac"));
            CACHE.write$core(key, old, LOWER_FILE, CACHE.getGeneration$core());
        }
        Pair<NeteaseApi.SongUrl, byte[]> got = API.downloadTrack$core(track, MASTER, () -> true, 75L, false, value -> {
            percent = value;
            return Unit.INSTANCE;
        });
        boolean lower = c == Case.HEADER_LIMIT || c == Case.BODY_LIMIT;
        check(got != null && Arrays.equals(got.getSecond(), lower ? LOWER_FILE : MASTER_FILE), "correct bytes");
        NeteaseStream stream = got.getFirst().getNeteaseStream();
        check(stream.getQuality() == (lower ? LOSSLESS : MASTER), "actual tier");
        check(requests == (lower ? 2 : 1) && files == (lower || c == Case.RESUME ? 2 : 1), "bounded requests");
        if (lower) check(stream.getFallback() == NeteaseFallback.TOO_LARGE && stream.getLimitBytes() == LIMIT, "preserve size reason");
        else if (c != Case.NO_LENGTH) check(percent == 100, "JSON size drives progress without HTTP length");
        if (c == Case.RECHECK) {
            check(API.cacheRequestedAudio$core(track, MASTER, () -> true), "upgraded cache is ready");
            check(requests == 1 && files == 1, "replay does not download again");
        }
    }

    private static class OfflineConnection extends HttpURLConnection {
        final boolean player, lyric, oversized, resumed;
        final byte[] response;

        OfflineConnection(URL url) {
            super(url);
            player = url.getPath().equals("/eapi/song/enhance/player/url/v1");
            lyric = url.getPath().equals("/eapi/cloud/lyric/get");
            check(url.getHost().equals(player || lyric ? "interface.music.163.com" : "media.invalid"), "unexpected host");
            if (player) requests++;
            if (!player && !lyric) files++;
            boolean lower = requests == 2;
            oversized = !player && !lyric && !lower;
            resumed = !player && !lyric && test == Case.RESUME && files == 2;
            byte[] file = lower ? LOWER_FILE : MASTER_FILE;
            int size = test == Case.NO_LENGTH || (!lower && test == Case.BODY_LIMIT) ? 0 : file.length;
            String metadata = "{\"code\":200,\"data\":[{\"id\":" + id + ",\"code\":200,\"type\":\"flac\",\"level\":\""
                + (lower ? "lossless" : "jymaster") + "\",\"size\":" + size + ",\"url\":\"https://media.invalid/file\"}]}";
            response = player || lyric ? metadata.getBytes(StandardCharsets.UTF_8) : file;
        }

        @Override public int getResponseCode() {
            if (player) check("fixture=local; os=pc; appver=3.1.43".equals(getRequestProperty("Cookie")), "PC playback version");
            else if (lyric) check("os=pc; appver=2.10.13".equals(getRequestProperty("Cookie")), "cloud lyrics are unchanged");
            else check(getRequestProperty("Cookie") == null, "media hosts do not receive session cookies");
            if (resumed) check("bytes=12000-".equals(getRequestProperty("Range")), "resume at actual offset");
            return resumed ? 206 : 200;
        }
        @Override public long getContentLengthLong() {
            if (test == Case.HEADER_LIMIT && oversized) return LIMIT + 1L;
            return -1L;
        }
        @Override public String getHeaderField(String name) {
            return resumed && name.equals("Content-Range") ? "bytes 12000-23999/24000" : null;
        }
        @Override public InputStream getInputStream() {
            if (test == Case.HEADER_LIMIT && oversized) throw new AssertionError("oversized body should not be read");
            if (test == Case.BODY_LIMIT && oversized) return new InputStream() {
                int left = LIMIT + 1;
                @Override public int read() { throw new AssertionError(); }
                @Override public int read(byte[] buffer, int off, int count) {
                    if (left == 0) return -1;
                    int n = Math.min(count, left);
                    left -= n;
                    return n;
                }
            };
            if (test == Case.RESUME && !player && !lyric) return new ByteArrayInputStream(response, resumed ? 12000 : 0, 12000);
            return new ByteArrayInputStream(response);
        }
        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(test + ": " + message);
    }
}
