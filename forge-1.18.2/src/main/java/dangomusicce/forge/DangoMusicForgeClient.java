package dangomusicce.forge;

import dangomusicce.network.NearbyClient;
import dangomusicce.platform.DanceRender;
import dangomusicce.platform.MatrixCompat;
import dangomusicce.platform.ModernDango;
import dangomusicce.platform.ModernKeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.ClientRegistry;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderLevelLastEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.ForgeIngameGui;
import net.minecraftforge.client.gui.IIngameOverlay;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

public final class DangoMusicForgeClient {
    private DangoMusicForgeClient() {}

    public static void register() {
        FMLJavaModLoadingContext.get().getModEventBus().addListener(
            (FMLClientSetupEvent event) -> event.enqueueWork(() -> {
                ModernKeyBindings.register(ClientRegistry::registerKeyBinding);
                ModernDango.start();
            }));
        MinecraftForge.EVENT_BUS.register(DangoMusicForgeClient.class);
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) ModernDango.tick();
        else ModernDango.tickEnd();
    }

    @SubscribeEvent
    public static void onMouse(InputEvent.RawMouseEvent event) {
        if (ModernDango.mouse(0, event.getButton(), event.getAction() == org.lwjgl.glfw.GLFW.GLFW_PRESS))
            event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollEvent event) {
        int wheel = (int) Math.round(event.getScrollDelta() * 120.0);
        if (wheel != 0 && ModernDango.mouse(wheel, -1, false)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onHiddenHud(TickEvent.RenderTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.phase == TickEvent.Phase.END && mc.options.hideGui &&
                mc.level != null && mc.screen == null) {
            ModernDango.beginGuiFrame();
            ModernDango.hudPost(new com.mojang.blaze3d.vertex.PoseStack());
        }
    }

    @SubscribeEvent
    public static void onOverlayPre(RenderGameOverlayEvent.Pre event) {
        if (event.getType() == RenderGameOverlayEvent.ElementType.ALL) ModernDango.beginGuiFrame();
        if (!(event instanceof RenderGameOverlayEvent.PreLayer layer)) return;
        IIngameOverlay overlay = layer.getOverlay();
        if (overlay == ForgeIngameGui.CROSSHAIR_ELEMENT && ModernDango.isPointerScreenOpen()
                || ModernDango.previewingHud() && hiddenInPreview(overlay)) {
            event.setCanceled(true);
        }
    }

    private static boolean hiddenInPreview(IIngameOverlay overlay) {
        return overlay == ForgeIngameGui.HOTBAR_ELEMENT || overlay == ForgeIngameGui.PLAYER_HEALTH_ELEMENT
            || overlay == ForgeIngameGui.ARMOR_LEVEL_ELEMENT || overlay == ForgeIngameGui.FOOD_LEVEL_ELEMENT
            || overlay == ForgeIngameGui.EXPERIENCE_BAR_ELEMENT || overlay == ForgeIngameGui.AIR_LEVEL_ELEMENT
            || overlay == ForgeIngameGui.MOUNT_HEALTH_ELEMENT || overlay == ForgeIngameGui.JUMP_BAR_ELEMENT
            || overlay == ForgeIngameGui.CROSSHAIR_ELEMENT || overlay == ForgeIngameGui.BOSS_HEALTH_ELEMENT
            || overlay == ForgeIngameGui.PORTAL_ELEMENT || overlay == ForgeIngameGui.HELMET_ELEMENT
            || overlay == ForgeIngameGui.CHAT_PANEL_ELEMENT;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onTab(RenderGameOverlayEvent.Pre event) {
        if (event.getType() == RenderGameOverlayEvent.ElementType.PLAYER_LIST)
            ModernDango.onTabLayerPre(event.isCanceled());
    }

    @SubscribeEvent
    public static void onOverlayPost(RenderGameOverlayEvent.Post event) {
        if (event.getType() == RenderGameOverlayEvent.ElementType.ALL)
            ModernDango.hudPost(event.getMatrixStack());
    }

    @SubscribeEvent
    public static void onScreen(ScreenEvent.DrawScreenEvent.Post event) {
        ModernDango.mainMenuRender(event.getPoseStack());
    }

    @SubscribeEvent
    public static void onStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) DanceRender.beginWorldPass();
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) DanceRender.endWorldPass();
    }

    @SubscribeEvent
    public static void onWorld(RenderLevelLastEvent event) {
        DanceRender.endWorldPass();
        Minecraft mc = Minecraft.getInstance();
        Double eyeY = mc.getCameraEntity() == null ? null :
            mc.getCameraEntity().getEyePosition(event.getPartialTick()).y;
        ModernDango.worldRenderEnd(event.getPartialTick(), eyeY,
            MatrixCompat.fromGame(event.getPoseStack().last().pose()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        DanceRender.onLivingPre(event.getEntity(), event.getPoseStack());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingPost(RenderLivingEvent.Post<?, ?> event) {
        DanceRender.onLivingPost(event.getEntity());
    }

    @SubscribeEvent
    public static void onLogin(ClientPlayerNetworkEvent.LoggedInEvent event) { NearbyClient.onConnected(); }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggedOutEvent event) { NearbyClient.onDisconnected(); }
}
