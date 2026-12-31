package dangomusicce.musicui

import dangomusicce.gfx.Texture

import dangomusicce.i18n.I18n
import dangomusicce.music.AppleMusicSource

import dangomusicce.DangoClient
import dangomusicce.module.values.IntValue
import dangomusicce.music.CoverCache
import dangomusicce.music.MusicScreen
import dangomusicce.music.NeteaseApi
import dangomusicce.music.CloudDrives
import dangomusicce.music.MusicSource
import dangomusicce.music.MusicSources
import dangomusicce.music.NativeAccounts
import dangomusicce.music.QishuiMusicSource
import dangomusicce.platform.Keys
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.Vec2
import dangomusicce.ui.ShadowStyle
import dangomusicce.ui.GlassStyle
import dangomusicce.ui.ShapeStyle
import dangomusicce.ui.Theme
import dangomusicce.utils.Color

import kotlin.math.max
import kotlin.math.min

/**
 * 左侧玻璃侧栏：搜索框 / 主页 · 排行榜 · 正在播放 · 一起听 / 我的歌单 / 设置 / 账号。
 * 选中项使用柔和的连续曲率底色，保留上下边错开的滑动动画。
 */
internal class Sidebar(private val screen: MusicScreen, private val hiddenLibraryRows: IntValue) {
    private val ui = screen.ui

    // 搜索框
    var searchText = ""
    var searchFocused = false
    var searchRect = LayoutBounds()
        private set

    // 歌单列表：滚动目标（行）和平滑后的当前位置
    var listArea = LayoutBounds()
        private set
    private var scroll = 0
    private var scrollPos = 0f

    // 选中块：本帧算出的目标，下一帧往那里动
    private var selKey = ""
    private var selTarget: LayoutBounds? = null
    private var pillKey = ""
    private var pillTop = 0f
    private var pillBot = 0f
    private var pillAlpha = 0f
    private var pillFromTop = 0f
    private var pillFromBot = 0f
    private var pillAt = 0L
    private var pillDown = false

    private val MENU_ITEM_H = 30f

    /** Keep the sidebar quiet: navigation gets the contrast, not the glass rim. */
    private val SIDEBAR_GLASS = Theme.GLASS_SIDEBAR.copy(
        tint = Color(0.10f, 0.09f, 0.11f, 0.30f),
        maxLuma = 0.27f, saturation = 1.10f, frost = 0.85f,
        refraction = 4f, bevel = 14f, dispersion = 0.06f, highlight = 0.18f,
        shadow = ShadowStyle(Color(0f, 0f, 0f, 0.12f), 14f, Vec2(0f, -3f)),
    )
    private val ROW_H = 34f
    private val ROW_STEP = 38f
    private val ROW_INSET = 10f
    private val ROW_TEXT = Theme.TEXT_PRIMARY.copy(a = 0.86f)
    private val ROW_SELECTION = Color(1f, 1f, 1f, 0.105f)
    private val APPLE_CHECK_MARK = Color.fromHex("#23303B")
    private val appleAccent get() = if (screen.appleSidebarUsesDarkGlass) RED else APPLE_SIDEBAR_BLUE

    /** 音源菜单的液态玻璃：比侧栏更暗、更磨砂，保证上面的字看得清 */
    private val MENU_GLASS = GlassStyle(
        radius = 14f,
        tint = Color(0.05f, 0.05f, 0.07f, 0.55f),
        maxLuma = 0.22f,
        saturation = 1.4f,
        frost = 0.9f,
        refraction = 12f,
        bevel = 12f,
        dispersion = 0.3f,
        highlight = 1.1f,
        shadow = ShadowStyle(Color(0f, 0f, 0f, 0.30f), 18f, Vec2(0f, -4f)),
    )

    /** 底部账号栏的音源菜单是否展开 */
    var menuOpen = false
    /** 本帧音源菜单和打开它的按钮的区域（点到这些以外的地方就收起菜单） */
    private val menuRects = mutableListOf<LayoutBounds>()

    fun isMenuHit(b: LayoutBounds): Boolean = menuRects.any { it === b }

    // 音源菜单的弹簧动画：sw 横向、sh 纵向的展开程度（0 收起，1 展开；弹出时会略微冲过 1 再弹回来）
    private var sw = 0f
    private var vw = 0f
    private var sh = 0f
    private var vh = 0f
    private var frameNanos = 0L

    // 搜索框：聚焦程度（聚焦时略微冲过 1 再回来）、点一下 / 回车时的轻微回弹
    private val searchFocus = Spring(260f, 17f)
    private val searchPress = Spring(420f, 13f)
    // 设置按钮：选中程度（颜色渐变）、点击时先缩一下再弹回来
    private val settingsOn = Spring(240f, 24f)
    private val settingsPress = Spring(420f, 13f)
    /** 上一帧音源按钮的位置：菜单从这里"长"出来、缩回这里 */
    private var chipRect = LayoutBounds()
    private var appleLibraryExpanded = true
    private var editingAppleLibrary = false

    private data class AppleRow(val icon: String, val label: String, val active: Boolean, val action: () -> Unit)

