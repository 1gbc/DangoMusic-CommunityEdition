package dangomusicce.client

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.components.PlayerTabOverlay
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.network.chat.Component
import net.minecraft.world.scores.Objective
import net.minecraft.world.scores.Scoreboard
import net.minecraftforge.fml.util.ObfuscationReflectionHelper

internal open class ForgeTabListApi {
    private val headerField by lazy {
        runCatching { ObfuscationReflectionHelper.findField(PlayerTabOverlay::class.java, "f_94522_") }.getOrNull()
    }

    private val footerField by lazy {
        runCatching { ObfuscationReflectionHelper.findField(PlayerTabOverlay::class.java, "f_94521_") }.getOrNull()
    }

    fun header(tab: PlayerTabOverlay) = runCatching { headerField?.get(tab) as? Component }.getOrNull()
    fun footer(tab: PlayerTabOverlay) = runCatching { footerField?.get(tab) as? Component }.getOrNull()
    fun objective(board: Scoreboard) = board.getDisplayObjective(0)

    fun scoreWidth(font: Font, board: Scoreboard, objective: Objective, player: PlayerInfo): Int =
        font.width(board.getOrCreatePlayerScore(player.profile.name, objective).score.toString())
}
