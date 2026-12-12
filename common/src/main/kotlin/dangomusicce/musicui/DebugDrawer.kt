package dangomusicce.musicui

import dangomusicce.i18n.I18n
import dangomusicce.music.CoverCache
import dangomusicce.music.PlaybackView
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.ShapeStyle
import dangomusicce.ui.Theme
import dangomusicce.ui.VectorIcon
import dangomusicce.utils.Color

/**
 * 精简可拖动调试台：默认停靠左上角，拖动标题栏可自由移动，
 * 用于在隐藏原版 HUD 与主窗口的情况下实时调整歌词与灵动岛/点歌台。
 */
internal class DebugDrawer(private val ui: Ui) {

    enum class DebugTab(val label: String) {
        LYRICS("Lyrics"),
        HUD("HUD & Requests"),
    }

    var tab = DebugTab.LYRICS

    /** 调试台的完整矩形（绘制与命中测试共用） */
    var bounds = LayoutBounds()
    private var headerDragArea = LayoutBounds()
    private var returnBtnRect = LayoutBounds()
    private var freecamBtnRect = LayoutBounds()
    private var seekBar = LayoutBounds()

    private var posX = 10f
    private var posY = 10f
    private var draggingWindow = false
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f

    private var seeking = false
    private var seekFraction = 0f

    val isSeeking: Boolean get() = seeking
    val isDraggingWindow: Boolean get() = draggingWindow

    private val gripIcon = VectorIcon.path(filled = true) {
        circle(8.0, 6.0, 1.8)
        circle(16.0, 6.0, 1.8)
        circle(8.0, 12.0, 1.8)
        circle(16.0, 12.0, 1.8)
        circle(8.0, 18.0, 1.8)
        circle(16.0, 18.0, 1.8)
    }

    fun layout(lw: Float, lh: Float): LayoutBounds {
        val w = minOf(316f, lw * 0.38f).coerceAtLeast(minOf(244f, (lw - 16f).coerceAtLeast(160f)))
        val h = minOf(lh - 20f, maxOf(lh * 0.80f, 360f)).coerceAtLeast(minOf(220f, (lh - 16f).coerceAtLeast(140f)))
        val maxX = (lw - w - 6f).coerceAtLeast(6f)
        val maxY = (lh - h - 6f).coerceAtLeast(6f)
        posX = posX.coerceIn(6f, maxX)
        posY = posY.coerceIn(6f, maxY)
        return LayoutBounds(posX, posY, w, h)
    }

    fun contains(mx: Float, my: Float): Boolean = bounds.contains(mx.toInt(), my.toInt())

    fun draw(
        usesAppleLayout: Boolean,
        freecamEnabled: Boolean,
        onFreecam: () -> Unit,
        onExit: () -> Unit,
        drawBody: (LayoutBounds, DebugTab) -> Unit,
    ) {
        val accent = if (usesAppleLayout) Color(0.34f, 0.66f, 1f, 1f) else Color(1f, 0.22f, 0.37f, 1f)
        bounds = layout(ui.lw, ui.lh)
        val borderColor = if (draggingWindow) accent.copy(a = 0.55f) else Color(1f, 1f, 1f, 0.13f)
        ui.ctx.drawShape(bounds, ShapeStyle(Color(0.06f, 0.08f, 0.11f, 0.86f), 14f, 1f, borderColor))

        val pad = 10f
        val innerX = bounds.x + pad
        val innerW = bounds.width - 2f * pad
        val header = LayoutBounds(innerX, bounds.y + 2f, innerW, 34f)
        drawHeader(header, accent, freecamEnabled, onFreecam, onExit)

        val card = LayoutBounds(innerX, header.bottom + 4f, innerW, 56f)
        drawPlaybackCard(card, accent)

        val tabBar = LayoutBounds(innerX, card.bottom + 6f, innerW, 26f)
        drawTabs(tabBar)

        val contentY = tabBar.bottom + 6f
        val content = LayoutBounds(innerX, contentY, innerW, (bounds.bottom - pad - contentY).coerceAtLeast(40f))
        drawBody(content, tab)
    }

