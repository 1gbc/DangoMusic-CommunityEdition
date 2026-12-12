package dangomusicce.client

import dangomusicce.ui.LayoutBounds
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.PlayerInfo
import net.minecraft.world.level.GameType
import net.minecraft.world.scores.criteria.ObjectiveCriteria

/** Measure the visible vanilla player list in physical pixels for lyrics and HUD placement. */
internal object PlayerListOverlay {
    private var tabLayerSeenThisFrame = false
    private var tabLayerCanceledThisFrame = false
    private var tabLayerHiddenPrevFrame = false

    private val fallbackOrder = Comparator<PlayerInfo> { a, b ->
        val teamCompare = (a.team?.name.orEmpty()).compareTo(b.team?.name.orEmpty())
        val specCompare = (a.gameMode == GameType.SPECTATOR).compareTo(b.gameMode == GameType.SPECTATOR)
        if (specCompare != 0) specCompare
        else if (teamCompare != 0) teamCompare
        else a.profile.name.compareTo(b.profile.name, ignoreCase = true)
    }

    fun beginFrame() {
        tabLayerSeenThisFrame = false
        tabLayerCanceledThisFrame = false
    }

    fun onTabLayerPre(canceled: Boolean) {
        tabLayerSeenThisFrame = true
        tabLayerCanceledThisFrame = canceled
    }

    fun endFrame() {
        tabLayerHiddenPrevFrame = !tabLayerSeenThisFrame || tabLayerCanceledThisFrame
    }

    fun bounds(mc: Minecraft): LayoutBounds? {
        if (mc.options.hideGui || tabLayerHiddenPrevFrame) return null
        val level = mc.level ?: return null
        if (mc.player == null) return null
        val connection = mc.connection ?: return null
        val scoreboard = level.scoreboard
        val objective = TabListApi.objective(scoreboard)
        val visible = mc.options.keyPlayerList.isDown &&
            (!mc.isLocalServer || TabListApi.listed(connection).size > 1 || objective != null)
        if (!visible) return null

        val screenWidth = mc.window.guiScaledWidth
        val screenHeight = mc.window.guiScaledHeight
        if (screenWidth <= 0 || screenHeight <= 0) return null

        val tabList = mc.gui.tabList
        val infos = TabListApi.visible(tabList) ?: TabListApi.listed(connection).sortedWith(fallbackOrder).take(80)

        val font = mc.font
        val spaceWidth = font.width(" ")
        var nameWidth = 0
        var scoreWidth = 0
        for (info in infos) {
            nameWidth = maxOf(nameWidth, font.width(tabList.getNameForDisplay(info)))
            if (objective != null && objective.renderType != ObjectiveCriteria.RenderType.HEARTS) {
                val w = TabListApi.scoreWidth(font, scoreboard, objective, info)
                if (w > 0) scoreWidth = maxOf(scoreWidth, spaceWidth + w)
            }
        }

        val count = infos.size
        var rows = count
        var cols = 1
        while (rows > 20) {
            cols++
            rows = (count + cols - 1) / cols
        }

        val showHeads = mc.isLocalServer || connection.connection.isEncrypted
        val scoreSlot = when {
            objective == null -> 0
            objective.renderType == ObjectiveCriteria.RenderType.HEARTS -> 90
            else -> scoreWidth
        }
        val maxWidth = (screenWidth - 50).coerceAtLeast(1)
        val colWidth = minOf(
            cols * ((if (showHeads) 9 else 0) + nameWidth + scoreSlot + 13),
            maxWidth,
        ) / cols
        var boxWidth = (colWidth * cols + (cols - 1) * 5).coerceAtLeast(0)

        val header = TabListApi.header(tabList)
        val footer = TabListApi.footer(tabList)
        val headerLines = header?.let { font.split(it, maxWidth) }
        if (headerLines != null) {
            for (line in headerLines) boxWidth = maxOf(boxWidth, font.width(line))
        }
        val footerLines = footer?.let { font.split(it, maxWidth) }
        if (footerLines != null) {
            for (line in footerLines) boxWidth = maxOf(boxWidth, font.width(line))
        }

        val left = (screenWidth / 2 - boxWidth / 2 - 1).toFloat()
        val right = (screenWidth / 2 + boxWidth / 2 + 1).toFloat()
        val top = 9f
        var bottom = 10
        if (headerLines != null) bottom += headerLines.size * 9 + 1
        bottom += rows * 9
        if (footerLines != null) bottom += 1 + footerLines.size * 9

        val sx = mc.window.width.toFloat() / screenWidth.toFloat()
        val sy = mc.window.height.toFloat() / screenHeight.toFloat()
        return LayoutBounds(left * sx, top * sy, (right - left) * sx, (bottom.toFloat() - top) * sy)
    }
}
