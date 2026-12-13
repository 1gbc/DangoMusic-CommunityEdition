package dangomusicce.forge;

import dangomusicce.network.NearbyClient;
import dangomusicce.platform.DanceRender;
import dangomusicce.platform.ModernDango;
import dangomusicce.platform.ModernKeyBindings;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

public final class DangoMusicForgeClient {
    private DangoMusicForgeClient() {}

    // Forge 47 passes GameRenderer's projection stack at AFTER_LEVEL. Preserve the
    // world view before the stack is reused and draw after the level as usual.
    private static final LevelView LEVEL_VIEW = new LevelView();

    static final class LevelView {
        private final Matrix4f view = new Matrix4f();
        private boolean ready;

        void capture(Matrix4f worldPose) {
            view.set(worldPose);
            ready = true;
        }

        Matrix4f take() {
            if (!ready) return null; // Let ModernDango use the camera angles if this pass was skipped.
            ready = false;
            return view;
        }
    }

    private static final Set<ResourceLocation> HIDDEN_IN_PREVIEW = Set.of(
        VanillaGuiOverlay.HOTBAR.id(), VanillaGuiOverlay.PLAYER_HEALTH.id(), VanillaGuiOverlay.ARMOR_LEVEL.id(),
        VanillaGuiOverlay.FOOD_LEVEL.id(), VanillaGuiOverlay.AIR_LEVEL.id(), VanillaGuiOverlay.MOUNT_HEALTH.id(),
        VanillaGuiOverlay.JUMP_BAR.id(), VanillaGuiOverlay.EXPERIENCE_BAR.id(), VanillaGuiOverlay.CROSSHAIR.id(),
        VanillaGuiOverlay.BOSS_EVENT_PROGRESS.id(), VanillaGuiOverlay.PORTAL.id(), VanillaGuiOverlay.HELMET.id(),
        VanillaGuiOverlay.CHAT_PANEL.id()
    );

    public static void register() {
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener((RegisterKeyMappingsEvent event) -> ModernKeyBindings.register(event::register));
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
            ModernDango.start();
            EpicFightDance.register();
        }));
        MinecraftForge.EVENT_BUS.register(ForgeClientEvents.class);
        MinecraftForge.EVENT_BUS.register(DangoMusicForgeClient.class);
        // Keep animated overlays in the live post pass, outside Gnetum's cached HUD batches.
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, RenderGuiEvent.Post.class,
                event -> ModernDango.hudPost(event.getGuiGraphics()));
    }

    @SubscribeEvent
    public static void onMouse(InputEvent.MouseButton.Pre event) {
        if (ModernDango.mouse(0, event.getButton(), event.getAction() == GLFW.GLFW_PRESS)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        int wheel = (int) Math.round(event.getScrollDelta() * 120.0);
        if (wheel != 0 && ModernDango.mouse(wheel, -1, false)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Pre event) {
        ResourceLocation id = event.getOverlay().id();
        if (id.equals(VanillaGuiOverlay.CROSSHAIR.id()) && ModernDango.isPointerScreenOpen()
                || ModernDango.previewingHud() && HIDDEN_IN_PREVIEW.contains(id)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onTab(RenderGuiOverlayEvent.Pre event) {
        if (event.getOverlay().id().equals(VanillaGuiOverlay.PLAYER_LIST.id())) {
            ModernDango.onTabLayerPre(event.isCanceled());
        }
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        // GUI caches can throttle RenderGuiEvent.Pre independently of Post. Reset once per real frame.
        if (event.phase == TickEvent.Phase.START) {
            ModernDango.beginGuiFrame();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        // F1 skips Gui.render altogether when there is no screen.
        if (mc.options.hideGui && mc.level != null && mc.screen == null) {
            ModernDango.hudPost(new GuiGraphics(mc, mc.renderBuffers().bufferSource()));
        }
    }

    @SubscribeEvent
    public static void onScreen(ScreenEvent.Render.Post event) {
        ModernDango.mainMenuRender(event.getGuiGraphics());
    }

    @SubscribeEvent
    public static void onStage(RenderLevelStageEvent event) {
        var stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) DanceRender.beginWorldPass();
        if (stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            DanceRender.endWorldPass();
            LEVEL_VIEW.capture(event.getPoseStack().last().pose());
        }
        if (stage != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        DanceRender.endWorldPass();
        var entity = Minecraft.getInstance().getCameraEntity();
        float partial = event.getPartialTick();
        ModernDango.worldRenderEnd(partial, entity == null ? null : entity.getEyePosition(partial).y, LEVEL_VIEW.take());
    }

    @SubscribeEvent
    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) { NearbyClient.onConnected(); }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) { NearbyClient.onDisconnected(); }
}
