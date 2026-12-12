package dangomusicce.client

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.components.PlayerTabOverlay
import net.minecraft.client.multiplayer.ClientPacketListener
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.numbers.StyledFormat
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.Objective
import net.minecraft.world.scores.ReadOnlyScoreInfo
import net.minecraft.world.scores.ScoreHolder
import net.minecraft.world.scores.Scoreboard

internal object TabListApi {
    private val getPlayerInfosMethod by lazy {
        runCatching {
            PlayerTabOverlay::class.java.getDeclaredMethod("getPlayerInfos").apply { isAccessible = true }
        }.getOrNull()
    }

    private val headerField by lazy {
        runCatching {
            PlayerTabOverlay::class.java.getDeclaredField("header").apply { isAccessible = true }
        }.getOrNull()
    }

    private val footerField by lazy {
        runCatching {
            PlayerTabOverlay::class.java.getDeclaredField("footer").apply { isAccessible = true }
        }.getOrNull()
    }

    fun header(tab: PlayerTabOverlay) = runCatching { headerField?.get(tab) as? Component }.getOrNull()
    fun footer(tab: PlayerTabOverlay) = runCatching { footerField?.get(tab) as? Component }.getOrNull()
    fun listed(connection: ClientPacketListener) = connection.listedOnlinePlayers
    fun objective(board: Scoreboard) = board.getDisplayObjective(DisplaySlot.LIST)

    @Suppress("UNCHECKED_CAST")
    fun visible(tab: PlayerTabOverlay) =
        runCatching { getPlayerInfosMethod?.invoke(tab) as? List<PlayerInfo> }.getOrNull()

    fun scoreWidth(font: Font, board: Scoreboard, objective: Objective, player: PlayerInfo): Int {
        val score = board.getPlayerScoreInfo(ScoreHolder.fromGameProfile(player.profile), objective)
        val format = objective.numberFormatOrDefault(StyledFormat.PLAYER_LIST_DEFAULT)
        return font.width(ReadOnlyScoreInfo.safeFormatValue(score, format))
    }
}
