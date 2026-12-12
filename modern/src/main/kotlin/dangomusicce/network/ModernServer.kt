package dangomusicce.network

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import dangomusicce.LegacyData
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Path
import java.util.UUID

internal fun dimensionId(key: ResourceKey<Level>): Int = when (key) {
    Level.OVERWORLD -> 0
    Level.NETHER -> -1
    Level.END -> 1
    else -> key.location().toString().hashCode()
}

internal fun ServerPlayer.snapshot(): NearbyPlayer {
    val key = ServerApi.dimension(this)
    return NearbyPlayer(uuid, scoreboardName, dimensionId(key), x, y, z, key.location().toString())
}

private class ModernBridge(private val server: MinecraftServer) : NearbyServerBridge {
    override val policy: ServerPolicy get() = ServerConfig.policy
    override fun players() = server.playerList.players.map { it.snapshot() }

    override fun send(player: UUID, type: Int, json: String) {
        val recipient = server.playerList.getPlayer(player) ?: return
        NetworkBootstrap.sendJsonTo(recipient, type, json)
    }

    override fun message(player: UUID, text: String) {
        val recipient = server.playerList.getPlayer(player) ?: return
        ServerApi.message(recipient, text)
    }
}

internal object ModernServer {
    fun start(server: MinecraftServer, config: Path) {
        LegacyData.migrateConfig(config.toFile())
        val data = server.getWorldPath(LevelResource.ROOT).resolve("data/dangomusicce/groups.json")
        NearbyServer.start(ModernBridge(server), data.toFile())
    }

    fun commands(dispatcher: CommandDispatcher<CommandSourceStack>) {
        val root = Commands.literal("dangomusic")
            .then(Commands.literal("status").executes {
                ServerApi.success(it.source, NearbyServer.statusText())
                1
            })
            .then(Commands.literal("reload").requires { it.hasPermission(2) }.executes {
                // Forge reloads this TOML automatically when it changes.
                NearbyServer.broadcastWelcome()
                ServerApi.success(it.source, "DangoMusic 服务端配置已重载")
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
        dispatcher.register(root)
    }

    private fun runGroup(sender: ServerPlayer, action: String, name: String): Int {
        ServerApi.message(sender, NearbyServer.groupCommand(sender.snapshot(), action, name))
        return 1
    }
}
