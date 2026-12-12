package dangomusicce.forge;

import dangomusicce.platform.DanceRender;
import dangomusicce.platform.ModernDango;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

public final class ForgeClientEvents {
    private ForgeClientEvents() {}

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) ModernDango.tick();
        else ModernDango.tickEnd();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        DanceRender.onLivingPre(event.getEntity(), event.getPoseStack());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingPost(RenderLivingEvent.Post<?, ?> event) {
        DanceRender.onLivingPost(event.getEntity());
    }
}
