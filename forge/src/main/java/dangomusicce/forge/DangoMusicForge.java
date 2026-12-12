package dangomusicce.forge;

import dangomusicce.network.NetworkBootstrap;
import dangomusicce.network.ServerConfig;
import dangomusicce.network.ServerBootstrap;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;

@Mod("dangomusicce")
public final class DangoMusicForge {
    public DangoMusicForge() {
        NetworkBootstrap.init();
        ModLoadingContext.get().registerConfig(
            ModConfig.Type.COMMON, ServerConfig.SPEC, "dangomusicce-server.toml");
        MinecraftForge.EVENT_BUS.register(ServerBootstrap.class);
        DistExecutor.safeRunWhenOn(Dist.CLIENT, () -> DangoMusicForgeClient::register);
    }
}
