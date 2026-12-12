package dangomusicce.neoforge;

import dangomusicce.network.NetworkBootstrap;
import dangomusicce.network.ServerBootstrap;
import dangomusicce.network.ServerConfig;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

@Mod("dangomusicce")
public final class DangoMusicNeoForge {
    public DangoMusicNeoForge(IEventBus modBus, ModContainer container) {
        modBus.addListener(NetworkBootstrap::register);
        container.registerConfig(ModConfig.Type.COMMON, ServerConfig.SPEC, "dangomusicce-server.toml");
        NeoForge.EVENT_BUS.register(ServerBootstrap.class);
    }
}
