package dangomusicce.network

import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer

internal object ServerApi {
    fun dimension(player: ServerPlayer) = player.level().dimension()
    fun message(player: ServerPlayer, text: String) = player.sendSystemMessage(Component.literal(text))
    fun success(source: CommandSourceStack, text: String) = source.sendSuccess({ Component.literal(text) }, false)
}
