package dangomusicce.network

import net.minecraft.network.chat.TextComponent
import net.minecraftforge.event.RegisterCommandsEvent
import net.minecraftforge.event.TickEvent
import net.minecraftforge.event.entity.player.PlayerEvent
import net.minecraftforge.event.server.ServerStartingEvent
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import net.minecraftforge.fml.loading.FMLPaths
import net.minecraft.server.level.ServerPlayer

object ServerBootstrap {
    @JvmStatic
    @SubscribeEvent
    fun starting(event: ServerStartingEvent) {
        ModernServer.start(event.server, FMLPaths.CONFIGDIR.get())
    }

    @JvmStatic
    @SubscribeEvent
    fun stopped(event: ServerStoppedEvent) {
        NearbyServer.reset()
    }

    @JvmStatic
    @SubscribeEvent
    fun tick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        NearbyServer.tick()
    }

    @JvmStatic
    @SubscribeEvent
    fun logout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.player as? ServerPlayer)?.let { NearbyServer.onLogout(it.uuid) }
    }

    @JvmStatic
    @SubscribeEvent
    fun commands(event: RegisterCommandsEvent) {
        ModernServer.commands(event.dispatcher)
    }
}

internal typealias PolicyBuilder = net.minecraftforge.common.ForgeConfigSpec.Builder

internal object ServerApi {
    fun dimension(player: ServerPlayer) = player.level.dimension()
    fun message(player: ServerPlayer, text: String) = player.sendMessage(TextComponent(text), net.minecraft.Util.NIL_UUID)
    fun success(source: net.minecraft.commands.CommandSourceStack, text: String) =
        source.sendSuccess(TextComponent(text), false)
}
