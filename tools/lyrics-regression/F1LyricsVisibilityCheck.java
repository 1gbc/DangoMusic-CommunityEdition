import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import dangomusicce.module.impls.music.LyricsModule;
import dangomusicce.module.impls.music.DynamicIslandModule;
import dangomusicce.module.impls.music.NeteaseMusicModule;
import dangomusicce.module.values.BooleanValue;
import dangomusicce.module.values.IntValue;
import dangomusicce.module.values.ModuleValue;

public final class F1LyricsVisibilityCheck {
    public static void main(String[] args) throws Exception {
        LyricsModule lyrics = new LyricsModule();
        // One switch covers 3D and cockpit lyrics; it keeps the old field name so saved values still load.
        BooleanValue lyricsToggle = toggle(lyrics, "worldWhileHudHidden");
        Method allowsWorld = method(LyricsModule.class, "allowsWorldLyrics");
        Method allowsCockpit = method(LyricsModule.class, "allowsCockpitLyrics");
        check(Arrays.stream(LyricsModule.class.getDeclaredFields()).noneMatch(f -> f.getName().equals("sideWhileHudHidden")),
            "the separate cockpit F1 switch is gone");

        check(lyricsToggle.get(), "lyrics stay visible with F1 by default");
        check(allows(allowsWorld, lyrics, true) && allows(allowsCockpit, lyrics, true),
            "F1 keeps both 3D and cockpit lyrics visible by default");
        lyricsToggle.set(false);
        check(!allows(allowsWorld, lyrics, true) && !allows(allowsCockpit, lyrics, true),
            "turning the switch off hides both lyric styles with F1");
        check(allows(allowsWorld, lyrics, false) && allows(allowsCockpit, lyrics, false),
            "the F1 preference doesn't affect rendering with the vanilla HUD visible");
        lyricsToggle.set(true);

        // Wall lyric style (STYLE_WALL = 4) persistence & toggleLyrics memory
        IntValue lyricStyle = (IntValue) fieldValue(lyrics, "lyricStyle");
        check(lyricStyle.getMaxRange() == 4, "lyricStyle includes STYLE_WALL = 4");
        Method wallVisible = noArgMethod(LyricsModule.class, "wallVisible");
        Method toggleLyrics = noArgMethod(LyricsModule.class, "toggleLyrics");
        lyricStyle.setValue(4);
        check((Boolean) wallVisible.invoke(lyrics), "lyricStyle=4 enables wallVisible");
        check(allows(allowsWorld, lyrics, true) && allows(allowsCockpit, lyrics, true),
            "F1 keeps wall lyrics visible when toggle is on");
        toggleLyrics.invoke(lyrics);
        check(lyricStyle.getValue() == 3, "toggleLyrics hides wall lyrics to STYLE_OFF");
        toggleLyrics.invoke(lyrics);
        check(lyricStyle.getValue() == 4 && (Boolean) wallVisible.invoke(lyrics),
            "toggleLyrics restores STYLE_WALL = 4 from styleBeforeOff");

        // Arbitrary multi-mode combinations (WALL + COCKPIT, WALL + WORLD + COCKPIT, GRAVITY_RAIN) & toggleLyrics restoration
        Method worldVisible = noArgMethod(LyricsModule.class, "worldVisible");
        Method sideVisible = noArgMethod(LyricsModule.class, "sideVisible");
        Method rainVisible = noArgMethod(LyricsModule.class, "rainVisible");
        Method lyricsHidden = noArgMethod(LyricsModule.class, "lyricsHidden");
        Method toggleMode = Arrays.stream(LyricsModule.class.getDeclaredMethods())
            .filter(it -> it.getName().split("\\$", 2)[0].equals("toggleMode"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing toggleMode"));
        toggleMode.setAccessible(true);
        Method clearModes = noArgMethod(LyricsModule.class, "clearModes");
        Class<?> lyricModeClass = LyricsModule.LyricMode.class;
        Object wallEnum = Enum.valueOf(lyricModeClass.asSubclass(Enum.class), "WALL");
        Object worldEnum = Enum.valueOf(lyricModeClass.asSubclass(Enum.class), "WORLD");
        Object cockpitEnum = Enum.valueOf(lyricModeClass.asSubclass(Enum.class), "COCKPIT");
        Object rainEnum = Enum.valueOf(lyricModeClass.asSubclass(Enum.class), "GRAVITY_RAIN");

        clearModes.invoke(lyrics);
        check(!(Boolean) wallVisible.invoke(lyrics) && !(Boolean) worldVisible.invoke(lyrics)
                && !(Boolean) sideVisible.invoke(lyrics) && !(Boolean) rainVisible.invoke(lyrics),
            "clearModes turns off all lyric modes");
        toggleMode.invoke(lyrics, rainEnum);
        check((Boolean) rainVisible.invoke(lyrics) && !(Boolean) wallVisible.invoke(lyrics),
            "GRAVITY_RAIN standalone mode works");
        toggleMode.invoke(lyrics, wallEnum);
        check((Boolean) wallVisible.invoke(lyrics) && (Boolean) rainVisible.invoke(lyrics),
            "GRAVITY_RAIN + WALL combination works");
        toggleMode.invoke(lyrics, worldEnum);
        toggleMode.invoke(lyrics, cockpitEnum);
        check((Boolean) wallVisible.invoke(lyrics) && (Boolean) worldVisible.invoke(lyrics)
                && (Boolean) sideVisible.invoke(lyrics) && (Boolean) rainVisible.invoke(lyrics),
            "Four-mode combination works");
        toggleLyrics.invoke(lyrics);
        check(!(Boolean) wallVisible.invoke(lyrics) && !(Boolean) worldVisible.invoke(lyrics)
                && !(Boolean) sideVisible.invoke(lyrics) && !(Boolean) rainVisible.invoke(lyrics),
            "toggleLyrics hides four-mode combination cleanly");
        toggleLyrics.invoke(lyrics);
        check((Boolean) wallVisible.invoke(lyrics) && (Boolean) worldVisible.invoke(lyrics)
                && (Boolean) sideVisible.invoke(lyrics) && (Boolean) rainVisible.invoke(lyrics),
            "toggleLyrics restores exact four-mode combination");
        clearModes.invoke(lyrics);
        lyrics.setEnabled(true);
        check((Boolean) lyricsHidden.invoke(lyrics), "clearModes leaves lyricsHidden = true");
        lyrics.setEnabled(false);

        lyricStyle.setValue(0);

        DynamicIslandModule island = new DynamicIslandModule();
        NeteaseMusicModule player = new NeteaseMusicModule();
        BooleanValue islandToggle = toggle(island, "islandWhileHudHidden");
        BooleanValue requestsToggle = toggle(player, "requestHudWhileHidden");
        Method allowsIsland = method(DynamicIslandModule.class, "allowsIslandHud");
        Method allowsRequests = method(NeteaseMusicModule.class, "allowsRequestHud");
        check(!islandToggle.get() && !requestsToggle.get(), "both HUD cards remain hidden by default");
        check(!allows(allowsIsland, island, true) && !allows(allowsRequests, player, true),
            "both card switches govern rendering when F1 hides the HUD");
        islandToggle.set(true);
        check(allows(allowsIsland, island, true) && !allows(allowsRequests, player, true),
            "the island can show while the request card stays hidden");
        islandToggle.set(false);
        requestsToggle.set(true);
        check(!allows(allowsIsland, island, true) && allows(allowsRequests, player, true),
            "the request card can show while the island stays hidden");
        check(allows(allowsIsland, island, false) && allows(allowsRequests, player, false),
            "normal HUD rendering ignores both F1 options");

        System.out.println("F1 visibility defaults, persistence fields and controls passed for lyrics, the island and the request card.");
    }

    private static BooleanValue toggle(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        ModuleValue option = field.getAnnotation(ModuleValue.class);
        check(option != null && option.persistent(), "visibility toggle is a saved setting");
        return (BooleanValue) field.get(owner);
    }

    private static Object fieldValue(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        ModuleValue option = field.getAnnotation(ModuleValue.class);
        check(option != null && option.persistent(), name + " is a saved setting");
        return field.get(owner);
    }

    private static Method noArgMethod(Class<?> owner, String name) {
        Method m = Arrays.stream(owner.getDeclaredMethods())
            .filter(it -> it.getName().split("\\$", 2)[0].equals(name) && it.getParameterCount() == 0)
            .findFirst().orElseThrow(() -> new AssertionError("Missing method: " + name));
        m.setAccessible(true);
        return m;
    }

    private static Method method(Class<?> owner, String name) {
        return Arrays.stream(owner.getMethods())
            .filter(m -> m.getName().split("\\$", 2)[0].equals(name))
            .filter(m -> Arrays.equals(m.getParameterTypes(), new Class<?>[]{boolean.class}))
            .findFirst().orElseThrow(() -> new AssertionError("Missing F1 visibility gate: " + name));
    }

    private static boolean allows(Method method, Object owner, boolean hidden) throws Exception {
        return (Boolean) method.invoke(owner, hidden);
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
