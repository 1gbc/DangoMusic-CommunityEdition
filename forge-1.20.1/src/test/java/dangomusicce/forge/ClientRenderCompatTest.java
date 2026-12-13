package dangomusicce.forge;

import com.mojang.blaze3d.vertex.PoseStack;
import dangomusicce.client.PlayerListOverlay;
import dangomusicce.platform.ModernDango;
import net.minecraftforge.event.TickEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientRenderCompatTest {
    @Test
    void cachedGuiPreCannotLeaveNextFrameMarkedAsAlreadyDrawn() throws ReflectiveOperationException {
        // The loader and GL are deliberately absent. hudLayer records the draw before checking startup.
        assertFalse(ModernDango.getStarted());
        var rendered = ModernDango.class.getDeclaredField("hudRenderedThisFrame");
        rendered.setAccessible(true);
        var start = new TickEvent.RenderTickEvent(TickEvent.Phase.START, 0.25f);
        for (int i = 0; i < 8; i++) {
            // No RenderGuiEvent.Pre between these frames, just like a cached HUD.
            DangoMusicForgeClient.onRenderTick(start);
            assertFalse(rendered.getBoolean(null));
            ModernDango.hudLayer(new Object());
            assertTrue(rendered.getBoolean(null));
        }
        DangoMusicForgeClient.onRenderTick(start);
    }

    @Test
    void cachedPlayerListKeepsItsLastCancellationDecision() {
        var start = new TickEvent.RenderTickEvent(TickEvent.Phase.START, 0.25f);
        for (boolean canceled : new boolean[] { false, true }) {
            ModernDango.onTabLayerPre(canceled);
            for (int i = 0; i < 4; i++) {
                DangoMusicForgeClient.onRenderTick(start);
                ModernDango.hudPost(new Object());
                assertEquals(!canceled, PlayerListOverlay.INSTANCE.getTabLayerAllowed());
            }
        }
    }

    @Test
    void replacementModelMovesAboutItsFeetWithoutLeakingIntoTheNextEntity() {
        var stack = new PoseStack();
        stack.translate(4, 2, -5);
        var parent = stack.last();
        var before = new Matrix4f(parent.pose());
        var normal = new Matrix3f(parent.normal());
        stack.pushPose();
        var model = stack.last();
        EpicFightDance.apply(stack, 90, 0.64f);
        assertSame(model, stack.last());
        assertEquals(new Vector3f(4, 2, -5), model.pose().getTranslation(new Vector3f()));
        assertEquals(1f, model.pose().determinant(), 0.00001f);
        assertEquals(0.64f, model.pose().m11(), 0.00001f);
        assertEquals(1.25f, model.pose().m02(), 0.00001f);
        assertNotEquals(normal, model.normal());
        stack.popPose();
        assertSame(parent, stack.last());
        assertEquals(before, parent.pose());
        assertEquals(normal, parent.normal());
    }

    @Test
    void spinCanBeDisabledWhileKeepingTheBeat() {
        var stack = new PoseStack();
        EpicFightDance.apply(stack, 0, 1.21f);
        assertEquals(1.21f, stack.last().pose().m11(), 0.00001f);
        assertEquals(1f / 1.1f, stack.last().pose().m00(), 0.00001f);
        assertEquals(0f, stack.last().pose().m02(), 0.00001f);
    }
}
