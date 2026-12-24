import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import dangomusicce.DangoClient;
import dangomusicce.DangoMusic;
import dangomusicce.gfx.CjkRun;
import dangomusicce.gfx.Gfx;
import dangomusicce.gfx.GuiCanvas;
import dangomusicce.i18n.I18n;
import dangomusicce.module.impls.music.NeteaseMusicModule;
import dangomusicce.module.values.IntValue;
import dangomusicce.music.MusicPlayer;
import dangomusicce.music.MusicScreen;
import dangomusicce.music.MusicSource;
import dangomusicce.music.MusicSources;
import dangomusicce.music.NeteaseFallback;
import dangomusicce.music.NeteaseQuality;
import dangomusicce.music.NeteaseStream;
import dangomusicce.musicui.PlayerBar;
import dangomusicce.musicui.PopupMotion;
import dangomusicce.musicui.ScreenState;
import dangomusicce.musicui.Ui;
import dangomusicce.platform.Platform;
import dangomusicce.ui.LayoutBounds;

/** The line that explains a lower tier grows the quality menu upwards and leaves its rows where they were. */
public final class QualityMenuCheck {
    private static final float PLAIN_HEIGHT = 92f + 6 * 30f + 8f;
    private static final List<Object[]> drawn = new ArrayList<>();
    private static Ui ui;
    private static PlayerBar bar;
    private static Method drawMenu;

    public static void main(String[] args) throws Exception {
        Path config = Files.createTempDirectory(Paths.get(args[0]), "quality-menu-");
        DangoMusic.start(proxy(Platform.class, (p, m, a) -> {
            if (m.getName().equals("getConfigDir")) return config;
            if (m.getName().equals("getWindowHeight")) return 800;
            return zero(m.getReturnType());
        }), List.of());
        field(DangoClient.class, "gfx").set(null, proxy(Gfx.class, (p, m, a) -> {
            if (m.getName().equals("uiTextWidth") || m.getName().equals("cjkWidth")) return ((String) a[0]).length() * (float) a[1] * .56f;
            if (m.getName().equals("drawCjkRuns")) {
                for (Object run : (List<?>) a[0]) drawn.add(new Object[] {((CjkRun) run).getS(), ((CjkRun) run).getY()});
            }
            return zero(m.getReturnType());
        }));
        ScreenState.INSTANCE.setContext(proxy(GuiCanvas.class, (p, m, a) -> {
            if (m.getName().equals("drawText")) drawn.add(new Object[] {a[0], a[2]});
            if (m.getName().equals("getOpacity")) return 1f;
            return zero(m.getReturnType());
        }));

        NeteaseMusicModule module = new NeteaseMusicModule();
        MusicScreen screen = new MusicScreen(module, () -> null);
        ui = (Ui) field(MusicScreen.class, "ui").get(screen);
        bar = (PlayerBar) field(MusicScreen.class, "bar").get(screen);
        ui.setLw(1280f);
        ui.setLh(800f);
        drawMenu = PlayerBar.class.getDeclaredMethod("drawQualityMenu", LayoutBounds.class);
        drawMenu.setAccessible(true);
        field(PlayerBar.class, "qualityOpen").setBoolean(bar, true);
        ((PopupMotion) field(PlayerBar.class, "qualityMotion").get(bar)).snap(true);
        field(PlayerBar.class, "qualityButton").set(bar, new LayoutBounds(1180f, 746f, 49f, 28f));
        ((IntValue) field(NeteaseMusicModule.class, "audioQuality").get(module)).setValue(NeteaseQuality.MASTER.ordinal());
        MusicSources.INSTANCE.setSelected(MusicSource.NETEASE);
        IntValue style = (IntValue) field(NeteaseMusicModule.class, "neteaseInterfaceStyle").get(module);

        int language = I18n.INSTANCE.getLanguage();
        try {
            for (int layout = 0; layout <= 1; layout++) {
                style.setValue(layout);
                String name = layout == 1 ? "Apple layout" : "default layout";
                rowsStayInPlace(name, new LayoutBounds(0f, 740f, 1280f, 60f));
                // Just enough room above the bar for the plain menu, then for one more line.
                tightSpace(name, PLAIN_HEIGHT + 20f, 0);
                tightSpace(name, PLAIN_HEIGHT + 30f, 1);
            }
        } finally {
            I18n.INSTANCE.setLanguage(language);
        }
        System.out.println("The quality menu explains a lower tier without moving its rows.");
    }

