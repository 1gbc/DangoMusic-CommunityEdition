package dangomusicce.network

import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.SubscribeEvent
import net.neoforged.fml.loading.FMLPaths
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStartingEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent

object ServerBootstrap {
    @JvmStatic
    @SubscribeEvent
    fun starting(event: ServerStartingEvent) = ModernServer.start(event.server, FMLPaths.CONFIGDIR.get())

    @JvmStatic
    @SubscribeEvent
    fun stopped(event: ServerStoppedEvent) = NearbyServer.reset()

    @JvmStatic
    @SubscribeEvent
    fun tick(event: ServerTickEvent.Post) = NearbyServer.tick()

    @JvmStatic
    @SubscribeEvent
    fun logout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.entity as? ServerPlayer)?.let { NearbyServer.onLogout(it.uuid) }
    }

    @JvmStatic
    @SubscribeEvent
    fun commands(event: RegisterCommandsEvent) = ModernServer.commands(event.dispatcher)
}

internal typealias PolicyBuilder = net.neoforged.neoforge.common.ModConfigSpec.Builder

internal object ServerApi {
    fun dimension(player: ServerPlayer) = player.level().dimension()
    fun message(player: ServerPlayer, text: String) = player.sendSystemMessage(Component.literal(text))
    fun success(source: CommandSourceStack, text: String) = source.sendSuccess({ Component.literal(text) }, false)
}