    fun drawAppleSearch(box: LayoutBounds) {
        searchRect = box
        if (screen.neteaseUsesAppleLayout) {
            ui.drawNeteaseAppleSearchField(box, searchText, I18n.text("Search"), searchFocused,
                box.x + 19f, 18f, box.x + 36f, box.right - if (searchText.isEmpty()) 12f else 36f, 12f)
        } else drawAppleSearchAppearance(box)
        ui.hits += box to { searchFocused = true }
        if (searchText.isNotEmpty()) {
            val clear = LayoutBounds(box.right - 30f, box.y + 4f, 24f, box.height - 8f)
            SidebarIcons.draw(ui.ctx, "clear", clear.x + 12f, clear.y + clear.height / 2f, Theme.TEXT_SECONDARY, 13f)
            ui.hits.add(ui.hits.lastIndex, clear to {
                searchText = ""
                screen.appleSearchEdited()
                searchFocused = true
            })
        }
    }

    private fun drawAppleSearchAppearance(box: LayoutBounds) {
        ui.card(box, if (searchFocused) Theme.CARD_HOVER else Theme.CARD, box.height / 2f)
        if (searchFocused) ui.ctx.drawShape(box, ShapeStyle(Color.TRANSPARENT, box.height / 2f, 1.8f, APPLE_CONTROL_BLUE))
        SidebarIcons.draw(ui.ctx, "search", box.x + 19f, box.y + box.height / 2f,
            if (searchFocused) APPLE_CONTROL_BLUE else Theme.TEXT_PRIMARY, 18f)
        val width = (box.width - 72f).coerceAtLeast(0f)
        val caret = if (searchFocused && caretVisible()) "|" else ""
        val value = if (searchText.isEmpty()) caret + I18n.text("Search") else searchText + caret
        var visible = value
        if (searchText.isNotEmpty()) {
            while (visible.length > 1 && ui.width(visible, 12f) > width) visible = visible.drop(1)
        } else visible = ui.trim(visible, width, 12f)
        ui.text(visible, box.x + 36f, box.y + 11f, 12f,
            if (searchText.isEmpty() && !searchFocused) Theme.TEXT_TERTIARY else Theme.TEXT_PRIMARY)
    }

    /** 菜单正在显示（展开中、展开着或正在收起） */
    private val menuVisible: Boolean get() = menuOpen || sw > 0.004f || sh > 0.004f

    fun scrollBy(rows: Int) {
        scroll += rows
    }

