package dangomusicce.network

import com.mojang.brigadier.arguments.StringArgumentType
import net.minecraft.commands.Commands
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
        val config = FMLPaths.CONFIGDIR.get()
        dangomusicce.LegacyData.migrateConfig(config.toFile())
        // Integrated worlds must not share memberships with another save.
        val data = event.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .resolve("data/dangomusicce/groups.json")
        MusicGroups.attach(data.toFile())
    }

    @JvmStatic
    @SubscribeEvent
    fun stopped(event: ServerStoppedEvent) {
        // Room changes are written lazily; do not lose the last ones on shutdown.
        MusicGroups.flush()
        NearbyServer.reset()
    }

    @JvmStatic
    @SubscribeEvent
    fun tick(event: TickEvent.ServerTickEvent) {
        if (event.phase != TickEvent.Phase.END) return
        NearbyServer.tick()
        // Kept out of NearbyServer.tick(), which returns early while the feature is disabled.
        MusicGroups.flushIfDue()
    }

    @JvmStatic
    @SubscribeEvent
    fun logout(event: PlayerEvent.PlayerLoggedOutEvent) {
        (event.player as? ServerPlayer)?.let(NearbyServer::onLogout)
    }

    @JvmStatic
    @SubscribeEvent
    fun commands(event: RegisterCommandsEvent) {
        val root = Commands.literal("dangomusic")
            .then(Commands.literal("status").executes {
                it.source.sendSuccess(TextComponent(NearbyServer.statusText()), false)
                1
            })
            .then(Commands.literal("reload").requires { it.hasPermission(2) }.executes {
                // Forge reloads this TOML automatically when it changes.
                NearbyServer.broadcastWelcome()
                it.source.sendSuccess(TextComponent("DangoMusic server policy refreshed"), false)
                1
            })
        val group = Commands.literal("group")
        for (action in listOf("create", "join", "leave", "info")) {
            val command = Commands.literal(action)
            if (action == "leave" || action == "info") {
                command.executes { context -> runGroup(context.source.playerOrException, action, "") }
            }
            command.then(Commands.argument("name", StringArgumentType.greedyString()).executes { context ->
                runGroup(context.source.playerOrException, action, StringArgumentType.getString(context, "name"))
            })
            group.then(command)
        }
        root.then(group)
        event.dispatcher.register(root)
    }

    private fun runGroup(player: ServerPlayer, action: String, name: String): Int {
        val text = when (action) {
            "create" -> NearbyServer.groupCreate(player, name) ?: "Created music room: $name"
            "join" -> NearbyServer.groupJoin(player, name) ?: "Joined music room: $name"
            "leave" -> NearbyServer.groupLeave(player, name.ifEmpty { null }) ?: "Not in a music room"
            else -> NearbyServer.groupInfo(player, name.ifEmpty { null })
        }
        player.sendMessage(TextComponent(text), net.minecraft.Util.NIL_UUID)
        return 1
    }
}
