import dangomusicce.font.CjkFont;
import dangomusicce.font.LegacyFontTextures;
import dangomusicce.shader.ShaderChecks;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector2f;
import org.lwjgl.opengl.Pbuffer;
import org.lwjgl.opengl.PixelFormat;

import java.awt.Font;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

/**
 * Offscreen check of the glyph cache in CjkFont, on a real OpenGL context (LWJGL 2).
 *
 * Fonts that share one style slot keep their glyphs when the slot switches between them, a
 * reloaded font starts over, the number of parked fonts stays bounded, and after the atlas is
 * reset no glyph points at a deleted page.
 *
 * Needs the LWJGL natives: -Dorg.lwjgl.librarypath=&lt;folder with lwjgl64.dll or liblwjgl64.so&gt;.
 */
public final class CjkFontCacheCheck {
    private static final CjkFont FONT = new CjkFont(LegacyFontTextures.INSTANCE);
    private static final int WIDTH = 256;
    private static final int HEIGHT = 64;
    private static final int PAGE = 1024;
    private static final char LATIN = 'A';
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static Object field(String name) throws Exception {
        Field field = CjkFont.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(FONT);
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> pages() throws Exception {
        return (List<Integer>) field("pages");
    }

    /** Where the next glyph would go: unchanged means nothing was rasterized. */
    private static String cursor() throws Exception {
        return pages().size() + ":" + field("px") + ":" + field("py");
    }

    /** Whether the atlas really holds pixels where this glyph says it is. */
    private static boolean inked(CjkFont.Glyph glyph) throws Exception {
        List<Integer> pages = pages();
        if (glyph == null || glyph.getPage() < 0 || glyph.getPage() >= pages.size()) return false;
        ByteBuffer texels = BufferUtils.createByteBuffer(PAGE * PAGE * 4);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, pages.get(glyph.getPage()));
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
        int x0 = Math.round(glyph.getU0() * PAGE), x1 = Math.round(glyph.getU1() * PAGE);
        int y0 = Math.round(glyph.getV0() * PAGE), y1 = Math.round(glyph.getV1() * PAGE);
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                if ((texels.get((y * PAGE + x) * 4 + 3) & 0xFF) > 96) return true;
            }
        }
        return false;
    }

    /** Draws a line through the fixed pipeline and counts the lit pixels that come back. */
    private static int drawnPixels(String text, int style) {
        GL11.glViewport(0, 0, WIDTH, HEIGHT);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        GL11.glOrtho(0, WIDTH, HEIGHT, 0, -1, 1);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glClearColor(0f, 0f, 0f, 1f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glColor4f(1f, 1f, 1f, 1f);
        FONT.draw(text, 4f, 44f, 32f, style);
        GL11.glFinish();
        ByteBuffer pixels = BufferUtils.createByteBuffer(WIDTH * HEIGHT * 4);
        GL11.glReadPixels(0, 0, WIDTH, HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        int lit = 0;
        for (int i = 0; i < WIDTH * HEIGHT; i++) {
            if ((pixels.get(i * 4) & 0xFF) > 128) lit++;
        }
        return lit;
    }

    private static void run() throws Exception {
        CjkFont font = FONT;
        int slot = CjkFont.LYRIC;
        String line = "Lyrics 歌词";

        CjkFont.Glyph base = font.glyph(LATIN, slot);
        check(base != null && inked(base), "the default font puts a glyph in the atlas");
        check(font.glyph(LATIN, slot) == base, "a glyph is rasterized once");
        check(drawnPixels(line, slot) > 200, "text is drawn with the default font");

        Font serif = new Font(Font.SERIF, Font.PLAIN, 48);
        Font mono = new Font(Font.MONOSPACED, Font.PLAIN, 48);
        font.setFont(slot, serif, "serif");
        CjkFont.Glyph serifGlyph = font.glyph(LATIN, slot);
        check(serifGlyph != null && serifGlyph != base && inked(serifGlyph), "a second font gets its own glyphs");
        font.setFont(slot, mono, "mono");
        CjkFont.Glyph monoGlyph = font.glyph(LATIN, slot);
        check(monoGlyph != null && monoGlyph != base && monoGlyph != serifGlyph, "a third font gets its own glyphs");

        // What this guards: several renderers sharing the slot and asking for different fonts in one frame.
        String before = cursor();
        for (int frame = 0; frame < 3; frame++) {
            font.setFont(slot, serif, "serif");
            check(font.glyph(LATIN, slot) == serifGlyph, "switching back to a font reuses its glyphs");
            font.setFont(slot, mono, "mono");
            check(font.glyph(LATIN, slot) == monoGlyph, "switching back to another font reuses its glyphs");
            font.setFont(slot, null, null);
            check(font.glyph(LATIN, slot) == base, "the default font keeps its glyphs as well");
        }
        check(cursor().equals(before), "alternating between known fonts rasterizes nothing");

        // The same key with a new font object means the file was reloaded: its old glyphs must go.
        font.setFont(slot, serif, "serif");
        font.setFont(slot, new Font(Font.SERIF, Font.PLAIN, 48), "serif");
        CjkFont.Glyph reloaded = font.glyph(LATIN, slot);
        check(reloaded != null && reloaded != serifGlyph, "a reloaded font is rasterized again");

        // Slots are independent, and a slot without custom fonts ignores the call.
        font.setFont(slot, mono, "mono");
        font.setFont(CjkFont.SIDE, serif, "serif");
        check(font.glyph(LATIN, slot) == monoGlyph, "changing another slot leaves this one alone");
        CjkFont.Glyph plain = font.glyph(LATIN, CjkFont.PLAIN);
        font.setFont(CjkFont.PLAIN, mono, "mono");
        check(font.glyph(LATIN, CjkFont.PLAIN) == plain, "a fixed slot ignores custom fonts");

        // Many fonts in turn: the most recent ones stay reusable and the shelf stays bounded.
        Font[] many = new Font[12];
        CjkFont.Glyph[] manyGlyphs = new CjkFont.Glyph[many.length];
        for (int i = 0; i < many.length; i++) {
            many[i] = serif.deriveFont(20f + i);
            font.setFont(slot, many[i], "many-" + i);
            manyGlyphs[i] = font.glyph(LATIN, slot);
        }
        font.setFont(slot, many[10], "many-10");
        check(font.glyph(LATIN, slot) == manyGlyphs[10], "a recently used font is still parked");
        Map<?, ?>[] shelves = (Map<?, ?>[]) field("parked");
        check(shelves[slot].size() <= 8, "parked fonts per slot stay bounded");
        check(drawnPixels(line, slot) > 200, "text is drawn with a custom font");

        // Fill the atlas until it resets, then make sure nothing kept points at the deleted pages.
        font.setFont(slot, mono, "mono");
        CjkFont.Glyph beforeReset = font.glyph(LATIN, slot);
        boolean reset = false;
        int most = 0;
        for (char c = '一'; c < '龥' && !reset; c++) {
            font.glyph(c, CjkFont.DISPLAY);
            int now = pages().size();
            reset = now < most;
            most = Math.max(most, now);
        }
        check(reset, "the atlas resets once it is full");
        CjkFont.Glyph afterReset = font.glyph(LATIN, slot);
        check(afterReset != null && afterReset != beforeReset && inked(afterReset), "the current font is rasterized again after a reset");
        font.setFont(slot, many[10], "many-10");
        CjkFont.Glyph parkedAfterReset = font.glyph(LATIN, slot);
        check(parkedAfterReset != manyGlyphs[10] && inked(parkedAfterReset), "parked glyphs do not survive a reset");
        font.setFont(slot, null, null);
        check(font.glyph(LATIN, slot) != base && inked(font.glyph(LATIN, slot)), "the default font is rasterized again after a reset");
        check(drawnPixels(line, slot) > 200, "text is drawn after a reset");
    }

    public static void main(String[] args) throws Exception {
        Pbuffer surface = null;
        try {
            surface = new Pbuffer(WIDTH, HEIGHT, new PixelFormat(), null);
            surface.makeCurrent();
        } catch (Exception | LinkageError unsupported) {
            surface = null;
            Display.setDisplayMode(new DisplayMode(WIDTH, HEIGHT));
            Display.setTitle("CjkFontCacheCheck");
            Display.create();
        }
        try {
            ShaderChecks.run((shader, screen, bounds, style, dx, dy) -> {
                shader.setup(new Matrix4f().translate(new Vector2f(dx, dy)), screen, bounds, style, 1f);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glVertex2f(0, 0);
                GL11.glVertex2f(240, 0);
                GL11.glVertex2f(240, 60);
                GL11.glVertex2f(0, 60);
                GL11.glEnd();
            });
            run();
        } finally {
            if (surface != null) surface.destroy(); else Display.destroy();
        }
        System.out.println("All " + checks + " CjkFont glyph cache checks passed.");
    }
}