    fun draw(side: LayoutBounds) {
        val ctx = ui.ctx
        val page = ScreenState.page
        val apple = screen.usesAppleLayout
        val darkGlass = screen.appleSidebarUsesDarkGlass
        val glassStyle = SIDEBAR_GLASS
        if (apple && !darkGlass) screen.coverBackdrop.drawControlBackground(side, glassStyle.radius)
        else ctx.drawGlass(side, glassStyle)
        drawSelectionPill(side, apple)
        var newKey = ""
        var newTarget: LayoutBounds? = null
        val x = side.x + 12f
        val iw = side.width - 24f
        var y = side.y + 14f

        menuRects.clear()
        val now = System.nanoTime()
        val dt = if (frameNanos == 0L) 0.016f else ((now - frameNanos) / 1e9f).coerceIn(0f, 0.05f)
        frameNanos = now
        stepMenu(dt)
        searchFocus.step(if (searchFocused) 1f else 0f, dt)
        searchPress.step(0f, dt)
        settingsOn.step(if (page == Page.SETTINGS) 1f else 0f, dt)
        settingsPress.step(0f, dt)
        val menuNow = if (menuVisible) menuRect(side) else null
        searchRect = LayoutBounds()
        if (!apple) {
            // 搜索框：放大镜 + 输入。点击区域固定，动画只改画出来的样子：
            // 聚焦时框微微鼓起、外面一圈淡红光晕、描边和放大镜渐变成红色，提示文字往右滑走淡出
            val searchH = 34f
            searchRect = LayoutBounds(x, y, iw, searchH)
            val f = searchFocus.x
            val fc = f.coerceIn(0f, 1f)
            val grow = f * 0.75f + searchPress.x * 1.5f
            val box = LayoutBounds(x - grow, y - grow * 0.5f, iw + grow * 2f, searchH + grow)
            val br = box.height / 2f
            ui.card(box, mix(Color(1f, 1f, 1f, 0.075f), Color(1f, 1f, 1f, 0.12f), fc), br)
            if (fc > 0.01f) ctx.drawShape(box, ShapeStyle(Color.TRANSPARENT, br, 0.75f, RED.copy(a = fc * 0.55f)))
            val glass = mix(Theme.TEXT_SECONDARY, RED, fc)
            val my = y + searchH / 2f
            SidebarIcons.draw(ctx, "search", x + 17f, my, glass, 18f)
            val caret = if (searchFocused && caretVisible()) "|" else ""
            val maxW = searchRect.right - 10f - (x + 30f)
            if (searchText.isEmpty()) {
                val fade = (1f - fc * 1.3f).coerceIn(0f, 1f)
                if (fade > 0.01f) {
                    val ph = I18n.text("Search songs...")
                    ui.text(ui.trim(ph, maxW - 12f * fc, 12f), x + 30f + 12f * fc, my - 6f, 12f, Theme.TEXT_TERTIARY.copy(a = Theme.TEXT_TERTIARY.a * fade))
                }
                if (caret.isNotEmpty()) ui.text(caret, x + 30f, my - 6f, 12f, Theme.TEXT_PRIMARY)
            } else {
                var visible = searchText + caret
                while (visible.length > 1 && ui.width(visible, 12f) > maxW) visible = visible.substring(1)   // 太长时显示末尾
                ui.text(visible, x + 30f, my - 6f, 12f, Theme.TEXT_PRIMARY)
            }
            ui.hits += searchRect to {
                if (!searchFocused) searchPress.v -= 6f
                searchFocused = true
            }
            y += 48f
        }

        fun section(label: String) {
            ui.text(label, side.x + ROW_INSET + 9f, y, 10f, Theme.TEXT_TERTIARY, Theme.FONT_SEMIBOLD)
            y += 22f
        }

        fun nav(glyph: String, label: String, active: Boolean, clip: LayoutBounds? = null, checked: Boolean? = null, action: () -> Unit) {
            val row = LayoutBounds(side.x + ROW_INSET, y, side.width - ROW_INSET * 2f, ROW_H)
            val hit = clip?.let(row::intersect) ?: row
            val highlight = if (apple) appleRowHighlight(row) else row
            if (active) {
                newKey = "nav:$glyph"
                newTarget = clip?.let(highlight::intersect) ?: highlight
            } else if (ui.hover(hit)) {
                if (apple) ui.card(highlight, APPLE_ROW_HOVER, APPLE_ROW_RADIUS)
                else ui.card(row, Theme.CARD, row.height / 2f)
            }
            if (apple) {
                drawAppleNavLabel(row, glyph, label, active, checked)
            } else {
                val center = row.y + ROW_H / 2f
                SidebarIcons.draw(ctx, glyph, row.x + 19f, center, RED.copy(a = if (active) 1f else 0.9f))
                val textX = row.x + 40f
                ui.text(ui.trim(label, (row.right - textX - 6f).coerceAtLeast(0f), 12.5f, Theme.FONT_MEDIUM),
                    textX, row.y + 11.5f, 12.5f, if (active) Theme.TEXT_PRIMARY else ROW_TEXT, Theme.FONT_MEDIUM)
            }
            ui.hits += hit to action
            y += ROW_STEP
        }

        val footerH = 92f
        if (screen.appleNavigation) {
            val selected = ScreenState.appleSection
            fun appleRow(icon: String, item: AppleMusicSource.Section) = AppleRow(icon, item.label,
                page == Page.APPLE_BROWSE && selected == item) { screen.openAppleSection(item) }
            nav("search", I18n.text("Search"), page == Page.SEARCH) { screen.openAppleSearch() }
            nav("⌂", I18n.text("Home"), page == Page.HOME) { screen.go(Page.HOME) }
            for (item in listOf(appleRow("discover", AppleMusicSource.Section.DISCOVER),
                appleRow("radio", AppleMusicSource.Section.RADIO))) {
                nav(item.icon, I18n.text(item.label), item.active, action = item.action)
            }
            nav("♬", I18n.text("Music group"), page == Page.GROUP) { screen.go(Page.GROUP) }
            y += 12f
            val header = LayoutBounds(side.x + ROW_INSET, y, side.width - 2f * ROW_INSET, 26f)
            val editLabel = I18n.text(if (editingAppleLibrary) "Done editing library" else "Edit library")
            val editWidth = ui.width(editLabel, 10f, Theme.FONT_SEMIBOLD) + 18f
            val edit = LayoutBounds(header.right - editWidth, y, editWidth, header.height)
            ui.text(I18n.text("LIBRARY"), header.x + 9f, y + 5f, 10f, Theme.TEXT_TERTIARY, Theme.FONT_SEMIBOLD)
            ui.text(editLabel, edit.x + 9f, y + 5f, 10f, if (ui.hover(edit)) Theme.TEXT_SECONDARY else Theme.TEXT_TERTIARY, Theme.FONT_SEMIBOLD)
            ui.hits += edit to {
                editingAppleLibrary = !editingAppleLibrary
                appleLibraryExpanded = true
                scroll = 0
                scrollPos = 0f
            }
            if (!editingAppleLibrary) {
                SidebarIcons.drawApple(ctx, if (appleLibraryExpanded) "down" else "right", edit.x - 8f, y + 11f, Theme.TEXT_SECONDARY, 11f)
                ui.hits += header.copy(width = edit.x - header.x) to { appleLibraryExpanded = !appleLibraryExpanded }
            }
            y += header.height
            listArea = LayoutBounds(side.x + ROW_INSET, y, side.width - 2f * ROW_INSET,
                (side.bottom - footerH - y).coerceAtLeast(0f))
            if (appleLibraryExpanded && listArea.height > 0f) {
                val library = AppleMusicSource.libraryEntry()
                val favorites = AppleMusicSource.favoritesEntry()
                // Keep these positions stable because they are saved in the visibility mask.
                val fixed = listOf(
                    appleRow("pin", AppleMusicSource.Section.PINNED),
                    appleRow("clock", AppleMusicSource.Section.RECENT),
                    appleRow("artist", AppleMusicSource.Section.ARTISTS),
                    appleRow("album", AppleMusicSource.Section.ALBUMS),
                    AppleRow("♫", "Songs", page == Page.PLAYLIST && ScreenState.opened?.id == library.id) { screen.openPlaylist(library, null) },
                    appleRow("user", AppleMusicSource.Section.FOR_YOU),
                    AppleRow("screen", "TV & Movies", false) { screen.openAppleWebsite("https://tv.apple.com/") },
                    AppleRow("video", "Music Videos", false) { screen.openAppleWebsite("https://music.apple.com/library/music-videos") },
                    appleRow("genre", AppleMusicSource.Section.GENRES),
                    appleRow("compilation", AppleMusicSource.Section.COMPILATIONS),
                    AppleRow("star", "Favorite songs", page == Page.PLAYLIST && ScreenState.opened?.id == favorites.id) { screen.openPlaylist(favorites, null) },
                    AppleRow("≡", "Now Playing", page == Page.QUEUE) { screen.go(Page.QUEUE) },
                )
                val entries = fixed.mapIndexedNotNull { index, entry ->
                    val mask = 1 shl index
                    val visible = hiddenLibraryRows.value and mask == 0
                    when {
                        editingAppleLibrary -> entry.copy(active = false, action = {
                            hiddenLibraryRows.setValue(hiddenLibraryRows.value xor mask)
                        }) to visible
                        visible -> entry to null
                        else -> null
                    }
                } + Library.playlists.filter { !editingAppleLibrary && it.id != library.id }.map { playlist ->
                    AppleRow("≡", playlist.name, page == Page.PLAYLIST && ScreenState.opened?.id == playlist.id) {
                        screen.openPlaylist(playlist, null)
                    } to null
                }
                val rowStep = ROW_STEP
                val count = (listArea.height / rowStep).toInt().coerceAtLeast(1)
                scroll = scroll.coerceIn(0, (entries.size - count).coerceAtLeast(0))
                scrollPos = ui.easeScroll(scrollPos, scroll, count * 3)
                val first = kotlin.math.floor(scrollPos).toInt()
                val clip = if (menuNow != null) listArea.copy(height = (minOf(listArea.bottom, menuNow.y - 4f) - listArea.y).coerceAtLeast(0f)) else listArea
                ui.beginClip(clip)
                y -= (scrollPos - first) * rowStep
                for ((entry, checked) in entries.drop(first).take(count + 2)) {
                    if (y >= clip.bottom) break
                    nav(entry.icon, I18n.text(entry.label), entry.active, clip = clip, checked = checked, action = entry.action)
                }
                ui.endClip()
            }
        } else {
            if (apple) nav("search", I18n.text("Search"), page == Page.SEARCH) { screen.openAppleSearch() }
            nav("⌂", I18n.text("Home"), page == Page.HOME) { screen.go(Page.HOME) }
            nav("▤", I18n.text("Charts"), page == Page.CHARTS) { screen.go(Page.CHARTS) }
            nav(if (apple) "nowPlaying" else "♫", I18n.text("Now Playing"), page == Page.QUEUE) { screen.go(Page.QUEUE) }
            nav("♬", I18n.text("Music group"), page == Page.GROUP) { screen.go(Page.GROUP) }
            val netease = MusicSources.selected == MusicSource.NETEASE
            val playlists = Library.playlists
            // 云盘是固定入口，不跟着歌单滚动；列表未加载完时也允许直接打开。
            CloudDrives.entry(MusicSources.selected)?.let { cloud ->
                nav("☁", I18n.text("Cloud drive"), page == Page.PLAYLIST && ScreenState.opened?.id == cloud.id) {
                    screen.openPlaylist(cloud, null)
                }
            }
            y += 14f
            section(I18n.text(if (MusicSources.selected == MusicSource.APPLE) "LIBRARY" else "MY PLAYLISTS"))

            // 歌单列表（底部留出按钮和账号的位置）
            val rowH = ROW_STEP
            val listInset = ROW_INSET
            listArea = LayoutBounds(side.x + listInset, y, side.width - listInset * 2f, max(0f, side.bottom - footerH - y))
            val rows = max(1, (listArea.height / rowH).toInt())
            val list = playlists.filterNot { it.id == CloudDrives.id(MusicSources.selected) }
            scroll = scroll.coerceIn(0, max(0, list.size - rows))
            scrollPos = ui.easeScroll(scrollPos, scroll, rows * 3)
            val firstOwned = list.indexOfFirst { it.owned && it.likedPlaylist }
                .takeIf { it >= 0 } ?: list.indexOfFirst { it.owned }
            val first = kotlin.math.floor(scrollPos).toInt()
            val frac = scrollPos - first
            // 音源菜单打开时，歌单只画到菜单上沿：文字是最后统一画的，不让出来会透过菜单显示
            val listShown = if (menuNow != null) LayoutBounds(listArea.x, listArea.y, listArea.width,
                max(0f, kotlin.math.min(listArea.bottom, menuNow.y - 4f) - listArea.y)) else listArea
            ui.beginClip(listShown)
            for (r in 0..rows) {
                val i = first + r
                if (i < 0) continue
                if (i >= list.size) break
                val p = list[i]
                val row = LayoutBounds(listArea.x, listArea.y + (r - frac) * rowH, listArea.width, ROW_H)
                val active = page == Page.PLAYLIST && ScreenState.opened?.id == p.id
                val highlight = if (apple) appleRowHighlight(row) else row
                if (active) {
                    newKey = "pl:${p.id}"
                    newTarget = highlight.intersect(listShown)
                } else if (ui.hover(row.intersect(listShown))) {
                    if (apple) ui.card(highlight, APPLE_ROW_HOVER, APPLE_ROW_RADIUS)
                    else ui.card(row, Theme.CARD, row.height / 2f)
                }
                val liked = netease && i == firstOwned   // 第一个自己的歌单就是"我喜欢的音乐"
                if (apple) {
                    val cover = if (netease && !liked) CoverCache.playlist(p) else null
                    drawAppleNavLabel(row, if (liked) "♥" else "≡", p.name, active, artwork = cover)
                    ui.hits += row.intersect(listShown) to { screen.openPlaylist(p, null) }
                    continue
                }
                // 歌单封面的小缩略图；"我喜欢的音乐"和还没加载出封面的照旧画图标
                val thumb = if (liked || p.coverUrl.isEmpty()) null else CoverCache.playlistRounded(p, 0.22f)
                if (thumb != null) ui.drawCover(LayoutBounds(row.x + 7f, row.y + 5f, 24f, 24f), thumb)
                else SidebarIcons.draw(ctx, if (liked) "♥" else "≡", row.x + 19f, row.y + ROW_H / 2f, RED.copy(a = 0.9f))
                ui.text(ui.trim(p.name, row.right - 10f - (row.x + 40f), 12.5f), row.x + 40f, row.y + 11.5f, 12.5f, if (active) Theme.TEXT_PRIMARY else ROW_TEXT)
                ui.hits += row.intersect(listShown) to { screen.openPlaylist(p, null) }
            }
            ui.endClip()
            if (list.isEmpty() && (menuNow == null || listArea.y + 18f < menuNow.y)) {
                val loggedIn = loggedIn(MusicSources.selected)
                val msg = if (Library.playlistsLoading) I18n.text("Loading...") else if (MusicSources.selected == MusicSource.APPLE && dangomusicce.music.AppleWebPlayer.connected && !loggedIn) I18n.text("Restoring login or checking library access") else if (loggedIn) I18n.text("No playlists") else I18n.text("Log in to see your playlists")
                ui.text(msg, x + 2f, listArea.y + 6f, 11f, Theme.TEXT_TERTIARY)
                if (Library.playlistsLoading) ui.progressBar(LayoutBounds(x + 2f, listArea.y + 24f, iw - 4f, 3f), null)
            }
        }

        // 设置按钮（歌单会在打开播放器时自动刷新，不需要刷新按钮）；被音源菜单盖住时不画
        val settingsY = side.bottom - footerH + 8f
        if (menuNow == null || menuNow.y > settingsY + 32f) drawSettingsButton(x, iw, settingsY, page, apple)

        drawAccount(side)
        if (menuNow != null) drawSourceMenu(side, menuRect(side), apple)

        // 下一帧选中块往这里动
        selKey = newKey
        selTarget = newTarget
    }

