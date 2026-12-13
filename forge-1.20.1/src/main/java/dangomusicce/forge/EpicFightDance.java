package dangomusicce.forge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dangomusicce.DangoLogger;
import dangomusicce.music.Dance;
import dangomusicce.platform.DanceRender;
import java.lang.reflect.Method;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModList;

/** Epic Fight renders its own mesh inside RenderLivingEvent.Pre and cancels the vanilla renderer. */
final class EpicFightDance {
    private final Method entityPatch;
    private final Method original;
    private final Method poseStack;
    private boolean disabled;

    private EpicFightDance(Class<?> event) throws NoSuchMethodException {
        entityPatch = event.getMethod("getEntityPatch");
        original = entityPatch.getReturnType().getMethod("getOriginal");
        poseStack = event.getMethod("getPoseStack");
    }

    static void register() {
        if (!ModList.get().isLoaded("epicfight")) return;
        try {
            // Resolve only the optional public event API. A missing or changed API leaves vanilla dancing intact.
            var event = Class.forName("yesman.epicfight.api.client.forgeevent.PrepareModelEvent",
                    false, EpicFightDance.class.getClassLoader()).asSubclass(Event.class);
            var hook = new EpicFightDance(event);
            MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, event, hook::prepare);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            DangoLogger.warn("Epic Fight dance hook unavailable: {}", error.toString());
        }
    }

    private void prepare(Event event) {
        if (disabled || !Dance.INSTANCE.getEnabled()) return;
        try {
            if (!(original.invoke(entityPatch.invoke(event)) instanceof LivingEntity entity)) return;
            var pose = DanceRender.poseFor(entity);
            if (pose == null) return;
            apply((PoseStack) poseStack.invoke(event), pose[0], pose[1]);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            disabled = true;
            DangoLogger.warn("Epic Fight dance hook disabled: {}", error.toString());
        }
    }

    // Epic Fight pushes this model pose before PrepareModelEvent and pops it after the mesh and layers.
    // Never change the entity's rotations, joints or stack depth here.
    static void apply(PoseStack stack, float spin, float stretch) {
        if (spin != 0f) stack.mulPose(Axis.YP.rotationDegrees(-spin));
        DanceRender.squash(stack, stretch);
    }
}
