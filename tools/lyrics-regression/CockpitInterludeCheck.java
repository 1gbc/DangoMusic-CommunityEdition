import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import dangomusicce.*;
import dangomusicce.gfx.*;
import dangomusicce.lyrics.*;
import dangomusicce.module.impls.music.*;
import dangomusicce.platform.Platform;

/** The cockpit list stays on screen through interludes and the outro. World lyrics still clear there. */
public class CockpitInterludeCheck {
    static final String KEY = "cockpit-check";
    static boolean chatOpen;

    static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }

    static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name); f.setAccessible(true); return f;
    }

    static Method method(Class<?> type, String name) {
        // Kotlin appends the module name to internal functions.
        Method found = Arrays.stream(type.getDeclaredMethods())
            .filter(m -> (m.getName().equals(name) || m.getName().startsWith(name + "$")) && !m.isSynthetic())
            .findFirst().orElseThrow(() -> new AssertionError("No method " + name));
        found.setAccessible(true);
        return found;
    }

    /** Answers the listed getters and returns zero, false or null for everything else. */
    static <T> T fake(Class<T> type, Map<String, java.util.function.Supplier<Object>> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            var answer = answers.get(m.getName());
            if (answer != null) return answer.get();
            return m.getReturnType() == void.class ? null : Array.get(Array.newInstance(m.getReturnType(), 1), 0);
        }));
    }

    static LyricLine plain(long at, String text) { return new LyricLine(at, text, null, null, null); }

    static LyricLine timed(long at, String text, long durationMs) {
        return new LyricLine(at, text, List.of(new LyricWord(at, durationMs, text)), null, null);
    }

    final LyricsModule module = new LyricsModule();
    final Object side;
    final Method draw = method(LyricsModule.class, "drawSide");
    final Object song;

    CockpitInterludeCheck() throws Exception {
        side = field(LyricsModule.class, "side").get(module);
        method(LyricsModule.class, "setActiveModes").invoke(module, Set.of(LyricsModule.LyricMode.COCKPIT));
        var nowPlaying = Class.forName(LyricsModule.class.getName() + "$NowPlaying").getDeclaredConstructors()[0];
        nowPlaying.setAccessible(true);
        song = nowPlaying.newInstance(new dangomusicce.music.NeteaseTrack(1, "Song", List.of("Artist"), 0, "",
            dangomusicce.music.MusicSource.APPLE, KEY), true);
        field(LyricsModule.class, "currentKey").set(module, KEY);
    }

    /** Runs half a second of frames at [positionMs] and returns the last frame given to the list. */
    Object frameAt(List<LyricLine> lines, long positionMs) throws Exception {
        @SuppressWarnings("unchecked")
        var cache = (Map<String, Object>) field(LyricsModule.class, "cache").get(module);
        if (!(cache.get(KEY) instanceof Lyrics old) || !old.getLines().equals(lines)) cache.put(KEY, new Lyrics(lines, "test"));
        field(LyricsModule.class, "songPos").setDouble(module, positionMs);
        for (int i = 0; i < 60; i++) {
            field(side.getClass(), "lastNanos").setLong(side, System.nanoTime() - 16_000_000L);
            draw.invoke(module, null, song);
        }
        return field(side.getClass(), "last").get(side);
    }

    float opacity() throws Exception { return field(side.getClass(), "appear").getFloat(side); }

    void staysThrough(String what, List<LyricLine> lines, long positionMs, int expectedIndex) throws Exception {
        var state = new WallInterludeDetector(lines, 0L).resolve(positionMs);
        check(state instanceof WallSongState.Interlude, what + ": the sample position must be an interlude, was " + state);
        Object frame = frameAt(lines, positionMs);
        check(opacity() > 0.9f, what + ": the cockpit list must stay visible, opacity " + opacity());
        check(field(frame.getClass(), "index").getInt(frame) == expectedIndex, what + ": the list must rest on line " + expectedIndex);
        var world = method(LyricsModule.class, "worldIndexAt");
        check((int) world.invoke(module, new Lyrics(lines, "test"), positionMs, false) == -1, what + ": world lyrics must still clear");
    }

    public static void main(String[] args) throws Exception {
        var glass = fake(GlassTextPass.class, Map.of());
        var text = fake(TextCanvas.class, Map.of());
        field(DangoClient.class, "gfx").set(null, fake(Gfx.class, Map.of("getText", () -> text, "getGlassText", () -> glass)));
        Path config = Files.createTempDirectory(Path.of(args[0]), "cockpit-");
        DangoMusic.start(fake(Platform.class, Map.of("getConfigDir", () -> config, "getWindowWidth", () -> 1280,
            "getWindowHeight", () -> 800, "getChatOpen", () -> chatOpen)), List.of());

        var words = List.of(timed(1_000, "first", 1_000), timed(12_000, "second", 1_000));
        var blank = List.of(plain(1_000, "first"), plain(4_000, ""), plain(20_000, "second"));
        var verses = new ArrayList<LyricLine>();
        for (int i = 0; i < 8; i++) verses.add(plain(1_000 + i * 3_000L, "sung line " + i));
        verses.add(plain(60_000, "after the solo"));

        var list = new CockpitInterludeCheck();
        list.frameAt(words, 1_500);
        check(list.opacity() > 0.9f, "The list is visible while a line is sung");
        list.staysThrough("Timed gap", words, 6_000, 0);
        list.staysThrough("Outro", words, 90_000, 1);
        list.staysThrough("Blank line", blank, 10_000, 0);
        list.staysThrough("Plain gap", verses, 45_000, 7);

        var intro = List.of(plain(0, ""), plain(8_000, "first"), plain(11_000, "second"));
        list.staysThrough("Blank intro", intro, 4_000, -1);

        chatOpen = true;
        list.frameAt(words, 6_000);
        check(list.opacity() < 0.1f, "The list still fades while chat is open");
        chatOpen = false;
        list.frameAt(words, 6_000);
        check(list.opacity() > 0.9f, "The list returns when chat closes during an interlude");
        method(LyricsModule.class, "setActiveModes").invoke(list.module, Set.of());
        list.frameAt(words, 6_000);
        check(list.opacity() < 0.1f, "Turning cockpit lyrics off still hides the list");
        System.out.println("Cockpit lyrics stay visible through interludes and the outro.");
    }
}