    private fun appleRowHighlight(row: LayoutBounds) =
        LayoutBounds(row.x, row.y + 2f, row.width, row.height - 4f)

    private fun drawAppleNavLabel(row: LayoutBounds, glyph: String, label: String, active: Boolean,
                                  checked: Boolean? = null, artwork: Texture? = null) {
        val center = row.y + row.height / 2f
        val offset = if (checked == null) 0f else 16f
        if (checked != null) {
            val box = LayoutBounds(row.x + 9f, center - 5.5f, 11f, 11f)
            if (checked) {
                ui.card(box, appleAccent, 3f)
                SidebarIcons.drawApple(ui.ctx, "check", box.x + 5.5f, center, APPLE_CHECK_MARK, 10f)
            } else {
                ui.ctx.drawShape(box, ShapeStyle(Color.TRANSPARENT, 3f, 1f, Theme.TEXT_SECONDARY))
            }
        }
        if (artwork != null) {
            ui.drawAppleCover(LayoutBounds(row.x + 8f + offset, center - 9f, 18f, 18f), artwork, cropSquare = true, radius = 2.5f)
        } else {
            SidebarIcons.drawApple(ui.ctx, glyph, row.x + 17f + offset, center,
                appleAccent.copy(a = if (active) 1f else 0.93f))
        }
        val textX = row.x + 31f + offset
        val font = if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM
        val text = ui.trim(label, (row.right - textX - 8f).coerceAtLeast(0f), APPLE_MENU_TEXT_SIZE, font)
        ui.text(text, textX, center - APPLE_MENU_TEXT_SIZE / 2f, APPLE_MENU_TEXT_SIZE,
            if (active) Theme.TEXT_PRIMARY else ROW_TEXT, font)
    }