    private static void rowsStayInPlace(String name, LayoutBounds player) throws Exception {
        I18n.INSTANCE.setLanguage(I18n.CHINESE);
        LayoutBounds plain = draw(player, stream(null));
        List<Float> rows = rows();
        check(rows.size() == NeteaseQuality.values().length && plain.getHeight() == PLAIN_HEIGHT, name + ": six rows in the plain menu");
        check(y("网易云没有为此账号或这首歌提供超清母带") == null, name + ": no notice for the requested tier");

        LayoutBounds one = draw(player, stream(NeteaseFallback.NETWORK));
        check(rows().equals(rows), name + ": one line of notice leaves the rows in place");
        check(one.getHeight() == PLAIN_HEIGHT + 14f && one.getBottom() == plain.getBottom(), name + ": the menu grows upwards by one line");
        Float notice = y("请求超清母带时网络或服务出错"), requested = y("请求档位");
        check(notice != null && requested != null && Math.abs(notice - requested - 14f) < .01f, name + ": the notice sits under the requested tier");
        check(notice < rows.get(0) - 14f, name + ": and clear of the first row");

        I18n.INSTANCE.setLanguage(I18n.ENGLISH);
        LayoutBounds two = draw(player, stream(NeteaseFallback.NOT_OFFERED));
        check(rows().equals(rows), name + ": two lines of notice leave the rows in place");
        check(two.getHeight() == PLAIN_HEIGHT + 26f && two.getBottom() == plain.getBottom(), name + ": the menu grows upwards by two lines");
        Float first = y("NetEase did not offer Master for this"), second = y("account or track");
        check(first != null && second != null && Math.abs(second - first - 12f) < .01f, name + ": a long notice wraps onto a second line: " + texts());
        check(second + 12f < rows.get(0), name + ": and still ends above the rows");
    }

    /** With little room above the bar the notice gives way, so the menu is never pushed down over the bar. */
    private static void tightSpace(String name, float top, int lines) throws Exception {
        LayoutBounds player = new LayoutBounds(0f, top, 1280f, 60f);
        I18n.INSTANCE.setLanguage(I18n.ENGLISH);
        LayoutBounds plain = draw(player, stream(null));
        List<Float> rows = rows();
        LayoutBounds noted = draw(player, stream(NeteaseFallback.NOT_OFFERED));
        check(rows().equals(rows) && noted.getBottom() == plain.getBottom(), name + ": rows stay put when only " + lines + " line(s) fit");
        check(noted.getHeight() == PLAIN_HEIGHT + (lines == 0 ? 0f : 14f), name + ": the notice is cut to " + lines + " line(s)");
        check(noted.getY() >= 8f, name + ": the menu stays inside the window");
        if (lines == 1) {
            String line = texts().stream().filter(text -> text.startsWith("NetEase did not offer")).findFirst().orElse("");
            check(line.endsWith("...") && line.length() * 9.5f * .56f <= 260f - 28f, name + ": a single line is cut to the menu width: " + texts());
        }
    }

    private static LayoutBounds draw(LayoutBounds player, NeteaseStream stream) throws Exception {
        field(MusicPlayer.class, "neteaseStream").set(MusicPlayer.INSTANCE, stream);
        drawn.clear();
        ui.getHits().clear();
        drawMenu.invoke(bar, player);
        ui.getMt().flush(1f);
        return (LayoutBounds) field(PlayerBar.class, "qualityMenu").get(bar);
    }

    private static NeteaseStream stream(NeteaseFallback why) {
        return why == null ? new NeteaseStream(NeteaseQuality.MASTER, 4_600_000L, "flac")
            : new NeteaseStream(NeteaseQuality.LOSSLESS, 900_000L, "flac", NeteaseQuality.MASTER, why, 0L, 0L);
    }

    /** Tops of the tier rows, read from their click areas. */
    private static List<Float> rows() {
        List<Float> tops = new ArrayList<>();
        ui.getHits().forEach(hit -> {
            if (hit.getFirst().getHeight() == 26f) tops.add(hit.getFirst().getY());
        });
        return tops;
    }

    /** Where the text with this beginning was drawn. Mixed scripts are drawn in pieces. */
    private static Float y(String text) {
        for (Object[] item : drawn) if (((String) item[0]).startsWith(text)) return (Float) item[1];
        return null;
    }

    private static List<String> texts() {
        List<String> texts = new ArrayList<>();
        for (Object[] item : drawn) texts.add((String) item[0]);
        return texts;
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static Object zero(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == long.class) return 0L;
        if (type == int.class) return 0;
        return null;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