    private fun drawHeader(
        header: LayoutBounds,
        accent: Color,
        freecamEnabled: Boolean,
        onFreecam: () -> Unit,
        onExit: () -> Unit,
    ) {
        headerDragArea = LayoutBounds(bounds.x, bounds.y, bounds.width, header.bottom - bounds.y)
        val centerY = header.y + header.height / 2f
        val buttonH = 22f
        val buttonY = centerY - buttonH / 2f
        val buttonTextSize = 10.5f
        val buttonTextPadding = 26f
        val maxButtonW = header.width * 0.35f
        val backLabel = ui.trim(I18n.text("Back"), maxButtonW - buttonTextPadding, buttonTextSize, Theme.FONT_SEMIBOLD)
        val roamLabel = ui.trim(I18n.text("Roam"), maxButtonW - buttonTextPadding, buttonTextSize, Theme.FONT_SEMIBOLD)
        val backW = ui.width(backLabel, buttonTextSize, Theme.FONT_SEMIBOLD) + buttonTextPadding
        val roamW = ui.width(roamLabel, buttonTextSize, Theme.FONT_SEMIBOLD) + buttonTextPadding
        returnBtnRect = LayoutBounds(header.right - backW, buttonY, backW, buttonH)
        freecamBtnRect = LayoutBounds(returnBtnRect.x - 5f - roamW, buttonY, roamW, buttonH)

        val gripColor = if (draggingWindow || ui.hover(headerDragArea)) Theme.TEXT_SECONDARY else Theme.TEXT_TERTIARY
        PlayerIcons.draw(ui.ctx, gripIcon, header.x + 5f, centerY, 12f, gripColor)
        val titleX = header.x + 15f
        val titleSize = 12.5f
        val title = ui.trim(I18n.text("Debug mode"), freecamBtnRect.x - titleX - 6f, titleSize, Theme.FONT_SEMIBOLD)
        ui.text(title, titleX, centerY - titleSize / 2f, titleSize, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)

        val roamFill = when {
            !freecamEnabled -> Color(1f, 1f, 1f, 0.04f)
            ui.hover(freecamBtnRect) -> accent.copy(a = 0.35f)
            else -> Theme.CARD
        }
        val roamColor = if (freecamEnabled) Theme.TEXT_PRIMARY else Theme.TEXT_TERTIARY
        ui.ctx.drawShape(freecamBtnRect, ShapeStyle(roamFill, 11f))
        PlayerIcons.draw(ui.ctx, SettingsIcons.eye, freecamBtnRect.x + 11f, centerY, 12f, roamColor)
        ui.text(roamLabel, freecamBtnRect.x + 20f, centerY - buttonTextSize / 2f,
            buttonTextSize, roamColor, Theme.FONT_SEMIBOLD)
        if (freecamEnabled) ui.hits += freecamBtnRect to onFreecam

        val backFill = if (ui.hover(returnBtnRect)) Theme.CARD_HOVER else Theme.CARD
        ui.ctx.drawShape(returnBtnRect, ShapeStyle(backFill, 6f))
        PlayerIcons.draw(ui.ctx, SettingsIcons.backArrow, returnBtnRect.x + 11f, centerY, 12f, Theme.TEXT_PRIMARY)
        ui.text(backLabel, returnBtnRect.x + 20f, centerY - buttonTextSize / 2f,
            buttonTextSize, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
        ui.hits += returnBtnRect to onExit
    }

    private fun drawPlaybackCard(card: LayoutBounds, accent: Color) {
        ui.ctx.drawShape(card, ShapeStyle(Color(1f, 1f, 1f, 0.055f), 10f, 1f, Color(1f, 1f, 1f, 0.08f)))

        val snap = PlaybackView.snapshot()
        val track = snap.track
        val pad = 7f
        if (track == null) {
            seekBar = LayoutBounds()
            val hintSize = 10.5f
            val hint = ui.trim(I18n.text("Play a song first to preview live lyrics"), card.width - 2f * pad, hintSize)
            ui.text(hint, card.x + (card.width - ui.width(hint, hintSize)) / 2f,
                card.y + (card.height - hintSize) / 2f, hintSize, Theme.TEXT_SECONDARY)
            return
        }

        val cover = LayoutBounds(card.x + pad, card.y + 6f, 34f, 34f)
        ui.drawAppleCover(cover, CoverCache.track(track), cropSquare = true, radius = 6f)

        val centerY = cover.y + cover.height / 2f
        val buttonSize = 22f
        val buttonY = centerY - buttonSize / 2f
        val buttonGap = 2f
        val nextBtn = LayoutBounds(card.right - pad - buttonSize, buttonY, buttonSize, buttonSize)
        val playBtn = LayoutBounds(nextBtn.x - buttonGap - buttonSize, buttonY, buttonSize, buttonSize)
        val prevBtn = LayoutBounds(playBtn.x - buttonGap - buttonSize, buttonY, buttonSize, buttonSize)

        val textX = cover.right + 7f
        val textW = prevBtn.x - textX - 4f
        val titleSize = 11.5f
        val artistSize = 10f
        val title = ui.trim(track.name, textW, titleSize, Theme.FONT_SEMIBOLD)
        val artists = ui.trim(track.artists.joinToString(" / "), textW, artistSize)
        ui.text(title, textX, centerY - titleSize - 1f, titleSize, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
        ui.text(artists, textX, centerY + 1f, artistSize, Theme.TEXT_SECONDARY)

        val transportEnabled = !snap.remote
        val playIcon = if (snap.playing) PlayerIcons.cardPause else PlayerIcons.cardPlay
        drawTransportButton(prevBtn, PlayerIcons.cardPrevious, transportEnabled) { PlaybackView.previous() }
        drawTransportButton(playBtn, playIcon, transportEnabled, filled = true) { PlaybackView.togglePause() }
        drawTransportButton(nextBtn, PlayerIcons.cardNext, transportEnabled) { PlaybackView.next() }

        val timeSize = 9.5f
        val position = fmtTime(snap.positionMs).padStart(5, '0')
        val duration = fmtTime(snap.durationMs).padStart(5, '0')
        val time = ui.trim("$position / $duration", card.width - 2f * pad - 26f, timeSize)
        val timeX = card.right - pad - ui.width(time, timeSize)
        val seekX = card.x + pad
        val seekW = timeX - 6f - seekX
        val seekH = 12f
        val seekY = card.bottom - 3f - seekH
        seekBar = LayoutBounds(seekX, seekY, seekW, seekH)

        val fraction = if (seeking) seekFraction
            else (snap.positionMs.toFloat() / snap.durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        val seekCenterY = seekY + seekH / 2f
        val trackH = 2.5f
        val trackY = seekCenterY - trackH / 2f
        ui.ctx.drawShape(LayoutBounds(seekX, trackY, seekW, trackH),
            ShapeStyle(Color(1f, 1f, 1f, 0.12f), trackH / 2f))
        val fillW = seekW * fraction
        if (fillW > 0f) {
            ui.ctx.drawShape(LayoutBounds(seekX, trackY, fillW, trackH), ShapeStyle(accent, trackH / 2f))
        }
        val thumbRadius = 2.5f
        ui.ctx.drawShape(LayoutBounds(seekX + fillW - thumbRadius, seekCenterY - thumbRadius, 5f, 5f),
            ShapeStyle(accent, thumbRadius))
        ui.text(time, timeX, seekCenterY - timeSize / 2f, timeSize, Theme.TEXT_SECONDARY)
    }

    private fun drawTransportButton(
        bounds: LayoutBounds,
        icon: VectorIcon,
        enabled: Boolean,
        filled: Boolean = false,
        action: () -> Unit,
    ) {
        val fill = when {
            enabled && ui.hover(bounds) -> Theme.CARD_HOVER
            filled -> Color(1f, 1f, 1f, 0.09f)
            else -> null
        }
        if (fill != null) ui.ctx.drawShape(bounds, ShapeStyle(fill, bounds.height / 2f))
        val color = if (enabled) Theme.TEXT_PRIMARY else Theme.TEXT_TERTIARY
        PlayerIcons.draw(ui.ctx, icon, bounds.x + bounds.width / 2f, bounds.y + bounds.height / 2f, 11f, color)
        if (enabled) ui.hits += bounds to action
    }

    private fun drawTabs(tabBar: LayoutBounds) {
        ui.ctx.drawShape(tabBar, ShapeStyle(Color(0f, 0f, 0f, 0.24f), 8f, 1f, Color(1f, 1f, 1f, 0.055f)))
        val tabW = tabBar.width / DebugTab.values().size
        val tabSize = 10.5f
        for (option in DebugTab.values()) {
            val rect = LayoutBounds(tabBar.x + option.ordinal * tabW, tabBar.y, tabW, tabBar.height)
            val active = option == tab
            if (active) {
                val pill = LayoutBounds(rect.x + 2f, rect.y + 2f, rect.width - 4f, rect.height - 4f)
                ui.ctx.drawShape(pill, ShapeStyle(Color(1f, 1f, 1f, 0.13f), 6.5f))
            }
            val label = ui.trim(I18n.text(option.label), rect.width - 8f, tabSize, Theme.FONT_SEMIBOLD)
            ui.text(label, rect.x + (rect.width - ui.width(label, tabSize, Theme.FONT_SEMIBOLD)) / 2f,
                rect.y + (rect.height - tabSize) / 2f, tabSize,
                if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
            ui.hits += rect to { tab = option }
        }
    }

    // ---------------------------------------------------------------- 拖动与进度控制

    fun mouseDown(mx: Float, my: Float, button: Int): Boolean {
        if (button != 0) return false
        val ix = mx.toInt()
        val iy = my.toInt()
        if (seekBar.width > 0f && seekBar.expand(3f, 0f).contains(ix, iy)) {
            val snap = PlaybackView.snapshot()
            if (snap.track != null && !snap.remote && snap.durationMs > 0L) {
                seeking = true
                seekFraction = ((mx - seekBar.x) / seekBar.width).coerceIn(0f, 1f)
                return true
            }
        }
        if (headerDragArea.contains(ix, iy) &&
            !returnBtnRect.contains(ix, iy) &&
            !freecamBtnRect.contains(ix, iy)
        ) {
            draggingWindow = true
            dragOffsetX = mx - bounds.x
            dragOffsetY = my - bounds.y
            return true
        }
        return false
    }

    fun mouseDragged(mx: Float, my: Float) {
        if (draggingWindow) {
            val maxX = (ui.lw - bounds.width - 6f).coerceAtLeast(6f)
            val maxY = (ui.lh - bounds.height - 6f).coerceAtLeast(6f)
            posX = (mx - dragOffsetX).coerceIn(6f, maxX)
            posY = (my - dragOffsetY).coerceIn(6f, maxY)
            return
        }
        if (seeking && seekBar.width > 0f) {
            seekFraction = ((mx - seekBar.x) / seekBar.width).coerceIn(0f, 1f)
        }
    }

    fun mouseReleased(mx: Float) {
        draggingWindow = false
        if (!seeking) return
        seeking = false
        val snap = PlaybackView.snapshot()
        if (snap.track != null && !snap.remote && snap.durationMs > 0L && seekBar.width > 0f) {
            val frac = ((mx - seekBar.x) / seekBar.width).coerceIn(0f, 1f)
            PlaybackView.seek((snap.durationMs * frac).toLong())
        }
    }

    fun cancelInteractions() {
        seeking = false
        draggingWindow = false
    }
}