    /** 设置按钮：点一下先缩一下再弹回来，选中色渐入渐出（点击区域固定，动画只改画出来的样子） */
    private fun drawSettingsButton(x: Float, iw: Float, by: Float, page: Page, apple: Boolean) {
        val ctx = ui.ctx
        val row = LayoutBounds(x - 2f, by, iw + 4f, ROW_H)
        val on = settingsOn.x.coerceIn(0f, 1f)
        val k = 1f + settingsPress.x * 0.05f
        val b = LayoutBounds(row.x + row.width * (1f - k) / 2f, row.y + row.height * (1f - k) / 2f, row.width * k, row.height * k)
        val hover = ui.hover(row)
        if (apple) {
            val base = if (hover) APPLE_ROW_HOVER else Color.TRANSPARENT
            ui.card(appleRowHighlight(b), mix(base, APPLE_ROW_SELECTION, on), APPLE_ROW_RADIUS)
            drawAppleNavLabel(row, "⚙", I18n.text("Settings"), page == Page.SETTINGS)
        } else {
            val base = if (hover) Theme.CARD else Color.TRANSPARENT
            ui.card(b, mix(base, ROW_SELECTION, on), b.height / 2f)
            SidebarIcons.draw(ctx, "⚙", row.x + 19f, row.y + ROW_H / 2f, RED.copy(a = 0.9f))
            ui.text(I18n.text("Settings"), row.x + 40f, row.y + 11.5f, 12.5f, ROW_TEXT, Theme.FONT_MEDIUM)
        }
        ui.hits += row to { settingsPress.v -= 7f; screen.toggleSettings() }
    }

    private fun mix(a: Color, b: Color, t: Float) =
        Color(lerp(a.r, b.r, t), lerp(a.g, b.g, t), lerp(a.b, b.b, t), lerp(a.a, b.a, t))

