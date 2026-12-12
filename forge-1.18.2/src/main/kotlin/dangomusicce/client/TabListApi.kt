package dangomusicce.client

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.components.PlayerTabOverlay
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.network.chat.Component
import net.minecraft.world.scores.Objective
import net.minecraft.world.scores.Scoreboard
import net.minecraftforge.fml.util.ObfuscationReflectionHelper

internal object TabListApi {
    private val headerField by lazy {
        runCatching { ObfuscationReflectionHelper.findField(PlayerTabOverlay::class.java, "f_94522_") }.getOrNull()
    }

    private val footerField by lazy {
        runCatching { ObfuscationReflectionHelper.findField(PlayerTabOverlay::class.java, "f_94521_") }.getOrNull()
    }

    fun header(tab: PlayerTabOverlay) = runCatching { headerField?.get(tab) as? Component }.getOrNull()
    fun footer(tab: PlayerTabOverlay) = runCatching { footerField?.get(tab) as? Component }.getOrNull()
    fun listed(connection: ClientPacketListener) = connection.onlinePlayers
    fun objective(board: Scoreboard) = board.getDisplayObjective(0)

    // Forge 1.18 exposes the full connection list, not a filtered Tab view.
    fun visible(tab: PlayerTabOverlay): List<PlayerInfo>? = null

    fun scoreWidth(font: Font, board: Scoreboard, objective: Objective, player: PlayerInfo): Int =
        font.width(board.getOrCreatePlayerScore(player.profile.name, objective).score.toString())
}
