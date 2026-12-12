package dangomusicce.network

import net.minecraft.network.chat.TextComponent
import net.minecraft.server.level.ServerPlayer

internal object ServerApi {
    fun dimension(player: ServerPlayer) = player.level.dimension()
    fun message(player: ServerPlayer, text: String) = player.sendMessage(TextComponent(text), net.minecraft.Util.NIL_UUID)
    fun success(source: net.minecraft.commands.CommandSourceStack, text: String) =
        source.sendSuccess(TextComponent(text), false)
}
