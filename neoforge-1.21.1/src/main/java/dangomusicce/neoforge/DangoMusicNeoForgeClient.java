package dangomusicce.neoforge;

import dangomusicce.network.NearbyClient;
import dangomusicce.platform.DanceRender;
import dangomusicce.platform.JitWorkaround;
import dangomusicce.platform.ModernDango;
import dangomusicce.platform.ModernKeyBindings;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;

/**
 * NeoForge 客户端入口：仅在物理客户端加载，负责按键注册、初始化与渲染/tick 事件转发。
 */
@Mod(value = "dangomusicce", dist = Dist.CLIENT)
public final class DangoMusicNeoForgeClient {
    private static final Set<ResourceLocation> HIDDEN_IN_PREVIEW = Set.of(
        VanillaGuiLayers.HOTBAR, VanillaGuiLayers.PLAYER_HEALTH, VanillaGuiLayers.ARMOR_LEVEL,
        VanillaGuiLayers.FOOD_LEVEL, VanillaGuiLayers.EXPERIENCE_BAR, VanillaGuiLayers.EXPERIENCE_LEVEL,
        VanillaGuiLayers.AIR_LEVEL, VanillaGuiLayers.VEHICLE_HEALTH, VanillaGuiLayers.JUMP_METER,
        VanillaGuiLayers.CROSSHAIR, VanillaGuiLayers.BOSS_OVERLAY, VanillaGuiLayers.CAMERA_OVERLAYS,
        VanillaGuiLayers.CHAT
    );

    public DangoMusicNeoForgeClient(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent event) -> ModernKeyBindings.register(event::register));
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
            JitWorkaround.install();
            ModernDango.start();
        }));
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Pre event) -> ModernDango.tick());
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> ModernDango.tickEnd());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> NearbyClient.onConnected());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> NearbyClient.onDisconnected());
        NeoForge.EVENT_BUS.addListener((InputEvent.MouseButton.Pre event) -> {
            if (ModernDango.mouse(0, event.getButton(), event.getAction() == org.lwjgl.glfw.GLFW.GLFW_PRESS))
                event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.MouseScrollingEvent event) -> {
            int wheel = (int) Math.round(event.getScrollDeltaY() * 120.0);
            if (wheel != 0 && ModernDango.mouse(wheel, -1, false)) event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener(DangoMusicNeoForgeClient::onRenderLevel);
        NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Pre event) -> ModernDango.beginGuiFrame());
        NeoForge.EVENT_BUS.addListener(DangoMusicNeoForgeClient::onLayerPre);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, true, DangoMusicNeoForgeClient::onTabLayerPre);
        NeoForge.EVENT_BUS.addListener(DangoMusicNeoForgeClient::onCameraOverlaysPost);
        NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post event) -> ModernDango.hudPost(event.getGuiGraphics()));
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Render.Post event) -> ModernDango.mainMenuRender(event.getGuiGraphics()));
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, DangoMusicNeoForgeClient::onRenderLivingPre);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, DangoMusicNeoForgeClient::onRenderLivingPost);
    }

    private static void onRenderLevel(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) {
            DanceRender.beginWorldPass();
            return;
        }
        if (stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            DanceRender.endWorldPass();
            return;
        }
        if (stage != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        DanceRender.endWorldPass();
        float partialTicks = event.getCamera().getPartialTickTime();
        Minecraft mc = Minecraft.getInstance();
        Double eyeY = mc.getCameraEntity() == null ? null :
            mc.getCameraEntity().getEyePosition(partialTicks).y;
        ModernDango.worldRenderEnd(partialTicks, eyeY, event.getModelViewMatrix());
    }

    private static void onLayerPre(RenderGuiLayerEvent.Pre event) {
        if (event.getName().equals(VanillaGuiLayers.CROSSHAIR) && ModernDango.isPointerScreenOpen()
                || ModernDango.previewingHud() && HIDDEN_IN_PREVIEW.contains(event.getName())) {
            event.setCanceled(true);
        }
    }

    private static void onCameraOverlaysPost(RenderGuiLayerEvent.Post event) {
        if (event.getName().equals(VanillaGuiLayers.CAMERA_OVERLAYS)) {
            ModernDango.hudLayer(event.getGuiGraphics());
        }
    }

    private static void onTabLayerPre(RenderGuiLayerEvent.Pre event) {
        if (event.getName().equals(VanillaGuiLayers.TAB_LIST)) {
            ModernDango.onTabLayerPre(event.isCanceled());
        }
    }

    private static void onRenderLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        DanceRender.onLivingPre(event.getEntity(), event.getPoseStack());
    }

    private static void onRenderLivingPost(RenderLivingEvent.Post<?, ?> event) {
        DanceRender.onLivingPost(event.getEntity());
    }
}
