package dangomusicce.forge;

import dangomusicce.platform.Fixed;
import dangomusicce.platform.ModernWorld;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LevelViewTest {
    @Test
    void worldTextUsesOneProjectionAndTheCurrentFramesView() {
        var view = new DangoMusicForgeClient.LevelView();
        var projection = new Matrix4f().perspective(1.2f, 1.6f, 0.05f, 128f);
        assertNull(view.take());
        for (float yaw : new float[] {0, 60, -90, 180}) {
            double angle = Math.toRadians(yaw);
            var stack = new Matrix4f().rotateY((float) (Math.PI + angle));
            view.capture(stack);
            // In 1.20.1 the late Forge event exposes a projection, not this world pose.
            stack.set(projection);
            var captured = view.take();
            assertNotNull(captured);
            assertNull(view.take(), "a skipped stage must not replay a stale camera");

            Fixed.INSTANCE.reset(captured);
            ModernWorld.INSTANCE.push(-6 * Math.sin(angle), 0, 6 * Math.cos(angle), yaw, 0, 0.05f);
            try {
                var mvp = new Matrix4f(projection).mul(Fixed.INSTANCE.getPose());
                var left = mvp.transform(new Vector4f(-1, 0, 0, 1));
                var right = mvp.transform(new Vector4f(1, 0, 0, 1));
                assertTrue(left.w > 0 && right.w > 0);
                assertTrue(left.x / left.w < 0 && right.x / right.w > 0, "mirrored or displaced at yaw " + yaw);
            } finally {
                ModernWorld.INSTANCE.pop();
                Fixed.INSTANCE.reset(null);
            }
        }
    }
}
