package dangomusicce.shader;

import dangomusicce.music.ContinuousCorners;
import dangomusicce.shader.impls.ui.ShapeShader;
import dangomusicce.ui.LayoutBounds;
import dangomusicce.ui.ShadowStyle;
import dangomusicce.ui.ShapeStyle;
import dangomusicce.ui.Size;
import dangomusicce.ui.Vec2;
import dangomusicce.utils.Color;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;
import java.util.List;

/** Same offscreen shader and CPU cover-mask comparison on both LWJGL backends. */
public final class ShaderChecks {
    private ShaderChecks() {}

    public interface Draw {
        void draw(ShapeShader shader, Size screen, LayoutBounds bounds, ShapeStyle style, float dx, float dy);
    }

    public static void run(Draw renderer) {
        List<GlShader> programs = ShaderManager.defaultPrograms();
        if (programs.size() < 7) throw new AssertionError("Missing UI shader");
        for (GlShader shader : programs) {
            shader.linkProgram();
            if (shader.getProgramID() <= 0) throw new AssertionError(shader.getFragPath());
            for (String name : shader.uniformsFields()) {
                if (GL20.glGetUniformLocation(shader.getProgramID(), name) < 0)
                    throw new AssertionError(shader.getFragPath() + " missing " + name);
            }
        }
        for (LyricProgram stage : LyricProgram.values()) {
            int program = stage.link();
            if (program <= 0) throw new AssertionError(stage);
            GL20.glDeleteProgram(program);
        }
        try {
            ShapeShader shape = programs.stream().filter(ShapeShader.class::isInstance)
                .map(ShapeShader.class::cast).findFirst().orElseThrow();
            GL11.glViewport(0, 0, 256, 64);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glClearColor(0, 0, 0, 1);
            for (float radius : new float[]{0, 12, 24}) {
                compare(renderer, shape, 200, radius);
            }
            compare(renderer, shape, 48, 24);
            if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new AssertionError("Shader GL error");
            System.out.println("Linked " + programs.size() + " UI and " + LyricProgram.values().length
                + " lyric programs and verified four GPU/CPU contours.");
        } finally {
            for (GlShader shader : programs) GL20.glDeleteProgram(shader.getProgramID());
        }
    }

    private static void compare(Draw renderer, ShapeShader shader, float width, float radius) {
        Color none = new Color(0, 0, 0, 0);
        ShapeStyle style = new ShapeStyle(new Color(1, 0, 0, 1), radius, 0, none,
            new ShadowStyle(none, 0, new Vec2(0, 0), false), null, null, 0);
        LayoutBounds bounds = new LayoutBounds(17, 5, width, 48);
        float dx = 11, dy = 3;
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        shader.bind();
        try {
            renderer.draw(shader, new Size(256, 64), bounds, style, dx, dy);
        } finally {
            shader.unbind();
        }
        ByteBuffer pixels = BufferUtils.createByteBuffer(256 * 64 * 4);
        GL11.glReadPixels(0, 0, 256, 64, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 256; x++) {
                double distance = ContinuousCorners.distance(x + 0.5 - bounds.getX() - dx - width / 2,
                    64 - y - 0.5 - bounds.getY() - dy - 24, width / 2, 24, radius);
                // Skip only the partially covered edge where the shader uses fwidth.
                if (distance >= -1.6 && distance <= 0.1) continue;
                int red = pixels.get(4 * (256 * y + x)) & 255;
                if (distance > 0 ? red > 4 : red < 251) {
                    throw new AssertionError("Contour mismatch at " + x + "," + y + ", r=" + radius
                        + ", width=" + width + ", distance=" + distance + ", red=" + red);
                }
            }
        }
    }
}