    private fun loggedIn(source: MusicSource): Boolean = when (source) {
        MusicSource.APPLE -> dangomusicce.music.AppleWebPlayer.authorized
        MusicSource.NETEASE -> NeteaseApi.loggedIn
        MusicSource.QISHUI -> QishuiMusicSource.loggedIn
        else -> NativeAccounts.get(source) != null
    }

    /** The Qishui helper reuses the official client's login; there is no separate logout here. */
    private fun canLogOutSource(source: MusicSource): Boolean = source != MusicSource.QISHUI && loggedIn(source)

    /** 账号栏：头像 + 昵称（没登录时是"登录 xx"），右边是当前音源，点开菜单切换音源 / 退出登录 */
    private fun drawAccount(side: LayoutBounds) {
        val inset = ROW_INSET
        ui.ctx.drawShape(LayoutBounds(side.x + 19f, side.bottom - 53f, side.width - 38f, 0.7f), ShapeStyle(Theme.SEPARATOR))
        if (MusicSources.selected == MusicSource.APPLE) {
            val b = LayoutBounds(side.x + inset, side.bottom - 46f, side.width - inset * 2f, 40f)
            if (ui.hover(b)) ui.card(appleRowHighlight(b), APPLE_ROW_HOVER, APPLE_ROW_RADIUS)
            val av = LayoutBounds(b.x + 5f, b.y + 8f, 24f, 24f)
            ui.card(av, Color(1f, 1f, 1f, 0.07f), av.width / 2f)
            SidebarIcons.drawApple(ui.ctx, "♫", av.x + av.width / 2f, b.y + b.height / 2f, appleAccent)
            ui.text("Apple Music", b.x + 36f, b.y + 8f, APPLE_MENU_TEXT_SIZE, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
            val status = I18n.text(if (loggedIn(MusicSource.APPLE)) "Signed in" else "Log in")
            ui.text(status, b.x + 36f, b.y + 23f, 10f, Theme.TEXT_SECONDARY)
            val chipWidth = 28f
            val chip = LayoutBounds(b.right - chipWidth, b.y, chipWidth, b.height)
            chipRect = chip
            menuRects += chip
            SidebarIcons.drawApple(ui.ctx, if (menuOpen) "up" else "down", chip.x + chip.width / 2f, chip.y + 20f,
                if (menuOpen) appleAccent else Theme.TEXT_SECONDARY, 11f)
            ui.hits += chip to { menuOpen = !menuOpen }
            ui.hits += LayoutBounds(b.x, b.y, chip.x - b.x, b.height) to { screen.login.open() }
            return
        }
        val ub = LayoutBounds(side.x + inset, side.bottom - 46f, side.width - inset * 2f, 40f)
        val appleLayout = screen.neteaseUsesAppleLayout
        val av = if (appleLayout) LayoutBounds(ub.x + 5f, ub.y + 8f, 24f, 24f)
            else LayoutBounds(ub.x + 6f, ub.y + 6f, 28f, 28f)
        val source = MusicSources.selected
        val native = source != MusicSource.NETEASE
        val qishui = source == MusicSource.QISHUI
        val account = if (native && !qishui) NativeAccounts.get(source) else null

        // 右边的音源按钮：当前音源名 + ⇄；登记在整行前面，点它只开关菜单
        val chipLabel = I18n.text(source.label)
        val chipW = ui.width(chipLabel, 10f, Theme.FONT_MEDIUM) + 26f
        val chip = LayoutBounds(ub.right - chipW - 6f, ub.y + 9f, chipW, 22f)
        ui.card(chip, if (menuOpen || ui.hover(chip)) Theme.CARD_HOVER else Theme.CARD, 7f)
        ui.text(chipLabel, chip.x + 8f, chip.y + 7f, 10f, if (menuOpen) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_MEDIUM)
        SidebarIcons.draw(ui.ctx, if (appleLayout) "down" else "⇄", chip.right - 10f, chip.y + 11f,
            if (appleLayout && menuOpen) appleAccent else Theme.TEXT_SECONDARY, 12f)
        chipRect = chip
        menuRects += chip
        ui.hits += chip to { menuOpen = !menuOpen }

        val textW = chip.x - 8f - (av.right + 10f)
        val signedIn = when {
            qishui -> QishuiMusicSource.loggedIn
            native -> account != null
            else -> NeteaseApi.loggedIn
        }
        if (signedIn) {
            val aurl = when {
                qishui -> QishuiMusicSource.avatarUrl
                native -> account!!.avatarUrl
                else -> NeteaseApi.avatarUrl
            }
            val avatarKey = when {
                qishui -> "u:${source.key}:$aurl"
                native -> "u:${source.key}:${account!!.userId}:$aurl"
                else -> "u:${NeteaseApi.userId}"
            }
            ui.drawCover(av, if (aurl.isEmpty()) null else CoverCache.rounded(avatarKey, aurl, 0.5f), 14f)
            val who = when {
                qishui -> QishuiMusicSource.nickname.ifEmpty { source.label }
                native -> account!!.nickname.ifEmpty { I18n.text(source.label) + " · " + account.userId }
                else -> NeteaseApi.nickname.ifEmpty { I18n.text("Logged in") }
            }
            ui.text(ui.trim(who, textW, 12f), av.right + 10f, ub.y + 14f, 12f, Theme.TEXT_PRIMARY)
        } else {
            // 没登录：只有头像 + "登录"这一块是按钮，不是整行
            val label = ui.trim(I18n.text("Log in"), textW, 12f, Theme.FONT_SEMIBOLD)
            val lb = LayoutBounds(ub.x + 2f, ub.y + 3f, min(chip.x - 6f, av.right + 10f + ui.width(label, 12f, Theme.FONT_SEMIBOLD) + 10f) - (ub.x + 2f), 34f)
            if (ui.hover(lb)) ui.card(lb, Theme.CARD_HOVER, 10f)
            ui.ctx.drawShape(av, ShapeStyle(Theme.TRACK, av.width / 2f))
            SidebarIcons.draw(ui.ctx, "user", av.x + av.width / 2f,
                av.y + av.height / 2f, if (appleLayout) appleAccent else Theme.TEXT_SECONDARY, 18f)
            ui.text(label, av.right + 10f, ub.y + 14f, 12f, if (appleLayout) appleAccent else RED, Theme.FONT_SEMIBOLD)
            ui.hits += lb to {
                menuOpen = false
                screen.login.open()
            }
        }
    }

    /** 音源菜单的上沿（菜单高度：三个音源 + 已登录时的分隔线和"退出登录"） */
    private fun menuTop(side: LayoutBounds): Float {
        val h = 8f + MusicSource.selectable.size * MENU_ITEM_H + (if (canLogOutSource(MusicSources.selected)) 9f + MENU_ITEM_H else 0f) + 8f
        return side.bottom - 46f - 6f - h
    }

    /** 推进菜单的弹簧（按 1/240 秒的小步走，跳帧时也稳定） */
    private fun stepMenu(frameDt: Float) {
        var dt = frameDt
        val target = if (menuOpen) 1f else 0f
        // 弹出：稍软、带一点回弹，纵向比横向更软，像液体被拉出来；收起：更快，不回弹
        val kw = if (menuOpen) 320f else 560f
        val dw = if (menuOpen) 23f else 48f
        val kh = if (menuOpen) 210f else 560f
        val dh = if (menuOpen) 16f else 48f
        while (dt > 0f) {
            val step = kotlin.math.min(dt, 1f / 240f)
            vw += ((target - sw) * kw - vw * dw) * step
            sw += vw * step
            vh += ((target - sh) * kh - vh * dh) * step
            sh += vh * step
            dt -= step
        }
        if (!menuOpen && sw < 0.004f && sh < 0.004f) {
            sw = 0f; sh = 0f; vw = 0f; vh = 0f
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** 菜单当前的大小：从音源按钮（右下角对齐）长到完整菜单，冲过头时往左上多鼓出来一点 */
    private fun menuRect(side: LayoutBounds): LayoutBounds {
        val top = menuTop(side)
        val full = LayoutBounds(side.x + 6f, top, side.width - 12f, side.bottom - 46f - 6f - top)
        val c = chipRect
        val right = lerp(c.right, full.right, sw.coerceIn(0f, 1f))
        val bottom = lerp(c.bottom, full.bottom, sh.coerceIn(0f, 1f))
        val w = max(1f, lerp(c.width, full.width, sw))
        val h = max(1f, lerp(c.height, full.height, sh))
        return LayoutBounds(right - w, bottom - h, w, h)
    }

    /** 音源菜单：在账号栏上方弹出，三个音源（已登录的带小圆点）+ 退出当前账号 */
    private fun drawSourceMenu(side: LayoutBounds, menu: LayoutBounds, apple: Boolean) {
        val ctx = ui.ctx
        val usePlayerStyle = screen.neteaseUsesAppleLayout
        val rowRadius = if (usePlayerStyle) 6f else 8f
        val current = MusicSources.selected
        val sources = MusicSource.selectable
        val itemH = MENU_ITEM_H
        val textSize = if (apple) APPLE_MENU_TEXT_SIZE else 12f
        val canLogOut = canLogOutSource(current)
        val full = LayoutBounds(side.x + 6f, menuTop(side), side.width - 12f, 0f)
        // 液态玻璃底：圆角、斜面和折射跟着当前大小走，小的时候也不会变形
        val r = kotlin.math.min(14f, menu.height / 2f)
        val edge = kotlin.math.min(12f, kotlin.math.min(menu.width, menu.height) / 3f)
        if (usePlayerStyle) {
            screen.coverBackdrop.drawControlPanel(menu, 8f)
        } else {
            ctx.drawGlass(menu, MENU_GLASS.copy(radius = r, bevel = edge, refraction = edge))
            ctx.drawShape(menu, ShapeStyle(Color(0f, 0f, 0f, 0f), r, 1f, Color(1f, 1f, 1f, 0.10f)))
        }

        // 内容在菜单长到一半以后逐行淡入、从下往上浮起；收起时一起淡出
        val content = ((sh - 0.35f) / 0.5f).coerceIn(0f, 1f)
        val interactive = menuOpen && sh > 0.85f
        if (interactive) menuRects += menu
        val hits = mutableListOf<Hit>()
        ui.beginClip(menu)
        // 鼠标在菜单上时，下面的歌单不显示悬停；菜单里的照常
        ui.registerPopup(menu)
        val wasPopup = ui.inPopup
        ui.inPopup = true
        var y = full.y + 8f
        var index = 0
        fun rowAt(rowY: Float): Pair<LayoutBounds, Float> {
            val a = (content * 1.4f - index * 0.12f).coerceIn(0f, 1f)
            index++
            return LayoutBounds(full.x + 6f, rowY + (1f - a) * 8f, full.width - 12f, itemH - 2f) to a
        }
        for (s in sources) {
            val (row, a) = rowAt(y)
            val on = s == current
            ctx.pushOpacity(a)
            val selFill = if (apple) APPLE_ROW_SELECTION else RED.copy(a = 0.20f)
            val hoverFill = PopupLook.hover
            if (on) ui.card(row, selFill, rowRadius) else if (interactive && ui.hover(row)) ui.card(row, hoverFill, rowRadius)
            if (loggedIn(s)) ctx.drawShape(LayoutBounds(row.x + 10f, row.y + row.height / 2f - 3f, 6f, 6f), ShapeStyle(Theme.GREEN, 3f))
            ui.text(I18n.text(s.label), row.x + 24f, row.y + (row.height - textSize) / 2f + 1f, textSize,
                if (on) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY,
                if (on) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
            ctx.popOpacity()
            if (interactive) {
                menuRects += row
                hits += row to {
                    menuOpen = false
                    screen.selectSource(s)
                }
            }
            y += itemH
        }
        if (canLogOut) {
            val (row0, a) = rowAt(y + 9f)
            ctx.pushOpacity(a)
            ctx.drawShape(LayoutBounds(full.x + 12f, row0.y - 5f, full.width - 24f, 1f), ShapeStyle(PopupLook.divider, 0.5f))
            if (interactive && ui.hover(row0)) ui.card(row0, PopupLook.hover, rowRadius)
            ui.text(I18n.text("Log out"), row0.x + 24f, row0.y + (row0.height - textSize) / 2f + 1f, textSize,
                Theme.TEXT_TERTIARY, Theme.FONT_MEDIUM)
            ctx.popOpacity()
            if (interactive) {
                menuRects += row0
                hits += row0 to {
                    menuOpen = false
                    try {
                        if (current == MusicSource.APPLE) dangomusicce.music.AppleWebPlayer.disconnect() else if (current == MusicSource.NETEASE) NeteaseApi.logout() else NativeAccounts.logout(current)
                        Library.refreshAll()
                    } catch (_: Exception) { Library.showStatus("Unable to clear the saved login. Please try again.") }
                }
            }
        }
        ui.inPopup = wasPopup
        ui.endClip()
        // 菜单里的空白处也算菜单：点了不穿透到下面的歌单（菜单盖在歌单上面，所以它的点击排在最前面）
        if (interactive) hits += menu to {}
        ui.hits.addAll(0, hits)
    }

    /** 侧栏选中块（用上一帧记下的选中行位置） */
    private fun drawSelectionPill(side: LayoutBounds, apple: Boolean) {
        val now = System.currentTimeMillis()
        val tgt = selTarget
        if (tgt != null) {
            if (pillAlpha < 0.02f || pillKey.isEmpty()) {
                pillTop = tgt.y
                pillBot = tgt.bottom
                pillKey = selKey
                pillAt = 0L
            } else if (selKey != pillKey) {
                pillFromTop = pillTop
                pillFromBot = pillBot
                pillDown = tgt.y > pillTop
                pillAt = now
                pillKey = selKey
            }
            if (pillAt != 0L) {
                val e = (now - pillAt).toFloat()
                val pt = e / (if (pillDown) 380f else 220f)
                val pb = e / (if (pillDown) 220f else 380f)
                pillTop = pillFromTop + (tgt.y - pillFromTop) * ui.easeOut(pt)
                pillBot = pillFromBot + (tgt.bottom - pillFromBot) * ui.easeOut(pb)
                if (pt >= 1f && pb >= 1f) pillAt = 0L
            } else {
                pillTop = tgt.y
                pillBot = tgt.bottom
            }
            pillAlpha = min(1f, pillAlpha + ui.frameDt / 120f)
        } else {
            pillAlpha = max(0f, pillAlpha - ui.frameDt / 120f)
            if (pillAlpha <= 0f) pillKey = ""
        }
        if (pillAlpha > 0.01f && pillBot - pillTop > 2f) {
            ui.ctx.pushOpacity(pillAlpha)
            val row = LayoutBounds(side.x + ROW_INSET, pillTop, side.width - ROW_INSET * 2f, pillBot - pillTop)
            if (apple) ui.card(row, APPLE_ROW_SELECTION, min(APPLE_ROW_RADIUS, row.height / 2f))
            else ui.ctx.drawShape(row, ShapeStyle(ROW_SELECTION, min(ROW_H / 2f, row.height / 2f)))
            ui.ctx.popOpacity()
        }
    }

    /** 搜索框有焦点时的按键；返回 true 表示按键被吃掉了 */
    fun keyTyped(typedChar: Char, keyCode: Int): Boolean {
        if (menuOpen && keyCode == Keys.ESCAPE) {
            menuOpen = false
            return true
        }
        if (!searchFocused) return false
        val previous = searchText
        when {
            keyCode == Keys.ESCAPE -> searchFocused = false
            keyCode == Keys.RETURN || keyCode == Keys.NUMPADENTER -> {
                searchPress.v -= 6f
                screen.doSearch()
            }
            keyCode == Keys.BACK -> if (searchText.isNotEmpty()) searchText = searchText.dropLast(1)
            DangoClient.platform.ctrlDown && keyCode == Keys.V -> {
                // 游戏里打不了中文时，可以复制后粘贴进来
                val clip = DangoClient.platform.clipboard.replace(Regex("[\\r\\n]"), " ")
                searchText = (searchText + clip).take(80)
            }
            DangoClient.platform.ctrlDown && keyCode == Keys.A -> searchText = ""
            Keys.isAllowedChar(typedChar) -> searchText = (searchText + typedChar).take(80)
        }
        if (previous != searchText) screen.appleSearchEdited()
        return true
    }
}
