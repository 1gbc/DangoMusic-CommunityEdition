package dangomusicce.musicui

import dangomusicce.DangoClient
import dangomusicce.DangoMusic
import dangomusicce.DangoLogger
import dangomusicce.client.BilibiliRequests
import dangomusicce.client.BilibiliState
import dangomusicce.client.ClientMusic
import dangomusicce.client.SettingsExport
import dangomusicce.i18n.I18n
import dangomusicce.module.Module
import dangomusicce.module.impls.music.DynamicIslandModule
import dangomusicce.module.impls.music.LyricsModule
import dangomusicce.module.impls.music.NearbyModule
import dangomusicce.module.impls.music.NeteaseMusicModule
import dangomusicce.module.values.BooleanValue
import dangomusicce.module.values.ColorValue
import dangomusicce.module.values.FloatValue
import dangomusicce.module.values.IntValue
import dangomusicce.module.values.TextValue
import dangomusicce.music.LyricFonts
import dangomusicce.music.NeteaseDiskCache
import dangomusicce.module.values.ModuleValue
import dangomusicce.music.MusicScreen
import dangomusicce.platform.Keys
import dangomusicce.platform.PlayerAction
import dangomusicce.platform.allowedPlayerKey
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.ShadowStyle
import dangomusicce.ui.ShapeStyle
import dangomusicce.ui.Theme
import dangomusicce.ui.Vec2
import dangomusicce.ui.VectorIcon
import dangomusicce.utils.Color

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 设置页按功能分页，细项可在各自的分组内展开。
 * 直接读写各模块的 @ModuleValue，改了立刻生效，ConfigManager 会自动存盘。
 */
internal class SettingsPage(private val screen: MusicScreen, private val module: NeteaseMusicModule) {
    private val ui = screen.ui
    private val islandPreviewBackdrop = HudBackdrop { ui.ctx }

    private enum class Ctl { TOGGLE, SLIDER, KEY, LANGUAGE, COLOR, FONT, CHOICE, CACHE, BILIBILI, PRESET, LYRIC_STYLE_PICKER, LYRIC_MODE_TABS, ISLAND_LAYOUT_PICKER }
    private enum class BilibiliAction { STATUS, ROOM, RETRY, MOCK }
    private enum class LyricPreset(val label: String) {
        WALL_PAINTED("Wall · Painted"),
        GRAVITY_RAIN("Gravity rain"),
        MINIMAL("Minimal"),
        WORLD_GLOW("3D Glow"),
        COCKPIT_GLASS("Cockpit Glass"),
        HIDDEN("Hidden"),
    }
    private var clearCacheUntil = 0L
    @Volatile private var clearingCache = false
    private val accent: Color get() = if (screen.usesAppleLayout) APPLE_CONTROL_BLUE else RED
    private val rowResetIcon = VectorIcon.path(strokeWidth = 1.9f) {
        move(6.0, 9.0); line(3.5, 6.5); line(6.5, 4.0)
        move(4.2, 6.8)
        curve(7.5, 4.0, 13.5, 3.6, 17.4, 6.6)
        curve(21.0, 9.6, 21.0, 15.2, 17.2, 18.2)
        curve(13.8, 20.8, 8.6, 20.4, 5.8, 17.4)
    }
    var debugMode = false
        private set
    private var debugLastHudTab: Boolean? = null
    private var lastAppliedPreset: LyricPreset? = null
    private var presetAppliedNotice = TimedNotice("")

    fun canEnterDebugMode(): Boolean = DangoClient.platform.player != null

    fun enterDebugMode() {
        if (!canEnterDebugMode()) return
        closeOverflow()
        dismissTooltip()
        commitEdit()
        stopDrag()
        bindingKey = null
        blurSearch(clear = true)
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
        debugMode = true
        debugLastHudTab = null
        lyricTabPillReady = false
        lyricModeInitialized = false
        resetScroll()
    }

    fun exitDebugMode() {
        if (!debugMode) return
        dismissTooltip()
        commitEdit()
        stopDrag()
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
        debugMode = false
        debugLastHudTab = null
        lyricTabPillReady = false
        lyricModeInitialized = false
        resetScroll()
    }

    /**
     * 一行设置。两种“暂时用不上”：
     *  - [show]：不满足时整行收起（子选项跟着上面的开关 / 选项走，比如发光关了就不显示发光强度）
     *  - [dep]：不满足时变暗但还在（受别的分组、别的标签页影响的，比如原声模式下的环境音效）
     * scale：显示值 = 实际值 × scale（百分比的选项是 100），手动输入时按显示值换算回去
     */
    private class Row(
        val label: String, val desc: String, val value: Any, val ctl: Ctl,
        val dep: (() -> Boolean)?, val fmt: (Any) -> String, val scale: Float = 1f, val key: String = "",
        val show: (() -> Boolean)? = null,
    )

    private class Section(
        val title: String?, val rows: List<Row>, val isCollapsible: Boolean = false,
    )

    private data class Group(
        val id: String, val label: String, val owner: Module, val sections: List<Section>,
        val column: Int? = null,
        val fullWidth: Boolean = false,
        val disclosureCard: Boolean = false,
        val bareCard: Boolean = false,
        val show: (() -> Boolean)? = null,
        val dim: (() -> Boolean)? = null,
        val note: (() -> String?)? = null,
        val titleOverride: (() -> String?)? = null,
    ) {
        val title get() = titleOverride?.invoke() ?: label
        fun sectionKey(index: Int) = id to index.toString()
    }

    private var selectedLyricConfigMode: LyricsModule.LyricMode? = null

    private fun currentLyricConfigMode(lm: LyricsModule): LyricsModule.LyricMode? {
        val active = lm.activeModes()
        if (active.isEmpty()) return null
        if (active.size == 1) return active.first()
        val chosen = selectedLyricConfigMode?.takeIf { it in active } ?: active.first()
        selectedLyricConfigMode = chosen
        return chosen
    }

    private fun lyricModeIcon(mode: LyricsModule.LyricMode): SettingsIcons.DualLayerIcon = when (mode) {
        LyricsModule.LyricMode.WALL -> SettingsIcons.wall
        LyricsModule.LyricMode.WORLD -> SettingsIcons.floating3d
        LyricsModule.LyricMode.COCKPIT -> SettingsIcons.cockpit
        LyricsModule.LyricMode.GRAVITY_RAIN -> SettingsIcons.gravityRain
    }

    /** 用 ◀ ▶ 切换的选项：设置名 → 每个值的显示名（从最小值开始） */
    private val choiceLabels = mapOf(
        "lyricColors" to listOf("Custom color", "Cover color", "Cover gradient", "Rainbow"),
        "ktvLyricColors" to listOf("Custom color", "Cover color", "Cover gradient", "Rainbow"),
        "audioOutput" to listOf("Auto", "Java Sound", "Game audio (OpenAL)"),
        "islandLayout" to listOf("Full card", "Mini capsule", "Slim bar", "Lyric capsule"),
        "appleSidebarStyle" to listOf("Flowing cover colors", "Dark glass"),
        "requestHudBackground" to HudBackground.entries.map { it.label },
        "islandBackground" to HudBackground.entries.map { it.label },
        "neteaseInterfaceStyle" to listOf("NetEase classic style", "NetEase Apple style"),
        "lyricStyle" to listOf("Wall lyrics", "3D world lyrics", "Cockpit lyrics", "Gravity rain", "Hidden"),
        "wallLook" to listOf("Painted graffiti", "Holographic projection"),
        "rainLook" to listOf("Clean", "Holographic glow"),
        "rainLatinMode" to listOf("By word", "By letter"),
        "wallFallback" to listOf("Float automatically", "Hide until a wall is available"),
        "worldLyricLayout" to listOf("Scattered", "Stanza blocks"),
        "sidePosition" to listOf("Left middle", "Left bottom", "Right middle"),
        "sideColors" to listOf("Cover color", "Custom color", "Cover gradient", "Rainbow", "Aurora"),
        "shareQuality" to listOf("Standard (128k)", "Higher (192k)", "High (320k)"),
    )
    /** 显示成百分比的选项 */
    private val percentKeys = setOf(
        "glowRadius", "posX", "posY", "danceSquash", "danceStretch", "inactiveVolume",
        "sideOpacity", "sideTint", "sideBrightness", "sideOtherLines", "sideGlowStrength", "sideRefraction",
        "sideInertiaStrength",
    )

    private enum class Tab(val label: String, val icon: VectorIcon) {
        GENERAL("General & Appearance", SettingsIcons.gear),
        PLAYBACK("Playback & Audio", SettingsIcons.speaker),
        LYRICS("Lyrics", SettingsIcons.lyricsLines),
        HUD("HUD & Requests", SettingsIcons.hudFrame),
        SOCIAL("Multiplayer & Fun", SettingsIcons.users),
        HOTKEYS("Hotkeys", SettingsIcons.keyboard),
    }

    private val tabs: List<List<Group>> by lazy { buildSettings() }
    private val expandedGroups get() = ScreenState.expandedSettingsGroups
    private val selectedTab get() = Tab.values()[ScreenState.settingsTab.coerceIn(0, Tab.values().lastIndex)]

    private class SearchHit(val tab: Tab, val group: Group, val row: Row?, val sectionIndex: Int? = null) {
        val section get() = sectionIndex?.let { group.sections[it] }
        val label get() = row?.label ?: section?.title ?: group.title
        val visible get() = group.show?.invoke() != false && row?.show?.invoke() != false &&
            (row != null || section?.rows?.any { it.show?.invoke() != false } != false)
    }

    private var searchFocused = false
    private var searchQuery = ""
    private var searchResults = emptyList<SearchHit>()
    private var searchRect = LayoutBounds()
    private var searchPopup = LayoutBounds()
    private val searchHits = mutableListOf<Pair<LayoutBounds, SearchHit>>()
    private var selectedSearch = 0
    private var searchOffset = 0
    private var searchVisibleRows = 7
    private var pendingSearch: SearchHit? = null
    private var highlightedSearch: SearchHit? = null
    private var searchHighlightUntil = 0L

    /** 本帧画了设置列表的区域（滚轮用），没画就是空的 */
    var area = LayoutBounds()
    // 平滑滚动（逻辑像素）
    private var target = 0f
    private var pos = 0f
    private var maxScroll = 0f

    // 滑条拖动
    private var dragValue: Any? = null
    private var dragTrack = LayoutBounds()
    private var dragScale = 0f

    // 点数值手动输入
    private var editRow: Row? = null
    private var editText = ""
    private var editRect = LayoutBounds()

    // 正在录快捷键的那一项，以及本帧所有快捷键按钮的区域（点别处就取消录制）
    private var pendingModifierKey = Keys.NONE
    var bindingKey: IntValue? = null
        set(value) {
            field = value
            pendingModifierKey = Keys.NONE
        }
    private val keyButtons = mutableListOf<LayoutBounds>()
    private val keyResetButtons = mutableListOf<Hit>()

    val editing: Boolean get() = editRow != null || hexEditing || searchFocused

    // ---------------------------------------------------------------- 取色器（颜色选项点开后的小面板）

    /** 正在改的颜色；null = 没打开 */
    private var picker: ColorValue? = null
    /** 这个颜色那一行在屏幕上的位置（面板贴着它弹出来） */
    private var pickerAnchor = LayoutBounds()
    /** 色相 0..360、饱和度 0..1、亮度 0..1 */
    private var pickH = 0f
    private var pickS = 0f
    private var pickV = 1f
    /** 正在拖哪一条：0 没有，1 色相，2 饱和度，3 亮度 */
    private var pickerDrag = 0
    private val pickerBars = arrayOf(LayoutBounds(), LayoutBounds(), LayoutBounds())
    /** 本帧取色器（和颜色那一行）占的点击区域：点到这些以外的地方就收起面板 */
    private val pickerHits = mutableListOf<LayoutBounds>()
    private var hexEditing = false
    private var hexText = ""
    private val presets = intArrayOf(0xF7E1D7, 0xFFFFFF, 0xFFB3C8, 0xFF5C8A, 0xFFD27A, 0xA8E6CF, 0x8EC5FF, 0xC5A3FF)


    private val tabFade = Spring(210f, 24f, 1f)
    private var lastModeTabsList: List<LyricsModule.LyricMode> = emptyList()
    private val lyricTabPillX = Spring(340f, 26f, 0f)
    private val lyricTabPillW = Spring(340f, 26f, 0f)
    private var lyricTabPillReady = false
    private var lastAnimatedLyricMode: LyricsModule.LyricMode? = null
    private var lyricModeInitialized = false
    private val lyricModeFade = Spring(220f, 24f, 1f)
    private val lyricTileSpring = HashMap<Int, Spring>()
    private val lyricModeAnimatedIds = setOf(
        "lyric_layout", "lyric_appearance", "lyric_cockpit_layout",
        "lyric_cockpit_appearance", "lyric_ktv", "lyric_world_tuning", "lyric_cockpit_tuning",
    )

    /** 每个设置项的亮度（变暗 / 变亮的渐变） */
    private val rowFade = HashMap<Row, Spring>()
    /** 语言 / 分段选择：选中块的位置 */
    private val langPill = HashMap<IntValue, Spring>()
    private val choicePill = HashMap<IntValue, Spring>()

    // ---------------------------------------------------------------- 每帧

    fun tick() {
        val key = pendingModifierKey
        val binding = bindingKey
        if (binding != null && key != Keys.NONE && !DangoClient.platform.isKeyDown(key)) {
            module.rebindKey(binding, key)
            bindingKey = null
        }
        pos = ui.approach(pos, target, 70f)
        // 滑条：按住拖动
        if (dragValue != null) {
            if (DangoClient.platform.isMouseDown(0)) applyDrag() else dragValue = null
        }
        if (pickerDrag != 0) {
            if (DangoClient.platform.isMouseDown(0)) dragPicker() else pickerDrag = 0
        }
    }

    fun beginFrame() {
        overflowHits.clear()
        hoveredLabel = null
        railBounds = LayoutBounds()
        searchHits.clear()
        pickerHits.clear()
        fontHits.clear()
        fontAnchorSeen = false
        choiceHits.clear()
        choiceAnchorSeen = false
        keyButtons.clear()
        keyResetButtons.clear()
    }

    fun closePage() {
        closeOverflow()
        dismissTooltip()
        railScroll = 0f
        commitEdit()
        stopDrag()
        bindingKey = null
        debugMode = false
        debugLastHudTab = null
        lyricTabPillReady = false
        lyricModeInitialized = false
        blurSearch(clear = true)
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
        if (module.collapseSettingsOnClose.get()) expandedGroups.clear()
    }

    fun openPage() {
        closePage()
        clearCacheUntil = 0L
        resetArmedUntil = 0L
        resetNoticeAt = null
        debugMode = false
        debugLastHudTab = null
        lyricTabPillReady = false
        lyricModeInitialized = false
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
        resetScroll()
    }

    private fun resetScroll() {
        target = 0f
        pos = 0f
    }

    fun scroll(wheel: Int) {
        dismissTooltip()
        if (overflowOpen) return
        if (choiceOpen && choicePanel.contains(ui.mx, ui.my)) {
            choiceScroll = (choiceScroll + (if (wheel > 0) -66f else 66f)).coerceIn(0f, choiceMaxScroll)
            return
        }
        if (fontOpen && fontPanel.contains(ui.mx, ui.my)) {
            fontScroll = (fontScroll + (if (wheel > 0) -66f else 66f)).coerceIn(0f, fontMaxScroll)
            return
        }
        target = (target + (if (wheel > 0) -60f else 60f) * (if (DangoClient.platform.ctrlDown) 4f else 1f)).coerceIn(0f, maxScroll)
    }

    fun stopDrag() {
        dismissTooltip()
        dragValue = null
    }

    // ---------------------------------------------------------------- 数值输入

    private fun numberText(r: Row): String = when (val v = r.value) {
        is IntValue -> (v.value * r.scale).roundToInt().toString()
        is FloatValue -> {
            val x = v.value * r.scale
            if (r.scale != 1f || v.decimals == 0) x.roundToInt().toString() else "%.${v.decimals}f".format(x)
        }
        else -> ""
    }

    private fun startEdit(r: Row) {
        if (editRow === r) return
        commitEdit()
        editRow = r
        editText = numberText(r)
        screen.blurTextFields()
        bindingKey = null
    }

    /** 输入的数字写回去（超出范围的自动夹到范围内，乱输的忽略） */
    fun commitEdit() {
        val r = editRow ?: return
        editRow = null
        val n = editText.trim().replace(',', '.').toFloatOrNull() ?: return
        when (val v = r.value) {
            is IntValue -> v.setValue((n / r.scale).roundToInt())
            is FloatValue -> v.setValue(n / r.scale)
        }
    }

    /** 点到别处时：收起快捷键录制和数值输入 */
    fun onClickElsewhere(hit: Hit?) {
        dismissTooltip()
        if (overflowOpen && (hit == null ||
                hit.first !== overflowButton && overflowHits.none { it === hit.first })) closeOverflow()
        if (picker != null && (hit == null || pickerHits.none { it === hit.first })) closePicker()
        if (fontOpen && (hit == null || fontHits.none { it === hit.first })) fontOpen = false
        if (choiceOpen && (hit == null || choiceHits.none { it === hit.first })) choiceOpen = false
        if (bindingKey != null && (hit == null || hit.first !in keyButtons)) bindingKey = null
        if (editRow != null && (hit == null || hit.first != editRect.intersect(area))) commitEdit()
    }

    // ---------------------------------------------------------------- 选项列表

    private fun fieldsOf(m: Module): LinkedHashMap<String, Pair<ModuleValue, Any>> {
        val out = LinkedHashMap<String, Pair<ModuleValue, Any>>()
        for (f in m.javaClass.declaredFields) {
            val ann = f.getAnnotation(ModuleValue::class.java) ?: continue
            f.isAccessible = true
            val v = f.get(m) ?: continue
            out[f.name] = ann to v
        }
        return out
    }

    private fun fmtValue(v: Any): String = when (v) {
        is IntValue -> v.value.toString()
        is FloatValue -> "%.${v.decimals}f".format(v.value)
        else -> ""
    }

    private fun percent(v: Any): String = "${((v as FloatValue).value * 100f).roundToInt()}%"

    private fun buildSettings(): List<List<Group>> {
        val mm = DangoMusic.instance.moduleManager

        /** 一个模块的设置；take(...) 按名字取出若干行，剩下的最后放进 "Other" */
        class Src(
            val m: Module,
            /** 子选项 → 它上面的开关：开关关着时这一行收起 */
            val deps: Map<String, String> = emptyMap(),
            val fmts: Map<String, (Any) -> String> = emptyMap(),
            /** 收起的条件不是某个开关、而是某个选项的取值：设置名 → 什么时候显示 */
            val shows: Map<String, () -> Boolean> = emptyMap(),
            /** 受别的分组 / 标签页影响、用不上时变暗的行：设置名 → 什么时候有意义 */
            val conds: Map<String, () -> Boolean> = emptyMap(),
        ) {
            val all = fieldsOf(m)
            val left = LinkedHashMap(all)
            fun take(names: List<String>? = null): List<Row> = (names ?: left.keys.toList()).mapNotNull { k ->
                val (ann, v) = left.remove(k) ?: return@mapNotNull null
                val ctl = when {
                    k == "language" -> Ctl.LANGUAGE
                    k in setOf("lyricFont", "wallFont", "rainFont", "sideFont", "requestHudFont", "islandFont") || k.endsWith("MenuFont") -> Ctl.FONT
                    k == "lyricStyle" -> Ctl.LYRIC_STYLE_PICKER
                    k == "islandLayout" -> Ctl.ISLAND_LAYOUT_PICKER
                    k in choiceLabels -> Ctl.CHOICE
                    v is BooleanValue -> Ctl.TOGGLE
                    k == "openKey" || (k.startsWith("key") && v is IntValue) -> Ctl.KEY
                    v is ColorValue -> Ctl.COLOR
                    v is IntValue || v is FloatValue -> Ctl.SLIDER
                    else -> return@mapNotNull null
                }
                val parent = deps[k]?.let { all[it]?.second as? BooleanValue }
                val custom = shows[k]
                val show: (() -> Boolean)? = when {
                    parent != null && custom != null -> ({ parent.get() && custom() })
                    parent != null -> ({ parent.get() })
                    else -> custom
                }
                // 歌词字体这一行同时管"平滑字体"开关（像素字体 = 关）
                val value = if (ctl == Ctl.FONT) {
                    val smooth = when (k) {
                        "lyricFont" -> all.getValue("smoothFont").second as BooleanValue
                        "wallFont" -> all.getValue("wallSmoothFont").second as BooleanValue
                        "rainFont" -> all.getValue("rainSmoothFont").second as BooleanValue
                        "sideFont" -> all.getValue("sideSmoothFont").second as BooleanValue
                        else -> null
                    }
                    FontChoice(v as TextValue, smooth, k == "islandFont")
                } else v
                val format = fmts[k] ?: if (k.endsWith("MenuTextSize") || k.endsWith("PlayerBarSize"))
                    ({ v: Any -> (v as IntValue).value.toString() + "%" }) else ::fmtValue
                Row(ann.name.ifEmpty { k }, ann.desc, value, ctl, conds[k], format, if (k in percentKeys) 100f else 1f, k, show)
            }
        }

        fun bool(m: Module, name: String) = fieldsOf(m).getValue(name).second as BooleanValue
        val degrees = { v: Any -> "${(v as FloatValue).value.roundToInt()}°" }
        val signed = { v: Any -> (v as FloatValue).value.roundToInt().let { if (it > 0) "+$it" else "$it" } }

        // ---------------------------------------------------------------- 歌词
        val lm = mm.get(LyricsModule::class.java)
        val world = { currentLyricConfigMode(lm) == LyricsModule.LyricMode.WORLD }
        val wall = { currentLyricConfigMode(lm) == LyricsModule.LyricMode.WALL }
        val rain = { currentLyricConfigMode(lm) == LyricsModule.LyricMode.GRAVITY_RAIN }
        val worldOrWall = { wall() || world() }
        val worldWallOrRain = { wall() || world() || rain() }
        val side = { currentLyricConfigMode(lm) == LyricsModule.LyricMode.COCKPIT }
        val anyLyrics = { lm.activeModes().isNotEmpty() }
        val colors = lm.lyricColors
        val ly = Src(
            lm,
            deps = mapOf(
                "glowNightOnly" to "glow", "glowStrength" to "glow", "glowRadius" to "glow",
                "wiggleFps" to "wiggle", "wiggleAmount" to "wiggle",
                "flashSize" to "textFlash",
                "ktvLyricColors" to "ktvMode", "ktvInstrumental" to "ktvMode", "ktvBaseColor" to "ktvMode",
                "ktvBaseShadow" to "ktvMode", "ktvSungShadow" to "ktvMode",
                "danceAuto" to "dance", "danceTap" to "dance", "danceSpin" to "dance", "danceSquash" to "dance", "danceStretch" to "dance", "danceOffset" to "dance", "danceRadius" to "dance",
                "danceSpinSpeed" to "danceSpin",
                "translationAnimation" to "translation", "translationWiggle" to "translation", "translationColor" to "translation",
                "sideRefraction" to "sideGlass",
                "sideInertiaStrength" to "sideInertia",
                "rainRippleScale" to "rainRipple",
            ),
            fmts = mapOf(
                "spread" to degrees,
                "glowRadius" to ::percent,
                "wallScale" to { v: Any ->
                    val s = (v as FloatValue).value
                    if (s <= 0.01f) I18n.text("Auto") else percent(v)
                },
                "wallMaxDistance" to { v: Any -> I18n.format("%s blocks", (v as IntValue).value) },
                "rainScale" to { v: Any ->
                    val s = (v as FloatValue).value
                    if (s <= 0.01f) I18n.text("Auto") else percent(v)
                },
                "rainDistance" to { v: Any ->
                    val d = (v as FloatValue).value
                    if (d < 8.0f) I18n.text("Random") else I18n.format("%s blocks", "%.1f".format(d))
                },
                "rainDropHeight" to { v: Any ->
                    val h = (v as FloatValue).value
                    if (h < 7.5f) I18n.text("Random") else I18n.format("%s blocks", "%.0f".format(h))
                },
                "rainSpread" to { v: Any ->
                    val a = (v as FloatValue).value
                    if (a < 0f) I18n.text("Random") else "${a.roundToInt()}°"
                },
                "rainRippleScale" to { v: Any ->
                    val s = (v as FloatValue).value
                    if (s < 0.495f) I18n.text("Random") else "${(s * 100f).roundToInt()}%"
                },
                "danceSquash" to ::percent,
                "danceStretch" to ::percent,
                "danceOffset" to { v: Any -> "${(v as IntValue).value} ms" },
                "danceRadius" to { v: Any -> I18n.format("%s blocks", (v as IntValue).value) },
                "danceSpinSpeed" to { v: Any -> "%.2f×".format((v as FloatValue).value) },
                "sideTilt" to degrees, "sidePitch" to degrees, "sideItalic" to degrees,
                "stanzaTilt" to { v: Any -> "%.1f°".format((v as FloatValue).value) },
                "sideOffsetX" to signed, "sideOffsetY" to signed,
            ),
            shows = mapOf(
                // 拆分歌词改的是歌词数据本身（歌词页也受影响），不随样式收起
                "translation" to anyLyrics, "autoContrast" to anyLyrics, "worldWhileHudHidden" to anyLyrics,
                "lyricFont" to world, "wallFont" to wall, "rainFont" to rain,
                "wallScale" to wall, "wallLines" to wall, "wallMaxDistance" to wall,
                "wallFallback" to wall, "wallLook" to wall, "wallWordPop" to wall,
                "rainScale" to rain, "rainLines" to rain, "rainDistance" to rain, "rainDropHeight" to rain,
                "rainSpread" to rain, "rainLook" to rain, "rainSplitColumns" to rain, "rainLatinMode" to rain,
                "rainRipple" to rain, "rainRippleScale" to rain,
                "sidePosition" to side, "sideLines" to side, "sideTextSize" to side,
                "sideFont" to side, "sideColors" to side, "sideGlow" to side, "sideGlass" to side,
                "lyricColors" to worldWallOrRain, "distance" to world,
                "sideColor" to { side() && lm.sideColors.value == 1 },
                // 音译 3D 和驾驶舱都有；翻译的动画只有 3D 歌词有
                "romanization" to anyLyrics, "translationAnimation" to world, "translationWiggle" to world,
                "textColor" to { worldWallOrRain() && colors.value == 0 },
                "translationColor" to { worldWallOrRain() && colors.value == 0 },
                "rainbowSpeed" to { worldWallOrRain() && colors.value == 3 },
                // 转圈速度跟着"转圈"走（deps），总开关关了也要收起
                "danceSpinSpeed" to bool(lm, "dance")::get,
                // 文闪自己排版，只用一句：开着文闪（非 KTV）时收起句数与多行排版
                "scale" to bool(lm, "textFlash").let { flash ->
                    { world() && (lm.worldLyricLines.value <= 1 || (flash.get() && !lm.ktvMode.get())) }
                },
                "multiLineScale" to bool(lm, "textFlash").let { flash ->
                    { world() && lm.worldLyricLines.value >= 2 && (!flash.get() || lm.ktvMode.get()) }
                },
                "worldLyricLines" to bool(lm, "textFlash").let { flash -> { world() && (!flash.get() || lm.ktvMode.get()) } },
                "worldLyricLayout" to bool(lm, "textFlash").let { flash ->
                    { world() && lm.worldLyricLines.value >= 2 && (!flash.get() || lm.ktvMode.get()) }
                },
                "stanzaTilt" to bool(lm, "textFlash").let { flash ->
                    { world() && lm.worldLyricLines.value >= 2 && (!flash.get() || lm.ktvMode.get()) }
                },
                "stanzaHideSung" to bool(lm, "textFlash").let { flash ->
                    { world() && lm.worldLyricLines.value >= 2 && lm.worldLyricLayout.value == 1 && (!flash.get() || lm.ktvMode.get()) }
                },
                "ktvSungColor" to { lm.ktvMode.get() && lm.ktvLyricColors.value == 0 },
                "sideGlowStrength" to { lm.sideGlow.get() || lm.sideTextGlow.get() },
            ),
        )
        ly.left.remove("smoothFont")   // 合进了"歌词字体"那一行
        ly.left.remove("wallSmoothFont") // 合进了"墙面歌词字体"那一行
        ly.left.remove("rainSmoothFont") // 合进了"重力雨字体"那一行
        ly.left.remove("sideSmoothFont") // 合进了"驾驶舱字体"那一行
        ly.left.remove("worldMode")    // 由“歌词样式”统一管（旧存档里关着的话，启动时换算成“不显示”）
        ly.left.remove("styleBeforeOff") // 快捷键内部记的值
        ly.left.remove("lyricModes")     // 由“歌词样式”多选图卡统一管理
        ly.left.remove("modesBeforeOff") // 快捷键内部记的组合
        fun rows(rows: List<Row>) = Section(null, rows)
        fun disclosure(title: String, rows: List<Row>) = Section(title, rows, isCollapsible = true)
        fun tuning(id: String, title: String, column: Int, show: () -> Boolean, vararg sections: Section) =
            Group(id, title, lm, sections.toList(), column, disclosureCard = true, show = show)

        val worldF1 = ly.take(listOf("worldWhileHudHidden"))
        val presetRow = Row("Quick presets", "One-click lyric styles", Unit, Ctl.PRESET, null, { "" }, key = "lyricPreset")
        val worldLayout = ly.take(listOf("scale", "distance", "worldLyricLines"))
        val multiLineLayout = ly.take(listOf("multiLineScale", "worldLyricLayout", "stanzaTilt", "stanzaHideSung"))
        val wallLayout = ly.take(listOf("wallScale", "wallLines", "wallMaxDistance", "wallFallback"))
        val rainLayout = ly.take(listOf("rainScale", "rainLines", "rainDistance", "rainDropHeight", "rainSpread"))
        val cockpitLayout = ly.take(listOf("sidePosition", "sideLines", "sideTextSize"))
        val wallLook = ly.take(listOf("wallLook", "wallWordPop"))
        val rainLook = ly.take(listOf("rainLook", "rainSplitColumns", "rainLatinMode", "rainRipple", "rainRippleScale", "rainFont"))
        val worldLook = ly.take(listOf("lyricFont", "wallFont", "lyricColors", "textColor", "translationColor", "rainbowSpeed"))
        val cockpitLook = ly.take(listOf("sideFont", "sideColors", "sideColor", "sideGlow", "sideGlass"))
        val display = ly.take(listOf("translation", "romanization", "autoContrast", "splitLines"))
        val modeTabsRow = Row("Lyric mode tabs", "", lm, Ctl.LYRIC_MODE_TABS, null, { "" }, key = "lyricModeTabs",
            show = { lm.activeModes().size >= 2 })
        val lyrics = mutableListOf(
            Group("lyric_style", "Lyric style", lm, listOf(rows(ly.take(listOf("lyricStyle")))), fullWidth = true),
            Group("lyric_mode_tabs", "Lyric mode tabs", lm, listOf(rows(listOf(modeTabsRow))), fullWidth = true,
                bareCard = true),
            Group("lyric_layout", "Layout", lm, listOf(rows(worldLayout + wallLayout + rainLayout), disclosure("Multi-line layout", multiLineLayout)), column = 0,
                show = worldWallOrRain),
            Group("lyric_appearance", "Appearance", lm, listOf(rows(wallLook + rainLook + worldLook)), column = 1,
                show = worldWallOrRain),
            Group("lyric_cockpit_layout", "Layout", lm, listOf(rows(cockpitLayout)), column = 0,
                show = side),
            Group("lyric_cockpit_appearance", "Appearance", lm, listOf(rows(cockpitLook)), column = 1,
                show = side),
            Group("lyric_display", "Display & presets", lm, listOf(rows(display + presetRow)), column = 0),
            tuning("lyric_ktv", "KTV", 1, worldOrWall, rows(ly.take(listOf(
                "ktvMode", "ktvInstrumental", "ktvLyricColors", "ktvBaseColor", "ktvSungColor", "ktvBaseShadow", "ktvSungShadow",
            )))),
            tuning("lyric_world_tuning", "3D tuning", 0, world,
                Section("Placement", ly.take(listOf("stayOnScreen", "facePlayer", "keepAway", "aboveGround", "avoidBlocks", "spread"))),
                Section("Glow and motion", ly.take(listOf(
                    "glow", "glowNightOnly", "glowStrength", "glowRadius", "wiggle", "wiggleFps", "wiggleAmount",
                    "wordPop", "textFlash", "flashSize", "translationAnimation", "translationWiggle",
                )))),
            tuning("lyric_cockpit_tuning", "Cockpit tuning", 1, side,
                Section("Geometry and movement", ly.take(listOf(
                    "sideOffsetX", "sideOffsetY", "sideWidth", "sideLineSpacing", "sideTilt", "sidePitch", "sideItalic",
                    "sideGuide", "sideInertia", "sideInertiaStrength",
                ))),
                Section("Text and glass", ly.take(listOf(
                    "sideTint", "sideBrightness", "sideOpacity", "sideOtherLines", "sideTextGlow", "sideGlowStrength", "sideRefraction",
                )))),
        )
        val danceSwitch = ly.take(listOf("dance")).map {
            Row("Enable mob dance", it.desc, it.value, it.ctl, it.dep, it.fmt, it.scale, it.key, it.show)
        }
        val danceMotion = ly.take(listOf("danceRadius", "danceSquash", "danceStretch", "danceSpin", "danceSpinSpeed", "danceAuto", "danceTap", "danceOffset"))
        ly.take().let { if (it.isNotEmpty()) lyrics += Group("lyric_other", "Other", lm, listOf(rows(it))) }

        // ---------------------------------------------------------------- 音乐与 HUD
        val original = bool(module, "originalAudio")
        val player = Src(module,
            deps = mapOf("envRain" to "envAudio", "envStrength" to "envAudio", "envRays" to "envAudio"),
            fmts = mapOf("envStrength" to ::percent, "inactiveVolume" to ::percent,
                "requestPosX" to ::percent, "requestPosY" to ::percent,
                "requestHudTextSize" to { (it as IntValue).value.toString() + "%" },
                "requestNoticeSeconds" to { I18n.format("%s s", (it as IntValue).value) }),
            conds = mapOf("inactiveVolume" to { !module.inactiveAutoPause.get() }),
            // 原声模式绕过音量均衡，开着时均衡这一行收起
            shows = mapOf("normalize" to { !original.get() }))
        player.left.remove("shuffle")   // 随机播放用播放栏上的按钮就够了，设置页不再显示（状态照样保存）
        player.left.remove("repeatOne") // 单曲循环同样通过播放栏控制
        player.left.remove("musicSource") // 音源通过侧栏切换。
        player.left.remove("appleLibraryHidden")
        player.left.remove("audioQuality") // 网易云音质从底部播放栏选择。
        for (k in listOf("windowX", "windowY", "windowW", "windowH", "lyricsPageSize", "lyricsPageTranslation", "lyricsPageRomanization")) {
            player.left.remove(k) // 在窗口或歌词页内调整。
        }
        if (!DangoMusic.instance.platform.hasGameAudio) player.left.remove("audioOutput") // 1.8.9 只有 Java Sound
        val islandModule = mm.get(DynamicIslandModule::class.java)
        val island = Src(islandModule, fmts = mapOf("posX" to ::percent, "posY" to ::percent), shows = mapOf(
            "islandAnimations" to { !islandModule.hasPlayerCardLayout },
        ))
        player.left.remove("volume") // Volume remains on the controls and is still persisted.
        val playback = player.take(listOf("inactiveAutoPause", "inactiveVolume", "originalAudio", "normalize", "playbackFades", "resumeSession"))
        val environment = player.take(listOf("envAudio", "envRain", "envStrength", "envRays"))
        val playerRows = player.take(listOf("language", "collapseSettingsOnClose", "songCommentsEnabled"))
        val neteaseLooks = player.take(listOf(
            "neteaseInterfaceStyle", "neteaseMenuTextSize", "neteaseMenuFont", "neteasePlayerBarSize",
        ))
        val appleLooks = player.take(listOf("appleSidebarStyle", "appleMenuTextSize", "appleMenuFont", "applePlayerBarSize"))
        val islandF1 = island.take(listOf("islandWhileHudHidden"))
        val requestF1 = player.take(listOf("requestHudWhileHidden"))
        fun Row.withLabel(newLabel: String) = Row(newLabel, desc, value, ctl, dep, fmt, scale, key, show)
        val f1Rows = worldF1.map { it.withLabel("Lyrics") } +
            islandF1.map { it.withLabel("Dynamic Island") } +
            requestF1.map { it.withLabel("Bilibili song requests") }
        val output = player.take(listOf("audioOutput", "audioBuffer")) +
            Row("Cache usage", "NetEase audio stored on disk", Unit, Ctl.CACHE, null, { "" }, key = "cacheUsage")
        val generalGroups = listOf(
            Group("general_player", "Player", module, listOf(rows(playerRows)), column = 0),
            Group("general_interface", "Interface", module,
                listOf(Section("NetEase", neteaseLooks), Section("Apple Music", appleLooks)), column = 1),
        )
        val playbackGroups = listOf(
            Group("audio_playback", "Playback", module, listOf(rows(playback)), column = 0),
            Group("audio_environment", "Environment audio", module, listOf(rows(environment)), column = 1,
                dim = original::get, note = { if (original.get()) "Original audio is on" else null }),
            Group("audio_output", "Output & cache", module, listOf(rows(output)), column = 1),
        )
        val requestFunction = player.take(listOf("bilibiliRequests", "bilibiliMock")) + listOf(
            Row("Bilibili connection", "", BilibiliAction.STATUS, Ctl.BILIBILI, null, { "" },
                show = { module.bilibiliRequests.get() }),
            Row("Bilibili room number", "Enter the number shown in the livestream link", BilibiliAction.ROOM,
                Ctl.BILIBILI, null, { "" }, show = { module.bilibiliRequests.get() && !module.bilibiliMock.get() }),
            Row("Reconnect to Bilibili", "", BilibiliAction.RETRY, Ctl.BILIBILI, null, { "" },
                show = { module.bilibiliRequests.get() && !module.bilibiliMock.get() }),
            Row("Send mock requests", "Test with sample danmaku and NetEase search", BilibiliAction.MOCK,
                Ctl.BILIBILI, null, { "" }, show = { module.bilibiliRequests.get() && module.bilibiliMock.get() }),
        ) + player.take(listOf("requestNoticeSeconds"))
        val requestAppearance = player.take(listOf(
            "requestHudBackground", "requestHudSmallCorners", "requestHudWidth", "requestHudHeight",
            "requestHudAutoHeight", "requestHudFont", "requestHudTextSize", "requestHudTextColor",
            "requestPosX", "requestPosY", "requestHudLocked",
        ))
        val islandSwitch = Row("Enable Dynamic Island", "Show the Dynamic Island over the game", islandModule,
            Ctl.TOGGLE, null, { "" }, key = "islandEnabled")
        val islandMain = island.take(listOf("islandLayout", "islandBackground", "islandFont", "scale", "islandAnimations"))
        val islandPosition = island.take(listOf("posX", "posY", "islandLocked"))
        val hudGroups = listOf(
            Group("hud_island", "Dynamic Island", islandModule,
                listOf(rows(listOf(islandSwitch) + islandMain + island.take()), disclosure("Position", islandPosition)), column = 0),
            Group("hud_f1", "When F1 hides the game HUD", module, listOf(rows(f1Rows)), column = 1),
            Group("hud_requests", "Bilibili song requests", module,
                listOf(rows(requestFunction), disclosure("Request card appearance", requestAppearance)), column = 1),
        )
        val hudKeys = player.take(listOf("openKey", "keyLyrics", "keyBilibiliRequests"))
        val playbackKeys = player.take(listOf("keyPause", "keyPrev", "keyNext", "keyStop", "keyVolUp", "keyVolDown"))
        val hotkeys = listOf(
            Group("keys_hud", "Player & HUD", module, listOf(rows(hudKeys)), column = 0),
            Group("keys_playback", "Playback controls", module, listOf(rows(playbackKeys + player.take())), column = 1),
        )

        // ---------------------------------------------------------------- 多人
        val nearbyModule = mm.get(NearbyModule::class.java)
        val shareMusic = bool(nearbyModule, "shareMusic")
        val shareGroup = bool(nearbyModule, "shareGroup")
        val nearby = Src(nearbyModule,
            deps = mapOf("resumeAfterGroup" to "groupTakeover"),
            // 音质对附近共享和听歌房共享都有效，两个都关着时收起
            shows = mapOf("shareQuality" to { shareMusic.get() || shareGroup.get() }))
        nearby.left.remove("hearGroup") // Listening is controlled by joining or leaving the room.
        val socialGroups = listOf(
            Group("social_nearby", "Nearby sharing", nearbyModule, listOf(rows(
                nearby.take(listOf("shareMusic", "shareQuality", "hearNearby", "shareLyrics", "seeLyrics"))
                    .map { if (it.key == "shareQuality") it.withLabel("Shared stream quality") else it },
            )), column = 0, note = {
                when {
                    lm.lyricsHidden() -> "Lyric style is set to Hidden"
                    lm.sideVisible() -> "Others' lyrics show in your cockpit list"
                    else -> null
                }
            }),
            Group("social_rooms", "Listening rooms", nearbyModule,
                listOf(rows(nearby.take(listOf("shareGroup", "groupTakeover", "resumeAfterGroup")) + nearby.take())), column = 1),
            Group("social_dance", "Mob dance", lm, listOf(rows(danceSwitch), disclosure("Motion & timing", danceMotion)), column = 0),
        )
        return listOf(generalGroups, playbackGroups, lyrics, hudGroups, socialGroups, hotkeys)
    }

    // ---------------------------------------------------------------- 绘制

    fun draw(page: LayoutBounds) {
        val names = Tab.entries.map { I18n.text(it.label) }
        val bodyTop = page.y + 38f
        val showRail = page.width >= 480f
        val railWidth = 154f
        val tabsPerRow = if (page.width < 380f) 2 else 3
        val tabStep = 28f
        val top = if (showRail) bodyTop else bodyTop + ((names.size + tabsPerRow - 1) / tabsPerRow) * tabStep + 6f
        val bottom = page.bottom - ui.bottomInset

        ui.headerAnim {
            drawSearchField(LayoutBounds(page.x, page.y + 2f, minOf(260f, (page.width - 42f).coerceAtLeast(0f)), 26f))
            drawOverflowButton(LayoutBounds(page.right - 26f, page.y + 2f, 26f, 26f))
        }
        if (showRail) {
            drawCategoryRail(LayoutBounds(page.x, bodyTop, railWidth, (bottom - bodyTop).coerceAtLeast(0f)), names)
        } else {
            drawTabs(page, bodyTop, names, tabsPerRow, tabStep)
        }

        val contentX = if (showRail) page.x + railWidth + 14f else page.x
        val view = LayoutBounds(contentX, top, (page.right - contentX).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f))
        val placed = place(tabs[selectedTab.ordinal], view)
        drawSettingsList(view, placed, I18n.text(selectedTab.label))
        drawResetNotice(page, top)
        drawExportNotice(page, top)
        drawPresetNotice(page, top)
        drawSettingsPopups(view)
        drawSearchResults(page)
        drawOverflowMenu(page)
        drawTooltip(view)
    }

    private fun drawSettingsList(view: LayoutBounds, placed: List<Placed>, title: String? = null) {
        area = view
        val contentH = placed.maxOfOrNull { it.y + it.h } ?: 0f
        maxScroll = max(0f, contentH + 8f - view.height)
        alignSearchHit(placed)
        target = target.coerceIn(0f, maxScroll)
        pos = pos.coerceIn(0f, maxScroll)
        if (view.height <= 0f || view.width <= 0f) return

        val modeP = if (placed.any { it.g.id in lyricModeAnimatedIds }) lyricModeFade.tick(1f).coerceIn(0f, 1f) else 1f
        ui.beginClip(view)
        ui.shifted(0f, 0f, if (debugMode) 1f else tabFade.tick(1f).coerceIn(0f, 1f)) {
            if (title != null) {
                ui.text(ui.trim(title, view.width, 16f, Theme.FONT_SEMIBOLD), view.x, view.y + 3f - pos,
                    16f, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
            }
            for (p in placed) {
                val bounds = LayoutBounds(view.x + p.x, view.y + p.y - pos, p.width, p.h)
                if (bounds.bottom > view.y && bounds.y < view.bottom) {
                    if (p.g.id in lyricModeAnimatedIds && modeP < 0.999f) {
                        ui.shifted(0f, (1f - modeP) * 9f, modeP) { drawGroup(bounds, p, view) }
                    } else {
                        drawGroup(bounds, p, view)
                    }
                }
            }
        }
        ui.endClip()
        if (maxScroll > 0f) {
            val th = (view.height * view.height / (contentH + 8f)).coerceAtLeast(28f).coerceAtMost(view.height)
            val ty = view.y + (view.height - th) * (pos / maxScroll)
            val barX = if (debugMode) view.right + 4f else view.right + 5f
            ui.ctx.drawShape(LayoutBounds(barX, ty, 3f, th), ShapeStyle(Color(1f, 1f, 1f, 0.28f), 1.5f))
        }
    }

    private fun drawSettingsPopups(view: LayoutBounds) {
        if (picker != null || fontChoice != null || choiceRow != null) ui.mt.flush(ui.scale)
        drawPicker(view)
        drawFontList(view)
        drawChoiceMenu(view)
    }

    private fun drawSearchField(bounds: LayoutBounds) {
        searchRect = bounds
        ui.drawNeteaseAppleSearchField(bounds, searchQuery, I18n.text("Search settings"), searchFocused,
            bounds.x + 13f, 12f, bounds.x + 25f, bounds.right - 9f, 11f, accent)
    }

    private fun focusSearch() {
        closeOverflow()
        dismissTooltip()
        commitEdit()
        stopDrag()
        bindingKey = null
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
        screen.blurTextFields()
        searchFocused = true
        refreshSearch()
    }

    fun blurSearch(clear: Boolean = false) {
        searchFocused = false
        searchPopup = LayoutBounds()
        searchHits.clear()
        if (clear) {
            searchQuery = ""
            searchResults = emptyList()
            pendingSearch = null
            highlightedSearch = null
        }
    }

    private fun refreshSearch() {
        selectedSearch = 0
        searchOffset = 0
        if (searchQuery.isBlank()) {
            searchResults = emptyList()
            return
        }
        val matches = mutableListOf<Pair<SearchHit, Int>>()
        for (tab in Tab.entries) {
            for (group in tabs[tab.ordinal]) {
                if (group.bareCard) continue
                fun consider(row: Row?, sectionIndex: Int? = null) {
                    val hit = SearchHit(tab, group, row, sectionIndex)
                    val description = row?.desc.orEmpty()
                    val choices = row?.let { choiceLabels[it.key] }.orEmpty()
                    val detail = (listOf(description, hit.label, group.title, hit.section?.title.orEmpty(), tab.label) + choices)
                        .flatMap { listOf(it, I18n.text(it)) }.distinct().joinToString(" ")
                    val rank = SettingsSearchRank.score(searchQuery, I18n.text(hit.label),
                        detail, I18n.text(group.title), I18n.text(tab.label))
                    if (rank >= 0) matches += hit to (rank + if (hit.visible) 2 else 0)
                }
                consider(null)
                for ((index, section) in group.sections.withIndex()) {
                    if (section.title != null) consider(null, index)
                    for (row in section.rows) consider(row, index)
                }
            }
        }
        searchResults = matches.sortedByDescending { it.second }.map { it.first }
    }

    private fun drawSearchResults(page: LayoutBounds) {
        searchPopup = LayoutBounds()
        if (!searchFocused || searchQuery.isBlank()) return
        val itemHeight = 32f
        val space = page.bottom - ui.bottomInset - searchRect.bottom - 5f
        val rows = minOf(7, ((space - 8f) / itemHeight).toInt())
        if (rows <= 0) return
        searchVisibleRows = rows
        searchOffset = searchOffset.coerceIn(0, (searchResults.size - rows).coerceAtLeast(0))
        val shown = searchResults.drop(searchOffset).take(rows)
        val width = minOf(page.width - 1f, maxOf(searchRect.width, 244f))
        val popup = LayoutBounds(searchRect.x, searchRect.bottom + 5f, width, maxOf(1, shown.size) * itemHeight + 8f)
        searchPopup = popup
        ui.mt.flush(ui.scale)
        drawSettingsSearchCard(popup)
        if (shown.isEmpty()) {
            val none = ui.trim(I18n.text("No matching settings"), popup.width - 24f, 11f)
            ui.text(none, popup.x + 12f, popup.y + 13f, 11f, Theme.TEXT_SECONDARY)
        }
        for ((index, hit) in shown.withIndex()) {
            val row = LayoutBounds(popup.x + 4f, popup.y + 4f + index * itemHeight, popup.width - 8f, itemHeight)
            val selected = index + searchOffset == selectedSearch
            if (index > 0) {
                ui.ctx.drawShape(LayoutBounds(row.x + 8f, row.y, row.width - 16f, 1f), ShapeStyle(Theme.SEPARATOR))
            }
            if (selected || ui.hover(row)) {
                ui.card(row, if (selected) Theme.CARD_HOVER else Theme.CARD, 4f)
            }
            val label = ui.trim(I18n.text(hit.label), row.width - 24f, 12f, Theme.FONT_MEDIUM)
            val path = listOfNotNull(
                I18n.text(hit.tab.label), hit.row?.let { I18n.text(hit.group.title) },
                if (hit.visible) null else I18n.text("Currently hidden"),
            ).joinToString(" › ")
            ui.text(label, row.x + 8f, row.y + 4f, 12f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
            ui.text(ui.trim(path, row.width - 24f, 9.5f), row.x + 8f, row.y + 18f, 9.5f, Theme.TEXT_TERTIARY)
            Theme.drawChevron(ui.ctx, row.right - 11f, row.y + row.height / 2f, 7f, 0f, Theme.TEXT_SECONDARY)
            searchHits += row to hit
        }
    }

    private fun drawSettingsSearchCard(bounds: LayoutBounds) {
        val radius = 6f
        val ctx = ui.ctx
        val shadow = ShadowStyle(Color(0f, 0f, 0f, 0.25f), 12f, Vec2(0f, 3f), outside = true)
        ctx.drawShape(bounds, ShapeStyle(radius = radius, shadow = shadow))
        if (screen.usesAppleLayout) {
            screen.coverBackdrop.drawMenuPanel(bounds, radius, Color(0.03f, 0.035f, 0.045f, 0.34f))
        } else {
            ctx.drawGlass(bounds, Theme.GLASS_WINDOW.copy(radius = radius, refraction = 0f, bevel = 1f,
                dispersion = 0f, highlight = 0f, shadow = ShadowStyle()))
        }
        ui.card(bounds, Theme.CARD, radius)
    }

    private fun lyricModeFor(hit: SearchHit): LyricsModule.LyricMode? {
        if (hit.tab != Tab.LYRICS) return null
        val lm = DangoMusic.instance.moduleManager.get(LyricsModule::class.java)
        return when {
            hit.group.id in setOf("lyric_cockpit_layout", "lyric_cockpit_appearance", "lyric_cockpit_tuning") ->
                LyricsModule.LyricMode.COCKPIT
            hit.group.id == "lyric_world_tuning" -> LyricsModule.LyricMode.WORLD
            hit.row != null -> when {
                hit.row.key.startsWith("wall") -> LyricsModule.LyricMode.WALL
                hit.row.key.startsWith("rain") -> LyricsModule.LyricMode.GRAVITY_RAIN
                hit.row.key.startsWith("side") -> LyricsModule.LyricMode.COCKPIT
                hit.row.key in setOf(
                    "scale", "multiLineScale", "distance", "worldLyricLines", "worldLyricLayout", "stanzaTilt",
                    "stanzaHideSung", "lyricFont", "translationAnimation", "translationWiggle", "wordPop",
                    "textFlash", "flashSize", "glow", "glowNightOnly", "glowStrength", "glowRadius",
                    "wiggle", "wiggleFps", "wiggleAmount", "stayOnScreen", "facePlayer", "keepAway",
                    "aboveGround", "avoidBlocks", "spread",
                ) -> LyricsModule.LyricMode.WORLD
                hit.row.key in setOf(
                    "lyricColors", "textColor", "translationColor", "rainbowSpeed",
                ) -> {
                    val cur = currentLyricConfigMode(lm)
                    when {
                        cur == LyricsModule.LyricMode.WALL || cur == LyricsModule.LyricMode.WORLD ||
                            cur == LyricsModule.LyricMode.GRAVITY_RAIN -> cur
                        lm.wallVisible() -> LyricsModule.LyricMode.WALL
                        lm.rainVisible() -> LyricsModule.LyricMode.GRAVITY_RAIN
                        else -> LyricsModule.LyricMode.WORLD
                    }
                }
                hit.row.key in setOf(
                    "ktvMode", "ktvInstrumental",
                    "ktvLyricColors", "ktvBaseColor", "ktvSungColor", "ktvBaseShadow", "ktvSungShadow",
                ) -> {
                    val cur = currentLyricConfigMode(lm)
                    if (cur == LyricsModule.LyricMode.WALL || cur == LyricsModule.LyricMode.WORLD) cur
                    else if (lm.wallVisible()) LyricsModule.LyricMode.WALL
                    else LyricsModule.LyricMode.WORLD
                }
                else -> null
            }
            else -> null
        }
    }

    private fun revealSearchHit(hit: SearchHit) {
        blurSearch(clear = true)
        switchTab(hit.tab.ordinal)
        lyricModeFor(hit)?.let { targetMode ->
            val lm = DangoMusic.instance.moduleManager.get(LyricsModule::class.java)
            if (lm.isModeEnabled(targetMode)) selectedLyricConfigMode = targetMode
        }
        val destination = when {
            hit.visible -> hit
            hit.group.show?.invoke() != false -> SearchHit(hit.tab, hit.group, null)
            else -> tabs[hit.tab.ordinal].firstOrNull { it.show?.invoke() != false }
                ?.let { SearchHit(hit.tab, it, null) } ?: return
        }
        if (destination.group.disclosureCard) expandedGroups.add(destination.group.sectionKey(-1))
        val sectionIndex = destination.sectionIndex
        if (sectionIndex != null && destination.section?.isCollapsible == true) {
            expandedGroups.add(destination.group.sectionKey(sectionIndex))
        }
        for (section in destination.group.sections) for (row in section.rows) rowVis.remove(row)
        pendingSearch = destination
        highlightedSearch = destination
        searchHighlightUntil = System.nanoTime() + 1_800_000_000L
    }

    private fun alignSearchHit(placed: List<Placed>) {
        val hit = pendingSearch ?: return
        pendingSearch = null
        val group = placed.firstOrNull { it.g === hit.group } ?: return
        var y = group.y
        val section = group.sections.firstOrNull { it.index == hit.sectionIndex }
        if (section != null) {
            y += group.labelH + section.y
            if (hit.row != null) {
                y += section.heading
                for (row in section.rows) {
                    if (row.row === hit.row) break
                    y += row.height * row.visibility
                }
            }
        }
        target = (y - 10f).coerceIn(0f, maxScroll)
        pos = target
    }

    fun searchClick(x: Int, y: Int): Boolean {
        dismissTooltip()
        if (searchRect.contains(x, y)) {
            focusSearch()
            return true
        }
        if (searchFocused && searchPopup.contains(x, y)) {
            searchHits.firstOrNull { it.first.contains(x, y) }?.second?.let(::revealSearchHit)
            return true
        }
        blurSearch()
        return false
    }

    fun scrollSearch(wheel: Int, x: Int, y: Int): Boolean {
        dismissTooltip()
        if (overflowOpen) return true
        if (!searchFocused || !searchPopup.contains(x, y)) {
            if (!railBounds.contains(x, y)) return false
            railScroll = (railScroll + if (wheel > 0) -32f else 32f).coerceIn(0f, railMaxScroll)
            return true
        }
        val maxOffset = (searchResults.size - searchVisibleRows).coerceAtLeast(0)
        searchOffset = (searchOffset + if (wheel > 0) -1 else 1).coerceIn(0, maxOffset)
        selectedSearch = selectedSearch.coerceIn(searchOffset, searchOffset + searchVisibleRows - 1)
        return true
    }

    private fun searchKeyTyped(typedChar: Char, keyCode: Int): Boolean {
        val platform = DangoClient.platform
        if (!searchFocused) {
            if (!platform.ctrlDown || keyCode != Keys.F) return false
            focusSearch()
            return true
        }
        val before = searchQuery
        when {
            keyCode == Keys.ESCAPE -> blurSearch(clear = true)
            keyCode == Keys.RETURN || keyCode == Keys.NUMPADENTER ->
                searchResults.getOrNull(selectedSearch)?.let(::revealSearchHit)
            keyCode == Keys.UP || keyCode == Keys.DOWN -> if (searchResults.isNotEmpty()) {
                selectedSearch = (selectedSearch + if (keyCode == Keys.UP) -1 else 1).coerceIn(0, searchResults.lastIndex)
                if (selectedSearch < searchOffset) searchOffset = selectedSearch
                if (selectedSearch >= searchOffset + searchVisibleRows) searchOffset = selectedSearch - searchVisibleRows + 1
            }
            keyCode == Keys.BACK || keyCode == Keys.DELETE -> if (searchQuery.isNotEmpty()) {
                searchQuery = searchQuery.substring(0, searchQuery.offsetByCodePoints(searchQuery.length, -1))
            }
            platform.ctrlDown && keyCode == Keys.A -> searchQuery = ""
            platform.ctrlDown && keyCode == Keys.V ->
                searchQuery = (searchQuery + platform.clipboard.replace(Regex("[\\r\\n\\t]+"), " ")).take(80)
            Keys.isAllowedChar(typedChar) -> searchQuery = (searchQuery + typedChar).take(80)
        }
        if (before != searchQuery) refreshSearch()
        return true
    }
    // ---------------------------------------------------------------- 取色器

    private fun rgb(c: Int) = Color((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f, 1f)

    private fun hsv(h: Float, s: Float, v: Float): Int {
        val hh = ((h % 360f) + 360f) % 360f / 60f
        val i = hh.toInt()
        val f = hh - i
        val p = v * (1f - s)
        val q = v * (1f - s * f)
        val t = v * (1f - s * (1f - f))
        val (r, g, b) = when (i) {
            0 -> Triple(v, t, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, t)
            3 -> Triple(p, q, v)
            4 -> Triple(t, p, v)
            else -> Triple(v, p, q)
        }
        return ((r * 255f).roundToInt() shl 16) or ((g * 255f).roundToInt() shl 8) or (b * 255f).roundToInt()
    }

    /** 从颜色算回色相 / 饱和度 / 亮度（灰色时保留原来的色相，拖饱和度不会跳） */
    private fun setPick(c: Int) {
        val r = (c shr 16 and 255) / 255f
        val g = (c shr 8 and 255) / 255f
        val b = (c and 255) / 255f
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        val d = mx - mn
        pickV = mx
        pickS = if (mx <= 0f) 0f else d / mx
        if (d > 0f) {
            pickH = when (mx) {
                r -> 60f * (((g - b) / d) % 6f)
                g -> 60f * ((b - r) / d + 2f)
                else -> 60f * ((r - g) / d + 4f)
            }
            if (pickH < 0f) pickH += 360f
        }
    }

    private fun openPicker(v: ColorValue) {
        commitEdit()
        bindingKey = null
        picker = v
        hexEditing = false
        setPick(v.value)
    }

    fun closePicker() {
        if (hexEditing) applyHex()
        picker = null
        pickerDrag = 0
        hexEditing = false
    }

    private fun applyHex() {
        hexEditing = false
        val v = picker ?: return
        val c = ColorValue.parse(hexText) ?: return
        v.setValue(c)
        setPick(c)
    }

    private fun dragPicker() {
        val v = picker ?: return
        val bar = pickerBars[pickerDrag - 1]
        if (bar.width <= 0f) return
        val p = ((ui.mx - bar.x) / bar.width).coerceIn(0f, 1f)
        when (pickerDrag) {
            1 -> pickH = p * 360f
            2 -> pickS = p
            3 -> pickV = p
        }
        v.setValue(hsv(pickH, pickS, pickV))
    }

    /** 在设置列表上面画取色器：预览 + 十六进制、色相 / 饱和度 / 亮度三条、几个常用色；点击区域放在最前面，优先处理 */
    private fun drawPicker(view: LayoutBounds) {
        val v = picker ?: return
        val ctx = ui.ctx
        val w = minOf(224f, view.width)
        val h = 178f
        var px = pickerAnchor.right - w
        var py = pickerAnchor.bottom + 2f
        if (py + h > view.bottom) py = pickerAnchor.y - h - 2f
        px = px.coerceIn(view.x, max(view.x, view.right - w - 8f))
        py = py.coerceIn(view.y, max(view.y, view.bottom - h))
        val panel = LayoutBounds(px, py, w, h)
        ui.registerPopup(panel)
        ctx.drawShape(panel, ShapeStyle(Color(0.11f, 0.11f, 0.13f, 0.98f), 12f, 1f, Color(1f, 1f, 1f, 0.14f)))
        val wasPopup = ui.inPopup
        ui.inPopup = true
        val hits = ArrayList<Hit>()
        val x = px + 12f
        val iw = w - 24f
        var y = py + 12f

        // 预览 + 十六进制（点一下可以直接输入）+ 恢复默认
        ctx.drawShape(LayoutBounds(x, y, 28f, 28f), ShapeStyle(rgb(v.value), 8f, 1f, Color(1f, 1f, 1f, 0.35f)))
        val hexBox = LayoutBounds(x + 36f, y + 2f, 86f, 24f)
        ui.card(hexBox, if (hexEditing) Theme.CARD_HOVER else Theme.CARD, 6f)
        if (hexEditing) ctx.drawShape(hexBox, ShapeStyle(Color(0f, 0f, 0f, 0f), 6f, 1f, accent))
        val hexShown = if (hexEditing) "#" + hexText + (if (caretVisible()) "|" else "") else v.hex()
        ui.text(hexShown, hexBox.x + 8f, hexBox.y + 12f - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
        hits += hexBox to {
            if (!hexEditing) {
                hexEditing = true
                hexText = v.hex().removePrefix("#")
            }
        }
        val reset = I18n.text("Reset")
        val resetBox = LayoutBounds(px + w - 12f - ui.width(reset, 11f, Theme.FONT_MEDIUM) - 16f, y + 2f, ui.width(reset, 11f, Theme.FONT_MEDIUM) + 16f, 24f)
        ui.card(resetBox, if (ui.hover(resetBox)) Theme.CARD_HOVER else Theme.CARD, 6f)
        ui.text(reset, resetBox.x + 8f, resetBox.y + 12f - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_SECONDARY, Theme.FONT_MEDIUM)
        hits += resetBox to {
            v.reset()
            setPick(v.value)
            hexEditing = false
        }
        y += 40f

        // 三条：色相（彩虹）、饱和度（灰 → 纯色）、亮度（黑 → 颜色）；拖动或点一下
        val segs = intArrayOf(36, 20, 20)
        for (bi in 0..2) {
            val bar = LayoutBounds(x, y, iw, 12f)
            pickerBars[bi] = bar
            val n = segs[bi]
            val sw = bar.width / n
            for (k in 0 until n) {
                val t = (k + 0.5f) / n
                val c = when (bi) {
                    0 -> hsv(t * 360f, 1f, 1f)
                    1 -> hsv(pickH, t, pickV.coerceAtLeast(0.15f))
                    else -> hsv(pickH, pickS, t)
                }
                val radius = if (k == 0 || k == n - 1) 6f else 0f
                ctx.drawShape(LayoutBounds(bar.x + k * sw, bar.y, sw + 0.6f, bar.height), ShapeStyle(rgb(c), radius))
            }
            val knob = when (bi) { 0 -> pickH / 360f; 1 -> pickS; else -> pickV }
            val kx = bar.x + bar.width * knob.coerceIn(0f, 1f)
            ctx.drawShape(LayoutBounds(kx - 7f, bar.y - 1f, 14f, 14f), ShapeStyle(rgb(v.value), 7f, 2f, Color(1f, 1f, 1f, 1f)))
            hits += bar.expand(4f, 6f) to {
                pickerDrag = bi + 1
                hexEditing = false
                dragPicker()
            }
            y += 26f
        }

        // 常用色
        y += 4f
        presets.forEachIndexed { i, c ->
            val sb = LayoutBounds(x + i * (iw - 18f) / (presets.size - 1), y, 18f, 18f)
            val sel = v.value == c
            if (sel) ctx.drawShape(sb.expand(3f, 3f), ShapeStyle(Color(0f, 0f, 0f, 0f), 12f, 1.5f, Theme.TEXT_PRIMARY))
            ctx.drawShape(sb, ShapeStyle(rgb(c), 9f, 1f, Color(1f, 1f, 1f, 0.25f)))
            hits += sb.expand(3f, 3f) to {
                v.setValue(c)
                setPick(c)
                hexEditing = false
            }
        }

        // 面板本身吃掉点击（点空白处不会点到下面的选项）；点击区域插到最前面，比设置列表优先
        ui.inPopup = wasPopup
        hits += panel to {}
        for (hh in hits) pickerHits += hh.first
        ui.hits.addAll(0, hits)
    }

    private val rowH get() = if (debugMode) 34f else 38f
    private val cardGap = 14f
    private val disclosureH = 38f
    private val rowInset = 12f
    private val rowSeparator = Color(1f, 1f, 1f, 0.065f)

    private class PlacedRow(val row: Row, val height: Float, val visibility: Float)
    private class PlacedSection(
        val index: Int, val rows: List<PlacedRow>, val y: Float, val heading: Float, val open: Boolean,
    )
    private class Placed(
        val g: Group, val x: Float, val y: Float, val width: Float, val h: Float,
        val labelH: Float, val sections: List<PlacedSection>,
    )

    private val rowVis = HashMap<Row, Spring>()

    private fun syncLyricModeTransition(groups: List<Group>) {
        if (groups.none { it.id == "lyric_style" }) return
        val lm = DangoMusic.instance.moduleManager.get(LyricsModule::class.java)
        val currentMode = currentLyricConfigMode(lm)
        if (!lyricModeInitialized) {
            lyricModeInitialized = true
            lastAnimatedLyricMode = currentMode
            lyricModeFade.x = 1f
            lyricModeFade.v = 0f
            return
        }
        if (currentMode != lastAnimatedLyricMode) {
            lastAnimatedLyricMode = currentMode
            lyricModeFade.x = 0f
            lyricModeFade.v = 0f
            for (g in groups) {
                if (g.id == "lyric_layout" || g.id == "lyric_appearance") {
                    for (section in g.sections) for (row in section.rows) rowVis.remove(row)
                }
            }
        }
    }

    private fun place(groups: List<Group>, view: LayoutBounds): List<Placed> {
        syncLyricModeTransition(groups)
        val width = view.width.coerceAtLeast(0f)
        val twoColumns = !debugMode && width >= 680f
        val colWidth = if (twoColumns) (width - cardGap) / 2f else width
        val cursor = FloatArray(2) { if (debugMode) 0f else 32f }
        return groups.filter { it.show?.invoke() != false }.mapNotNull { g ->
            val spans = twoColumns && g.fullWidth
            val column = if (!twoColumns || spans) 0 else
                g.column?.coerceIn(0, 1) ?: if (cursor[0] <= cursor[1]) 0 else 1
            val groupWidth = if (spans) width else colWidth
            val labelH = if (g.disclosureCard || g.bareCard) 0f else 22f
            var height = if (g.disclosureCard) disclosureH else 0f
            val cardOpen = !g.disclosureCard || g.sectionKey(-1) in expandedGroups
            val sections = g.sections.mapIndexedNotNull { index, section ->
                val open = cardOpen && (!section.isCollapsible || g.sectionKey(index) in expandedGroups)
                val rows = section.rows.mapNotNull { row ->
                    val shown = open && row.show?.invoke() != false
                    val goal = if (shown) 1f else 0f
                    val visibility = rowVis.getOrPut(row) { Spring(260f, 30f, goal) }.tick(goal).coerceIn(0f, 1f)
                    if (visibility < 0.005f) null else PlacedRow(row, rowHeight(row), visibility)
                }
                val heading = when {
                    section.isCollapsible && cardOpen && section.rows.any { it.show?.invoke() != false } -> disclosureH
                    section.title != null && rows.isNotEmpty() -> 25f * rows.maxOf { it.visibility }
                    else -> 0f
                }
                if (rows.isEmpty() && heading == 0f) return@mapIndexedNotNull null
                PlacedSection(index, rows, height, heading, open).also {
                    height += heading + rows.sumOf { (it.height * it.visibility).toDouble() }.toFloat()
                }
            }
            if (g.bareCard && sections.isEmpty()) {
                lyricTabPillReady = false
                return@mapNotNull null
            }
            val gapScale = if (g.bareCard) (sections.firstOrNull()?.rows?.firstOrNull()?.visibility ?: 0f) else 1f
            val y = if (spans) maxOf(cursor[0], cursor[1]) else cursor[column]
            cursor[column] = y + labelH + height + cardGap * gapScale
            if (spans) cursor[1] = cursor[0]
            Placed(g, column * (colWidth + cardGap), y, groupWidth, labelH + height, labelH, sections)
        }
    }

    private fun switchTab(index: Int) {
        closeOverflow()
        dismissTooltip()
        if (index == selectedTab.ordinal) return
        commitEdit()
        clearCacheUntil = 0L
        ScreenState.settingsTab = index
        tabFade.x = 0f
        tabFade.v = 0f
        lyricTabPillReady = false
        lyricModeInitialized = false
        resetScroll()
        bindingKey = null
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
    }

    private var railBounds = LayoutBounds()
    private var railScroll = 0f
    private var railMaxScroll = 0f

    private fun drawCategoryRail(rail: LayoutBounds, names: List<String>) {
        if (rail.height <= 0f) return
        val itemH = 32f
        val dividerH = 9f
        railMaxScroll = (12f + names.size * itemH + 2f * dividerH - rail.height).coerceAtLeast(0f)
        railScroll = railScroll.coerceIn(0f, railMaxScroll)
        val card = rail
        railBounds = card
        ui.card(card, Color(1f, 1f, 1f, 0.035f), 12f)
        ui.beginClip(card)
        var y = card.y + 6f - railScroll
        names.forEachIndexed { index, name ->
            val tab = Tab.entries[index]
            val b = LayoutBounds(card.x + 6f, y, card.width - 12f, itemH)
            val hit = b.intersect(card)
            val active = tab == selectedTab
            if (hit.height > 0f) {
                if (active || ui.hover(hit)) ui.card(b, Color(1f, 1f, 1f, if (active) 0.11f else 0.06f), 7f)
                val color = if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY
                val font = if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM
                PlayerIcons.draw(ui.ctx, tab.icon, b.x + 15f, b.y + itemH / 2f, 14f, color)
                val labelWidth = b.width - 35f
                val size = (11.5f * labelWidth / ui.width(name, 11.5f, font).coerceAtLeast(1f)).coerceIn(10f, 11.5f)
                val label = ui.trim(name, labelWidth, size, font)
                ui.text(label, b.x + 28f, b.y + (itemH - size) / 2f, size, color, font)
                ui.hits += hit to { switchTab(index) }
            }
            y += itemH
            if (tab == Tab.PLAYBACK || tab == Tab.SOCIAL) {
                drawSeparator(card.copy(y = y + (dividerH - 1f) / 2f))
                y += dividerH
            }
        }
        ui.endClip()
    }

    private fun drawTabs(page: LayoutBounds, top: Float, names: List<String>, perRow: Int, step: Float) {
        for ((row, labels) in names.chunked(perRow).withIndex()) {
            val bar = LayoutBounds(page.x, top + row * step, page.width, step - 4f)
            ui.card(bar, Theme.CARD, 11f)
            val width = (bar.width - 8f) / labels.size
            labels.forEachIndexed { column, name ->
                val index = row * perRow + column
                val b = LayoutBounds(bar.x + 4f + column * width, bar.y + 4f, width, bar.height - 8f)
                val active = index == selectedTab.ordinal
                if (active || ui.hover(b)) ui.card(b, if (active) Color(1f, 1f, 1f, 0.11f) else Theme.CARD_HOVER, 8f)
                val label = ui.trim(name, b.width - 10f, 11.5f, Theme.FONT_SEMIBOLD)
                val labelWidth = ui.width(label, 11.5f, Theme.FONT_SEMIBOLD)
                ui.text(label, b.x + (b.width - labelWidth) / 2f, b.y + (b.height - 10f) / 2f, 11.5f,
                    if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
                ui.hits += b to { switchTab(index) }
            }
        }
    }

    private fun isModified(r: Row): Boolean = when (val v = r.value) {
        is Module -> if (r.ctl == Ctl.LYRIC_MODE_TABS) false else v.enabled != v.enabledByDefault
        is BooleanValue -> v.get() != v.default
        is IntValue -> when (r.ctl) {
            Ctl.LANGUAGE -> false
            Ctl.LYRIC_STYLE_PICKER -> {
                val lm = DangoMusic.instance.moduleManager.get(LyricsModule::class.java)
                lm.activeModes() != lm.defaultModes()
            }
            else -> v.value != v.default
        }
        is FloatValue -> kotlin.math.abs(v.value - v.default) > 1e-4f
        is ColorValue -> v.value != (v.default and 0xFFFFFF)
        is FontChoice -> v.font.value != v.font.default || (v.smooth != null && v.smooth.get() != v.smooth.default)
        else -> false
    }

    private fun groupModifiedCount(g: Group): Int = g.sections.sumOf { section -> section.rows.count(::isModified) }

    private fun supportsRowReset(g: Group, r: Row): Boolean = when (r.key) {
        "posX", "posY", "requestHudWidth", "requestHudHeight", "requestPosX", "requestPosY" -> true
        "scale" -> g.id == "hud_island"
        else -> false
    }

    private fun resetSingleRow(r: Row) {
        commitEdit()
        resetSetting(r)
    }

    private fun resetGroup(g: Group) {
        commitEdit()
        closePicker()
        closeFontListNow()
        closeChoiceMenuNow()
        bindingKey = null
        for (section in g.sections) for (r in section.rows) resetSetting(r)
        if (g.id == "lyric_display" || g.id == "lyric_style") lastAppliedPreset = null
        presetAppliedNotice = TimedNotice(I18n.text("Group reset to defaults"))
    }

    private fun resetSetting(r: Row) {
        when (val v = r.value) {
            is Module -> if (r.ctl != Ctl.LYRIC_MODE_TABS) v.enabled = v.enabledByDefault
            is BooleanValue -> v.reset()
            is IntValue -> when (r.ctl) {
                Ctl.LANGUAGE -> Unit
                Ctl.LYRIC_STYLE_PICKER -> DangoMusic.instance.moduleManager.get(LyricsModule::class.java).resetLyricModes()
                Ctl.KEY -> module.resetKeyBinding(v)
                else -> v.reset()
            }
            is FloatValue -> v.reset()
            is ColorValue -> v.reset()
            is FontChoice -> {
                v.font.reset()
                v.smooth?.reset()
            }
        }
    }

    private fun drawGroup(b: LayoutBounds, p: Placed, clip: LayoutBounds) {
        val g = p.g
        val card = LayoutBounds(b.x, b.y + p.labelH, b.width, b.height - p.labelH)
        if (g.bareCard) {
            drawGroupRows(card, p, clip, null)
            return
        }
        ui.ctx.drawShape(card, ShapeStyle(Color(1f, 1f, 1f, 0.055f), 10f, 1f, Color(1f, 1f, 1f, 0.08f)))
        val heading = b.copy(height = if (g.disclosureCard) disclosureH else p.labelH - 6f)
        val highlight = highlightedSearch?.takeIf { it.group === g && System.nanoTime() < searchHighlightUntil }
        if (highlight != null && highlight.sectionIndex == null && highlight.row == null) ui.card(heading, accent.copy(a = 0.18f), 7f)
        val resetPadding = drawGroupReset(g, heading, clip)
        if (g.disclosureCard) {
            drawDisclosure(heading, g.title, g.sectionKey(-1), clip, resetPadding)
        } else {
            val note = g.note?.invoke()?.let(I18n::text)
            val available = (heading.width - 6f - resetPadding).coerceAtLeast(0f)
            val titleWidth = if (note == null) available else available * 0.57f
            val title = ui.trim(I18n.text(g.title), titleWidth, 12f, Theme.FONT_SEMIBOLD)
            ui.text(title, heading.x + 2f, heading.y + 1f, 12f, Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
            if (note != null) {
                val titleEnd = ui.width(title, 12f, Theme.FONT_SEMIBOLD) + 8f
                val shown = ui.trim(note, (available - titleEnd).coerceAtLeast(0f), 10f)
                ui.text(shown, heading.x + 2f + available - ui.width(shown, 10f), heading.y + 2f, 10f, Theme.TEXT_TERTIARY)
            }
        }

        drawGroupRows(card, p, clip, highlight)
    }

    private fun drawGroupRows(card: LayoutBounds, p: Placed, clip: LayoutBounds, highlight: SearchHit?) {
        val g = p.g
        for (section in p.sections) {
            val data = g.sections[section.index]
            var y = card.y + section.y
            if (section.heading > 0f) {
                val bounds = LayoutBounds(card.x, y, card.width, section.heading)
                if (section.y > 0f) drawSeparator(bounds)
                if (highlight != null && highlight.sectionIndex == section.index && highlight.row == null) ui.card(bounds, accent.copy(a = 0.18f), 7f)
                val title = data.title.orEmpty()
                if (data.isCollapsible && section.heading == disclosureH) {
                    drawDisclosure(bounds, title, g.sectionKey(section.index), clip)
                } else {
                    ui.text(ui.trim(I18n.text(title), bounds.width - rowInset * 2f, 11f, Theme.FONT_SEMIBOLD),
                        bounds.x + rowInset, y + 8f, 11f, Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
                }
                y += section.heading
            }
            for ((index, placedRow) in section.rows.withIndex()) {
                val row = placedRow.row
                val bounds = LayoutBounds(card.x, y, card.width, placedRow.height)
                val visibleBounds = bounds.copy(height = placedRow.height * placedRow.visibility)
                y = visibleBounds.bottom
                if (visibleBounds.bottom <= clip.y || bounds.y >= clip.bottom) continue
                val appear = ((placedRow.visibility - 0.55f) / 0.45f).coerceIn(0f, 1f)
                if (appear <= 0f) continue
                val rowClip = visibleBounds.intersect(clip)
                val animating = placedRow.visibility < 0.999f
                if (animating) ui.beginClip(rowClip)
                try {
                    if (bounds.y > card.y && (index > 0 || section.heading == 0f || data.isCollapsible)) drawSeparator(bounds)
                    if (highlight?.row === row) ui.card(bounds, accent.copy(a = 0.18f), 7f)
                    val dimmed = (!g.owner.enabled && row.value !== g.owner) || g.dim?.invoke() == true || row.dep?.invoke() == false
                    val opacity = if (dimmed) 0.4f else 1f
                    val alpha = rowFade.getOrPut(row) { Spring(170f, 26f, opacity) }.tick(opacity).coerceIn(0.4f, 1f)
                    val interactive = section.open && row.show?.invoke() != false && !animating
                    val hitClip = if (interactive) rowClip else LayoutBounds()
                    ui.shifted(0f, 0f, alpha * appear) { drawRow(bounds, row, hitClip, supportsRowReset(g, row)) }
                } finally {
                    if (animating) ui.beginClip(clip)
                }
            }
        }
    }

    private fun drawSeparator(b: LayoutBounds) {
        ui.ctx.drawShape(LayoutBounds(b.x + rowInset, b.y, (b.width - 2f * rowInset).coerceAtLeast(0f), 1f),
            ShapeStyle(rowSeparator))
    }

    private fun drawGroupReset(g: Group, heading: LayoutBounds, clip: LayoutBounds): Float {
        if (g.id == "lyric_style" || (g.disclosureCard && g.sectionKey(-1) !in expandedGroups) || groupModifiedCount(g) == 0) return 0f
        val label = I18n.text("Reset")
        val width = ui.width(label, 10f, Theme.FONT_MEDIUM) + 12f
        val rightInset = if (g.disclosureCard) 26f else 0f
        val b = LayoutBounds(heading.right - width - rightInset, heading.y, width, heading.height)
        val hit = b.intersect(clip)
        val hovered = ui.hover(hit)
        if (hovered) ui.card(b, Theme.CARD_HOVER, 5f)
        ui.text(label, b.x + 6f, b.y + (b.height - 10f) / 2f, 10f,
            if (hovered) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_MEDIUM)
        ui.hits += hit to { resetGroup(g) }
        return width + 4f
    }

    private fun drawDisclosure(b: LayoutBounds, title: String, key: Pair<String, String>, clip: LayoutBounds, reserved: Float = 0f) {
        val open = key in expandedGroups
        val hit = b.intersect(clip)
        if (hit.height > 0f && ui.hover(hit)) ui.card(b, Color(1f, 1f, 1f, 0.04f), 8f)
        val cy = b.y + b.height / 2f
        ui.text(ui.trim(I18n.text(title), (b.width - 36f - reserved).coerceAtLeast(0f), 12f, Theme.FONT_MEDIUM),
            b.x + rowInset, cy - 6f, 12f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
        Theme.drawChevron(ui.ctx, b.right - 16f, cy, 8f, if (open) 90f else 0f, Theme.TEXT_SECONDARY)
        if (hit.height <= 0f) return
        ui.hits += hit to {
            if (!expandedGroups.add(key)) {
                expandedGroups.remove(key)
                commitEdit()
                closeFontListNow()
                closeChoiceMenuNow()
                closePicker()
                stopDrag()
            }
            Unit
        }
    }

    private fun preferredControlWidth(r: Row, width: Float): Float = when (r.ctl) {
        Ctl.TOGGLE -> ui.switchWidth
        Ctl.SLIDER -> if (debugMode) 108f else 126f
        Ctl.KEY -> (width * 0.4f).coerceIn(116f, 220f)
        Ctl.LANGUAGE -> 132f
        Ctl.COLOR -> 86f
        Ctl.FONT -> if (debugMode) 110f else 138f
        Ctl.CHOICE -> {
            val labels = choiceLabels.getValue(r.key)
            if (labels.size <= 3) (width * 0.50f).coerceIn(108f, 220f) else 128f
        }
        Ctl.CACHE -> (width * 0.76f).coerceAtMost(285f)
        Ctl.BILIBILI -> (width * 0.44f).coerceIn(100f, 220f)
        Ctl.PRESET -> 128f
        Ctl.LYRIC_STYLE_PICKER, Ctl.LYRIC_MODE_TABS, Ctl.ISLAND_LAYOUT_PICKER -> width
    }

    private fun lockedReason(r: Row): String? = when {
        r.key == "inactiveVolume" && module.inactiveAutoPause.get() ->
            "Auto-pause is on; turn it off to adjust paused/background volume instead"
        (r.key == "facePlayer" || r.key == "keepAway") && module.lyrics()?.staysOnScreen() == true ->
            "Required while Stay on screen is enabled"
        else -> null
    }

    private fun rowHeight(r: Row): Float = when (r.ctl) {
        Ctl.LYRIC_STYLE_PICKER -> {
            val total = LyricsModule.LyricMode.entries.size + 1
            val cols = if (total <= 5) total else minOf(4, (total + 1) / 2)
            val rows = (total + cols - 1) / cols
            val tileH = if (debugMode) 42f else 66f
            val gap = if (debugMode) 3f else 6f
            val inset = if (debugMode) 3f else 7f
            rows * tileH + (rows - 1) * gap + 2f * inset
        }
        Ctl.LYRIC_MODE_TABS -> if (debugMode) 26f else 30f
        Ctl.ISLAND_LAYOUT_PICKER -> 54f
        else -> rowH
    }

    private fun drawRow(b: LayoutBounds, r: Row, clip: LayoutBounds, allowRowReset: Boolean) {
        if (r.ctl == Ctl.LYRIC_STYLE_PICKER || r.ctl == Ctl.ISLAND_LAYOUT_PICKER) {
            drawVisualPicker(b, r, clip)
            return
        }
        if (r.ctl == Ctl.LYRIC_MODE_TABS) {
            drawLyricModeTabs(b, r.value as LyricsModule, clip)
            return
        }
        val inner = LayoutBounds(b.x + rowInset, b.y, (b.width - rowInset * 2f).coerceAtLeast(0f), b.height)
        if (inner.width <= 0f) return
        val maxControlWidth = inner.width - minOf(62f, inner.width * 0.27f)
        val ctlW = preferredControlWidth(r, inner.width).coerceAtMost(maxControlWidth)
        val cy = b.y + b.height / 2f
        val cx = inner.right - ctlW
        val reason = lockedReason(r)
        val rowHit = b.intersect(clip)
        val showReset = allowRowReset && isModified(r) && ui.hover(rowHit) && cx - inner.x >= 42f
        val resetTarget = if (showReset) 1f else 0f
        val resetAlpha = if (allowRowReset) resetFade.getOrPut(r) { Spring(220f, 26f, resetTarget) }
            .tick(resetTarget).coerceIn(0f, 1f) else 0f
        val textX = inner.x + 22f * resetAlpha
        val material = r.key == "islandBackground" || r.key == "requestHudBackground"
        val showSwatch = material && cx - textX >= 92f
        val labelEnd = minOf(cx - 8f - (if (showSwatch) 36f else 0f), b.right - 8f)
        val lane = LayoutBounds(textX, b.y, (labelEnd - textX).coerceAtLeast(0f), b.height).intersect(clip)
        val textW = (labelEnd - textX - (if (reason == null) 0f else 16f)).coerceAtLeast(0f)
        val label = ui.trim(I18n.text(r.label), textW, 12f, Theme.FONT_MEDIUM)
        val labelWidth = ui.width(label, 12f, Theme.FONT_MEDIUM)
        ui.text(label, textX, cy - 6f, 12f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
        if (reason != null && labelEnd - textX >= 16f) {
            PlayerIcons.draw(ui.ctx, SettingsIcons.lock, textX + labelWidth + 9f, cy, 11f, Theme.TEXT_SECONDARY)
        }
        if (resetAlpha > 0.02f) {
            val reset = LayoutBounds(inner.x, cy - 9f, 18f, 18f)
            val hit = reset.intersect(clip)
            val hot = showReset && ui.hover(hit)
            ui.shifted(0f, 0f, resetAlpha) {
                if (hot) ui.card(reset, Theme.CARD_HOVER, 5f)
                PlayerIcons.draw(ui.ctx, rowResetIcon, reset.x + 9f, cy, 11f,
                    if (hot) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY)
            }
            if (showReset) ui.hits += hit to { resetSingleRow(r) }
        }
        if (lane.width > 0f && ui.hover(lane) && !(showReset && ui.mx < inner.x + 18f)) {
            val hint = reason?.let(I18n::text) ?: when (r.key) {
                "sidePosition" -> I18n.text("Hold the HUD Mouse key (default Left Alt) to hover, scroll, and click any lyric line to seek")
                "requestHudLocked", "islandLocked", "keyBilibiliRequests" -> {
                    val key = DangoClient.platform.playerKeyDisplayName(PlayerAction.BILIBILI_REQUESTS)
                    val message = I18n.text("Hold HUD mouse key to drag when unlocked")
                    if (key.isNullOrBlank()) message else "$message ($key)"
                }
                "bilibiliRequests" -> I18n.text("Hold the HUD Mouse key (default Left Alt) to reorder queue, play early, or remove tracks")
                else -> if (r.ctl == Ctl.KEY) I18n.text("Click, then press a key · Backspace clears") else null
            }
            val text = listOfNotNull(hint, r.desc.takeIf { it.isNotBlank() }?.let(I18n::text)).joinToString("\n")
            if (text.isNotEmpty()) hoveredLabel = HoveredLabel(r, b, lane, text)
        }
        when (r.ctl) {
            Ctl.TOGGLE -> {
                val box = LayoutBounds(cx, cy - 10f, ui.switchWidth, 20f)
                when (val v = r.value) {
                    is Module -> ui.toggleSwitch(box, v.enabled, clip, key = v, accent = accent) { v.enabled = !v.enabled }
                    is BooleanValue -> ui.toggleSwitch(box, reason != null || v.get(), clip,
                        key = v, enabled = reason == null, accent = accent) { v.toggle() }
                }
            }
            Ctl.SLIDER -> drawSlider(inner, r, clip, cx, cy, enabled = reason == null)
            Ctl.CACHE -> drawCacheUsage(LayoutBounds(cx, cy - 12f, ctlW, 24f), clip)
            Ctl.BILIBILI -> drawBilibiliButton(r.value as BilibiliAction, LayoutBounds(cx, cy - 12f, ctlW, 24f), clip)
            Ctl.PRESET -> drawPresets(r, LayoutBounds(cx, cy - 12f, ctlW, 24f), clip)
            Ctl.KEY -> drawKeyButton(r.value as IntValue, clip, cx, cy, (ctlW - 58f).coerceAtLeast(0f))
            Ctl.COLOR -> {
                // 颜色块 + 十六进制值，点一下弹出取色器
                val v = r.value as ColorValue
                val open = picker === v
                val box = LayoutBounds(cx, cy - 13f, ctlW, 26f)
                if (open || ui.hover(box)) ui.card(box, Theme.CARD_HOVER, 7f)
                ui.ctx.drawShape(LayoutBounds(cx + 5f, cy - 9f, 18f, 18f), ShapeStyle(rgb(v.value), 6f, 1f, Color(1f, 1f, 1f, 0.35f)))
                ui.text(v.hex(), cx + 26f, cy - 11f * 0.39f - 0.5f, 11f, if (open) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
                if (open) pickerAnchor = b
                val hit = box.intersect(clip)
                pickerHits += hit
                ui.hits += hit to { if (picker === v) closePicker() else openPicker(v) }
            }
            Ctl.FONT -> drawFontPicker(r.value as FontChoice, clip, cx, cy, ctlW)
            Ctl.CHOICE -> {
                val v = r.value as IntValue
                val labels = choiceLabels.getValue(r.key)
                if (showSwatch) {
                    val background = HudBackground.entries[(v.value - v.minRange).coerceIn(0, HudBackground.entries.lastIndex)]
                    val swatch = LayoutBounds(cx - 38f, cy - 8f, 30f, 16f)
                    islandPreviewBackdrop.draw(swatch, Theme.GLASS_WINDOW.copy(radius = 4f), background,
                        dangomusicce.music.PlaybackView.snapshot().track)
                    ui.ctx.drawShape(swatch, ShapeStyle(radius = 4f, borderWidth = 1f, borderColor = Theme.TEXT_TERTIARY))
                }
                if (labels.size <= 3) {
                    drawSegmentedChoice(v, labels, clip, cx, cy, ctlW)
                } else {
                    drawChoiceDropdown(r, v, labels, clip, cx, cy, ctlW)
                }
            }
            Ctl.LANGUAGE -> {
                // 选中块用弹簧滑到另一个语言上
                val v = r.value as IntValue
                val sel = langPill.getOrPut(v) { Spring(320f, 24f, v.value.coerceAtLeast(0).toFloat()) }.tick(v.value.coerceAtLeast(0).toFloat())
                val step = (ctlW + 4f) / 2f
                listOf("English", "中文").forEachIndexed { i, _ ->
                    val button = LayoutBounds(cx + i * step, cy - 12f, step - 4f, 24f)
                    ui.card(button, if (ui.hover(button) && v.value != i) Theme.CARD_HOVER else Theme.CARD, 7f)
                }
                if (v.value >= 0) ui.card(LayoutBounds(cx + sel * step, cy - 12f, step - 4f, 24f), accent, 7f)
                listOf("English", "中文").forEachIndexed { i, label ->
                    val button = LayoutBounds(cx + i * step, cy - 12f, step - 4f, 24f)
                    ui.text(label, button.x + (button.width - ui.width(label, 11f, Theme.FONT_MEDIUM)) / 2f,
                        cy - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
                    ui.hits += button.intersect(clip) to {
                        v.setValue(i)
                        module.applyLanguage()
                    }
                }
            }
            Ctl.LYRIC_STYLE_PICKER, Ctl.LYRIC_MODE_TABS, Ctl.ISLAND_LAYOUT_PICKER -> Unit
        }
    }

    private fun lerpColor(a: Color, b: Color, t: Float): Color {
        val k = t.coerceIn(0f, 1f)
        return Color(
            a.r + (b.r - a.r) * k,
            a.g + (b.g - a.g) * k,
            a.b + (b.b - a.b) * k,
            a.a + (b.a - a.a) * k,
        )
    }

    private fun drawLyricModeTabs(b: LayoutBounds, lm: LyricsModule, clip: LayoutBounds) {
        val liveActive = LyricsModule.LyricMode.entries.filter { lm.isModeEnabled(it) }
        if (liveActive.size >= 2) lastModeTabsList = liveActive
        val displayList = if (liveActive.size >= 2) liveActive else lastModeTabsList
        if (displayList.size < 2 || b.height <= 1f) return
        val selected = currentLyricConfigMode(lm)?.takeIf { it in displayList } ?: displayList.first()
        val radius = if (debugMode) 7f else 9f
        ui.ctx.drawShape(b, ShapeStyle(Color(0f, 0f, 0f, 0.24f), radius, 1f, Color(1f, 1f, 1f, 0.06f)))
        val pad = 3f
        val gap = 3f
        val tabW = ((b.width - pad * 2f - gap * (displayList.size - 1)) / displayList.size).coerceAtLeast(1f)
        val tabH = (b.height - pad * 2f).coerceAtLeast(1f)
        val selectedIndex = displayList.indexOf(selected).coerceAtLeast(0)
        val targetX = b.x + pad + selectedIndex * (tabW + gap)
        if (!lyricTabPillReady) {
            lyricTabPillX.x = targetX
            lyricTabPillX.v = 0f
            lyricTabPillW.x = tabW
            lyricTabPillW.v = 0f
            lyricTabPillReady = true
        }
        val pillX = lyricTabPillX.tick(targetX)
        val pillW = lyricTabPillW.tick(tabW).coerceAtLeast(1f)
        val pillRadius = if (debugMode) 5f else 6f
        ui.ctx.drawShape(LayoutBounds(pillX, b.y + pad, pillW, tabH), ShapeStyle(Color(1f, 1f, 1f, 0.13f), pillRadius))

        val fontSize = if (debugMode) 10.5f else 11.5f
        displayList.forEachIndexed { index, mode ->
            val tab = LayoutBounds(b.x + pad + index * (tabW + gap), b.y + pad, tabW, tabH)
            val hit = tab.intersect(clip)
            val active = mode == selected
            if (!active && hit.height > 0f && ui.hover(hit)) {
                ui.ctx.drawShape(tab, ShapeStyle(Color(1f, 1f, 1f, 0.05f), pillRadius))
            }
            val rawLabel = if (debugMode) mode.compactLabel else mode.settingsTabLabel
            val translated = I18n.text(rawLabel)
            val font = if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM
            val maxTextW = (tab.width - 18f).coerceAtLeast(0f)
            val fitSize = (fontSize * maxTextW / ui.width(translated, fontSize, font).coerceAtLeast(1f))
                .coerceIn(if (debugMode) 8.5f else 9.5f, fontSize)
            val label = ui.trim(translated, maxTextW, fitSize, font)
            val textW = ui.width(label, fitSize, font)
            val dotSize = 4.5f
            val groupW = dotSize + 5f + textW
            val startX = tab.x + (tab.width - groupW) / 2f
            val cy = tab.y + tab.height / 2f
            ui.ctx.drawShape(LayoutBounds(startX, cy - dotSize / 2f, dotSize, dotSize), ShapeStyle(accent, dotSize / 2f))
            ui.text(label, startX + dotSize + 5f, cy - fitSize * 0.39f - 0.5f, fitSize,
                if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, font)
            if (liveActive.size >= 2 && hit.height > 0f && hit.width > 0f) {
                ui.hits += hit to { selectedLyricConfigMode = mode }
            }
        }
    }

    private fun drawVisualPicker(b: LayoutBounds, row: Row, clip: LayoutBounds) {
        val lyric = row.ctl == Ctl.LYRIC_STYLE_PICKER
        if (lyric) {
            val lm = DangoMusic.instance.moduleManager.get(LyricsModule::class.java)
            val compact = debugMode
            val modes = LyricsModule.LyricMode.entries
            val activeModes = lm.activeModes()
            val total = modes.size + 1
            val cols = if (total <= 5) total else minOf(4, (total + 1) / 2)
            val rows = (total + cols - 1) / cols
            val gap = if (compact) 3f else 6f
            val inset = if (compact) 3f else 7f
            val tileW = (b.width - 2f * inset - gap * (cols - 1)) / cols
            val tileH = (b.height - 2f * inset - gap * (rows - 1)) / rows
            if (tileW <= 0f || tileH <= 0f) return
            for (i in 0 until total) {
                val col = i % cols
                val rowIndex = i / cols
                val tile = LayoutBounds(b.x + inset + col * (tileW + gap), b.y + inset + rowIndex * (tileH + gap), tileW, tileH)
                val hit = tile.intersect(clip)
                val mode = modes.getOrNull(i)
                val active = if (mode != null) mode in activeModes else activeModes.isEmpty()
                val anim = lyricTileSpring.getOrPut(i) { Spring(320f, 26f, if (active) 1f else 0f) }
                    .tick(if (active) 1f else 0f).coerceIn(0f, 1f)
                val baseFill = Color(1f, 1f, 1f, if (ui.hover(hit)) 0.08f else 0.035f)
                val fill = lerpColor(baseFill, accent.copy(a = 0.12f), anim)
                val borderColor = lerpColor(Color(1f, 1f, 1f, 0.08f), accent, anim)
                val borderW = 1f + 0.5f * anim
                ui.ctx.drawShape(tile, ShapeStyle(fill, 7f, borderW, borderColor))
                val icon = if (mode != null) lyricModeIcon(mode) else SettingsIcons.hidden
                val center = tile.x + tile.width / 2f
                val iconY = tile.y + (tile.height - (if (compact) 11f else 13f)) / 2f
                val iconSize = (if (compact) 22f else 40f).coerceAtMost(tileW - 4f)
                if (iconSize > 0f) {
                    PlayerIcons.draw(ui.ctx, icon.base, center, iconY, iconSize, Color(1f, 1f, 1f, 0.45f))
                    PlayerIcons.draw(ui.ctx, icon.ink, center, iconY, iconSize,
                        lerpColor(Theme.TEXT_PRIMARY, Color(0.68f, 0.83f, 1f, 1f), anim))
                }
                if (mode != null) {
                    val badgeSize = if (compact) 11f else 14f
                    val badgePad = if (compact) 3.5f else 6f
                    val badge = LayoutBounds(tile.right - badgePad - badgeSize, tile.y + badgePad, badgeSize, badgeSize)
                    ui.ctx.drawShape(badge, ShapeStyle(Color(1f, 1f, 1f, 0.03f), badgeSize / 2f, 1f, Color(1f, 1f, 1f, 0.24f)))
                    if (anim > 0.02f) {
                        val popSize = badgeSize * (0.55f + 0.45f * anim)
                        val bx = badge.x + (badgeSize - popSize) / 2f
                        val by = badge.y + (badgeSize - popSize) / 2f
                        ui.ctx.drawShape(LayoutBounds(bx, by, popSize, popSize),
                            ShapeStyle(accent.copy(a = anim), popSize / 2f))
                        PlayerIcons.draw(ui.ctx, PlayerIcons.check, badge.x + badgeSize / 2f, badge.y + badgeSize / 2f,
                            popSize * 0.72f, Color(1f, 1f, 1f, anim))
                    }
                }
                val rawLabel = when {
                    mode == null -> "Hidden"
                    compact -> mode.compactLabel
                    else -> mode.label
                }
                val translated = I18n.text(rawLabel)
                val font = if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM
                val size = if (compact) 9f else 11f
                val minSize = if (compact) 7f else 8f
                val fit = (size * (tileW - 5f) / ui.width(translated, size, font).coerceAtLeast(1f)).coerceIn(minSize, size)
                val label = ui.trim(translated, (tileW - 5f).coerceAtLeast(0f), fit, font)
                ui.text(label, center - ui.width(label, fit, font) / 2f, tile.bottom - (if (compact) 13f else 16f), fit,
                    lerpColor(Theme.TEXT_SECONDARY, Theme.TEXT_PRIMARY, anim), font)
                if (hit.height > 0f && hit.width > 0f) ui.hits += hit to {
                    if (mode != null) {
                        val enabledNow = lm.toggleMode(mode)
                        if (enabledNow) selectedLyricConfigMode = mode
                    } else {
                        lm.clearModes()
                    }
                    lastAppliedPreset = null
                }
            }
            return
        }

        val v = row.value as IntValue
        val labels = choiceLabels.getValue(row.key)
        val icons = listOf(SettingsIcons.islandCard, SettingsIcons.islandMini, SettingsIcons.islandSlim, SettingsIcons.islandLyric)
        val gap = 6f
        val inset = 3f
        val tileW = (b.width - 2f * inset - gap * (icons.size - 1)) / icons.size
        if (tileW <= 0f) return
        icons.indices.forEach { value ->
            val tile = LayoutBounds(b.x + inset + value * (tileW + gap), b.y + inset, tileW, b.height - 2f * inset)
            val hit = tile.intersect(clip)
            val active = v.value == value
            val fill = if (active) accent.copy(a = 0.12f) else Color(1f, 1f, 1f, if (ui.hover(hit)) 0.08f else 0.035f)
            ui.ctx.drawShape(tile, ShapeStyle(fill, 7f, if (active) 1.5f else 1f,
                if (active) accent else Color(1f, 1f, 1f, 0.08f)))
            val icon = icons[value]
            val center = tile.x + tile.width / 2f
            val iconY = tile.y + (tile.height - 13f) / 2f
            val iconSize = 32f.coerceAtMost(tileW - 4f)
            if (iconSize > 0f) {
                PlayerIcons.draw(ui.ctx, icon.base, center, iconY, iconSize, Color(1f, 1f, 1f, 0.45f))
                PlayerIcons.draw(ui.ctx, icon.ink, center, iconY, iconSize,
                    if (active) Color(0.68f, 0.83f, 1f, 1f) else Theme.TEXT_PRIMARY)
            }
            val font = if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM
            val translated = I18n.text(labels[value])
            val size = 11f
            val minSize = 8f
            val fit = (size * (tileW - 5f) / ui.width(translated, size, font).coerceAtLeast(1f)).coerceIn(minSize, size)
            val label = ui.trim(translated, (tileW - 5f).coerceAtLeast(0f), fit, font)
            ui.text(label, center - ui.width(label, fit, font) / 2f, tile.bottom - 17f, fit,
                if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, font)
            if (hit.height > 0f && hit.width > 0f) ui.hits += hit to { v.setValue(value) }
        }
    }

    private class HoveredLabel(val row: Row, val bounds: LayoutBounds, val lane: LayoutBounds, val text: String)
    private var hoveredLabel: HoveredLabel? = null
    private var previousLabel: HoveredLabel? = null
    private var tooltipSince = 0L
    private var tooltipDelay = 300_000_000L
    private var tooltipVisible = false
    private val resetFade = HashMap<Row, Spring>()

    private fun dismissTooltip() {
        hoveredLabel = null
        previousLabel = null
        tooltipVisible = false
    }

    private fun drawTooltip(view: LayoutBounds) {
        val hover = hoveredLabel
        if (hover == null || overflowOpen || picker != null || fontChoice != null || choiceRow != null || searchFocused ||
            dragValue != null || pickerDrag != 0 || DangoClient.platform.isMouseDown(0) || DangoClient.platform.isMouseDown(1)) {
            dismissTooltip()
            return
        }
        val now = System.nanoTime()
        val previous = previousLabel
        if (previous?.row !== hover.row) {
            val adjacent = previous != null && previous.bounds.x == hover.bounds.x &&
                (kotlin.math.abs(previous.bounds.bottom - hover.bounds.y) < 1f ||
                    kotlin.math.abs(hover.bounds.bottom - previous.bounds.y) < 1f)
            tooltipSince = now
            tooltipDelay = if (tooltipVisible && adjacent) 100_000_000L else 300_000_000L
        }
        previousLabel = hover
        tooltipVisible = now - tooltipSince >= tooltipDelay
        if (!tooltipVisible) return

        val size = 11f
        val maxWidth = 245f
        val debugRight = view.right + 16f
        val debugLeft = view.x - 16f
        val spaceRight = ui.lw - 6f - debugRight
        val spaceLeft = debugLeft - 6f
        val available = if (debugMode) maxOf(spaceLeft, spaceRight) else view.width
        val width = minOf(maxWidth, available)
        if (width < 36f) return
        val lines = wrapTooltip(hover.text, width - 20f, size)
        if (lines.isEmpty()) return
        val w = lines.maxOf { ui.width(it, size) } + 20f
        val lineH = 14f
        val h = 14f + lines.size * lineH
        val x = if (debugMode) {
            if (w <= spaceRight) debugRight else debugLeft - w
        } else hover.lane.x.coerceAtMost(view.right - w)
        val y = if (debugMode) hover.bounds.y.coerceIn(6f, (ui.lh - h - 6f).coerceAtLeast(6f)) else {
            val below = hover.bounds.bottom + 6f
            if (below + h > view.bottom) (hover.bounds.y - h - 6f).coerceAtLeast(view.y) else below
        }
        ui.mt.flush(ui.scale)
        val b = LayoutBounds(x, y, w, h)
        ui.ctx.drawShape(b, ShapeStyle(Color(0.07f, 0.09f, 0.12f, 0.95f), 8f, 1f, Color(1f, 1f, 1f, 0.13f)))
        lines.forEachIndexed { i, line -> ui.text(line, x + 10f, y + 7f + i * lineH, size, Theme.TEXT_PRIMARY) }
        ui.mt.flush(ui.scale)
    }

    private fun wrapTooltip(text: String, width: Float, size: Float): List<String> = buildList {
        for (paragraph in text.lines()) {
            var remaining = paragraph.trim()
            while (remaining.isNotEmpty()) {
                var end = Character.charCount(remaining.codePointAt(0))
                while (end < remaining.length) {
                    val next = end + Character.charCount(remaining.codePointAt(end))
                    if (ui.width(remaining.substring(0, next), size) > width) break
                    end = next
                }
                if (end < remaining.length) {
                    val space = remaining.lastIndexOf(' ', end)
                    if (space > 0) end = space
                }
                add(remaining.substring(0, end))
                remaining = remaining.substring(end).trimStart()
            }
        }
    }

    /** 分段控制器（2-3 项）：所有选项平铺可见 */
    private fun drawSegmentedChoice(v: IntValue, labels: List<String>, clip: LayoutBounds, cx: Float, cy: Float, width: Float) {
        val bar = LayoutBounds(cx, cy - 12f, width, 24f)
        ui.card(bar, Theme.CARD, 7f)
        val n = labels.size.coerceAtLeast(1)
        val idx = (v.value - v.minRange).coerceIn(0, n - 1)
        val segW = (bar.width - 4f) / n
        val pos = choicePill.getOrPut(v) { Spring(340f, 26f, idx.toFloat()) }.tick(idx.toFloat()).coerceIn(0f, (n - 1).toFloat())
        ui.card(LayoutBounds(bar.x + 2f + pos * segW, bar.y + 2f, segW, bar.height - 4f), accent, 5.5f)
        labels.forEachIndexed { i, raw ->
            val seg = LayoutBounds(bar.x + 2f + i * segW, bar.y + 2f, segW, bar.height - 4f)
            val active = i == idx
            if (!active && ui.hover(seg)) ui.card(seg, Theme.CARD_HOVER, 5.5f)
            val label = ui.trim(I18n.text(raw), seg.width - 8f, 10.5f, if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
            ui.text(label, seg.x + (seg.width - ui.width(label, 10.5f, if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)) / 2f,
                cy - 10.5f * 0.39f - 0.5f, 10.5f,
                if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY,
                if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
            ui.hits += seg.intersect(clip) to { v.setValue(v.minRange + i) }
        }
    }

    private fun drawPresets(r: Row, b: LayoutBounds, clip: LayoutBounds) {
        val open = choiceRow === r && choiceOpen
        ui.card(b, if (open || ui.hover(b)) Theme.CARD_HOVER else Theme.CARD, 7f)
        val current = I18n.text(lastAppliedPreset?.label ?: "Select preset")
        val shown = ui.trim(current, b.width - 28f, 11f, Theme.FONT_MEDIUM)
        val cy = b.y + b.height / 2f
        ui.text(shown, b.x + 9f, cy - 11f * 0.39f - 0.5f, 11f,
            if (lastAppliedPreset != null) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_MEDIUM)
        PlayerIcons.draw(ui.ctx, if (open) PlayerIcons.chevronUp else PlayerIcons.chevronDown, b.right - 12f, cy, 12f, Theme.TEXT_SECONDARY)
        if (choiceRow === r && cy in clip.y..clip.bottom) {
            choiceAnchor = b
            choiceAnchorSeen = true
        }
        val hit = b.intersect(clip)
        choiceHits += hit
        ui.hits += hit to {
            if (choiceRow === r && choiceOpen) {
                choiceOpen = false
            } else {
                commitEdit()
                closePicker()
                closeFontListNow()
                bindingKey = null
                if (choiceRow !== r) {
                    choiceMotion.snap(false)
                    choiceLastNanos = 0L
                }
                val presets = LyricPreset.values()
                choiceRow = r
                choiceOptions = presets.map { it.label }
                choiceSelectedIndex = { lastAppliedPreset?.ordinal ?: -1 }
                choiceOnSelect = { idx -> applyLyricPreset(presets[idx]) }
                choiceOpen = true
                choiceAnchor = b
                choiceScroll = 0f
            }
        }
    }

    private fun applyLyricPreset(preset: LyricPreset) {
        val lm = DangoMusic.instance.moduleManager.get(LyricsModule::class.java)
        val f = fieldsOf(lm)
        fun setBool(name: String, value: Boolean) { (f[name]?.second as? BooleanValue)?.set(value) }
        when (preset) {
            LyricPreset.WALL_PAINTED -> {
                lm.setActiveModes(setOf(LyricsModule.LyricMode.WALL))
                selectedLyricConfigMode = LyricsModule.LyricMode.WALL
                lm.wallLook.setValue(0)
                lm.wallScale.setValue(0f)
                lm.wallLines.setValue(4)
                lm.wallMaxDistance.setValue(36)
                lm.wallFallback.setValue(0)
                lm.wallWordPop.set(true)
                setBool("translation", true)
            }
            LyricPreset.GRAVITY_RAIN -> {
                lm.setActiveModes(setOf(LyricsModule.LyricMode.GRAVITY_RAIN))
                selectedLyricConfigMode = LyricsModule.LyricMode.GRAVITY_RAIN
                lm.rainScale.setValue(0f)
                lm.rainLines.setValue(1)
                lm.rainDistance.setValue(16f)
                lm.rainDropHeight.setValue(16f)
                lm.rainSpread.setValue(36f)
                lm.rainLook.setValue(1)
                lm.rainSplitColumns.set(false)
                lm.rainLatinMode.setValue(0)
                lm.rainRipple.set(true)
                lm.rainRippleScale.setValue(0.45f)
                setBool("translation", true)
            }
            LyricPreset.MINIMAL -> {
                lm.setActiveModes(setOf(LyricsModule.LyricMode.COCKPIT))
                selectedLyricConfigMode = LyricsModule.LyricMode.COCKPIT
                lm.sideGlow.set(false)
                lm.sideGlass.set(false)
                setBool("translation", true)
            }
            LyricPreset.WORLD_GLOW -> {
                lm.setActiveModes(setOf(LyricsModule.LyricMode.WORLD))
                selectedLyricConfigMode = LyricsModule.LyricMode.WORLD
                setBool("stayOnScreen", true)
                setBool("glow", true)
                setBool("translation", true)
            }
            LyricPreset.COCKPIT_GLASS -> {
                lm.setActiveModes(setOf(LyricsModule.LyricMode.COCKPIT))
                selectedLyricConfigMode = LyricsModule.LyricMode.COCKPIT
                lm.sideGlass.set(true)
                lm.sideGlow.set(true)
                setBool("translation", true)
            }
            LyricPreset.HIDDEN -> {
                lm.clearModes()
            }
        }
        lastAppliedPreset = preset
        presetAppliedNotice = TimedNotice(I18n.text("Preset applied"))
    }

    // ---------------------------------------------------------------- 多选下拉菜单（4 项及以上 / 预设）

    private var choiceRow: Row? = null
    private var choiceOptions: List<String> = emptyList()
    private var choiceSelectedIndex: (() -> Int)? = null
    private var choiceOnSelect: ((Int) -> Unit)? = null
    private var choiceAnchor = LayoutBounds()
    private var choicePanel = LayoutBounds()
    private var choiceScroll = 0f
    private var choiceMaxScroll = 0f
    private var choiceAnchorSeen = false
    private val choiceHits = mutableListOf<LayoutBounds>()
    private var choiceOpen = false
    private val choiceMotion = PopupMotion()
    private var choiceLastNanos = 0L

    val dropdownOpen: Boolean get() = overflowOpen || (fontOpen && fontPanel.contains(ui.mx, ui.my)) || (choiceOpen && choicePanel.contains(ui.mx, ui.my))

    private fun closeChoiceMenuNow() {
        choiceRow = null
        choiceOptions = emptyList()
        choiceSelectedIndex = null
        choiceOnSelect = null
        choiceOpen = false
        choiceMotion.snap(false)
        choiceLastNanos = 0L
    }

    private fun drawChoiceDropdown(r: Row, v: IntValue, labels: List<String>, clip: LayoutBounds, cx: Float, cy: Float, width: Float) {
        val box = LayoutBounds(cx, cy - 12f, width, 24f)
        val open = choiceRow === r && choiceOpen
        ui.card(box, if (open || ui.hover(box)) Theme.CARD_HOVER else Theme.CARD, 7f)
        val current = I18n.text(labels[(v.value - v.minRange).coerceIn(0, labels.size - 1)])
        val shown = ui.trim(current, box.width - 28f, 11f, Theme.FONT_MEDIUM)
        ui.text(shown, box.x + 9f, cy - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
        PlayerIcons.draw(ui.ctx, if (open) PlayerIcons.chevronUp else PlayerIcons.chevronDown, box.right - 12f, cy, 12f, Theme.TEXT_SECONDARY)
        if (choiceRow === r && box.y + box.height / 2f in clip.y..clip.bottom) {
            choiceAnchor = box
            choiceAnchorSeen = true
        }
        val hit = box.intersect(clip)
        choiceHits += hit
        ui.hits += hit to {
            if (choiceRow === r && choiceOpen) {
                choiceOpen = false
            } else {
                commitEdit()
                closePicker()
                closeFontListNow()
                bindingKey = null
                if (choiceRow !== r) {
                    choiceMotion.snap(false)
                    choiceLastNanos = 0L
                }
                choiceRow = r
                choiceOptions = labels
                choiceSelectedIndex = { v.value - v.minRange }
                choiceOnSelect = { idx -> v.setValue(v.minRange + idx) }
                choiceOpen = true
                choiceAnchor = box
                choiceScroll = 0f
            }
        }
    }

    private fun drawChoiceMenu(view: LayoutBounds) {
        if (choiceRow == null || choiceOptions.isEmpty()) return
        if (!choiceAnchorSeen) {
            closeChoiceMenuNow()
            return
        }
        val now = System.nanoTime()
        if (choiceLastNanos != 0L && now - choiceLastNanos > 1_000_000_000L) {
            closeChoiceMenuNow()
            return
        }
        val dt = if (choiceLastNanos == 0L) 0.016f else ((now - choiceLastNanos) / 1e9f).coerceIn(0f, 0.05f)
        choiceLastNanos = now
        choiceMotion.step(choiceOpen, dt)
        if (!choiceOpen && !choiceMotion.visible) {
            closeChoiceMenuNow()
            return
        }

        val itemH = 28f
        val listH = choiceOptions.size * itemH
        val bottomLimit = view.bottom - ui.bottomInset
        val w = maxOf(choiceAnchor.width, 180f).coerceAtMost(view.width - 16f)
        val h = (listH + 8f).coerceAtMost(260f)
        var top = choiceAnchor.bottom + 6f
        if (top + h > bottomLimit) top = choiceAnchor.y - h - 6f
        top = top.coerceAtMost(bottomLimit - h).coerceAtLeast(view.y)
        val right = choiceAnchor.right.coerceAtMost(view.right - 8f).coerceAtLeast(view.x + w)
        val full = LayoutBounds(right - w, top, w, h)
        val p = choiceMotion.progress.coerceIn(0f, 1f)
        val menu = choiceMotion.bounds(choiceAnchor, full)
        choicePanel = menu
        choiceMaxScroll = max(0f, listH + 8f - h)
        choiceScroll = choiceScroll.coerceIn(0f, choiceMaxScroll)

        val ctx = ui.ctx
        ctx.recaptureBackdrop()
        ctx.pushOpacity(p)
        PopupLook.panel(ctx, menu)
        ctx.popOpacity()
        ui.registerPopup(menu)
        val wasPopup = ui.inPopup
        ui.inPopup = true

        val content = choiceMotion.contentOpacity
        val lift = 8f * (1f - p)
        val interactive = choiceOpen && p > 0.6f
        val selectedIdx = choiceSelectedIndex?.invoke() ?: -1
        val onSelect = choiceOnSelect
        val hits = ArrayList<Hit>()
        ui.beginClip(menu)
        ctx.pushOpacity(content)
        try {
            var y = full.y + 4f - choiceScroll + lift
            choiceOptions.forEachIndexed { index, raw ->
                val itemBounds = LayoutBounds(full.x + 6f, y + 1f, full.width - 12f, itemH - 2f)
                val selected = selectedIdx == index
                val hover = interactive && ui.hover(itemBounds) && menu.contains(ui.mx, ui.my)
                if (selected) ui.card(itemBounds, PopupLook.selected, PopupLook.rowRadius(itemBounds.height))
                else if (hover) ui.card(itemBounds, PopupLook.hover, PopupLook.rowRadius(itemBounds.height))
                val label = ui.trim(I18n.text(raw), itemBounds.width - 36f, 11.5f, if (selected) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
                ui.text(label, itemBounds.x + 12f, itemBounds.y + itemBounds.height / 2f - 11.5f * 0.39f - 0.5f, 11.5f,
                    Theme.TEXT_PRIMARY, if (selected) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
                if (selected) PlayerIcons.draw(ctx, PlayerIcons.check, itemBounds.right - 16f, itemBounds.y + itemBounds.height / 2f, 14f, accent)
                if (interactive) hits += itemBounds.intersect(menu) to {
                    onSelect?.invoke(index)
                    choiceOpen = false
                }
                y += itemH
            }
        } finally {
            ctx.popOpacity()
            ui.endClip()
        }
        ui.inPopup = wasPopup
        if (choiceOpen && p > 0.05f) hits += menu to {}
        for (hh in hits) choiceHits += hh.first
        ui.hits.addAll(0, hits)
    }

    /** 字体这一行的值：字体 id（见 [LyricFonts]）+ 平滑字体开关（只有 3D 歌词有像素字体，驾驶舱是 null） */
    private class FontChoice(val font: TextValue, val smooth: BooleanValue?, val island: Boolean)

    /** 字体弹出列表：哪一行打开的、贴着哪个按钮、列表滚到哪 */
    private var fontChoice: FontChoice? = null
    private var fontAnchor = LayoutBounds()
    private var fontPanel = LayoutBounds()
    private var fontScroll = 0f
    private var fontMaxScroll = 0f
    /** 这一帧画到了打开列表的那一行 */
    private var fontAnchorSeen = false
    private val fontHits = mutableListOf<LayoutBounds>()

    private fun defaultFontName(choice: FontChoice): String = I18n.text(when {
        choice.font === module.requestHudFont -> "Default request HUD font"
        choice.island -> "Default Island font"
        choice.smooth == null -> "Default menu font"
        choice.font === cockpitFont -> "Default bold"
        else -> "Smooth font"
    })

    private fun fontName(choice: FontChoice): String {
        val id = choice.font.value
        return when {
            choice.smooth?.get() == false -> I18n.text("Pixel font")
            id.isEmpty() -> defaultFontName(choice)
            !LyricFonts.exists(id) -> LyricFonts.label(id) + I18n.text(" (missing)")
            else -> LyricFonts.label(id)
        }
    }

    /** 字体：左边小文件夹按钮打开我们的字体文件夹，右边按钮点开字体列表 */
    private fun drawFontPicker(choice: FontChoice, clip: LayoutBounds, cx: Float, cy: Float, width: Float) {
        val box = LayoutBounds(cx + 22f, cy - 12f, (width - 22f).coerceAtLeast(0f), 24f)
        val open = fontChoice === choice && fontOpen
        ui.card(box, if (open || ui.hover(box)) Theme.CARD_HOVER else Theme.CARD, 7f)
        val shown = ui.trim(fontName(choice), box.width - 28f, 11f, Theme.FONT_MEDIUM)
        ui.text(shown, box.x + 9f, cy - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
        PlayerIcons.draw(ui.ctx, if (open) PlayerIcons.chevronUp else PlayerIcons.chevronDown, box.right - 12f, cy, 12f, Theme.TEXT_SECONDARY)
        if (fontChoice === choice && box.y + box.height / 2f in clip.y..clip.bottom) {
            fontAnchor = box
            fontAnchorSeen = true
        }
        val hit = box.intersect(clip)
        fontHits += hit
        ui.hits += hit to {
            if (fontChoice === choice && fontOpen) {
                fontOpen = false
            } else {
                commitEdit()
                closePicker()
                closeChoiceMenuNow()
                bindingKey = null
                if (fontChoice !== choice) {
                    // 换了一行（或者是新打开）：从这个按钮重新展开
                    fontMotion.snap(false)
                    fontLastNanos = 0L
                }
                fontChoice = choice
                fontOpen = true
                fontAnchor = box
                fontScroll = 0f
                scrollToSelected = true
            }
        }
        // 文件夹图标：一个小标签 + 一个圆角方块
        val folder = LayoutBounds(cx, cy - 11f, 18f, 22f)
        val tint = if (ui.hover(folder)) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY
        ui.card(LayoutBounds(folder.x + 2f, cy - 5f, 6f, 3f), tint, 1f)
        ui.card(LayoutBounds(folder.x + 2f, cy - 3f, 14f, 9f), tint, 2f)
        ui.hits += folder.intersect(clip) to {
            // 打不开文件夹（安卓等）：在底部提示栏告诉玩家往哪放
            if (!LyricFonts.openFolder())
                Library.showStatus(I18n.text("Fonts folder: ") + LyricFonts.folder.absolutePath + I18n.text(" (put .ttf / .otf files here)"))
        }
    }

    /** 打开列表时滚到选中的那一项（只滚一次） */
    private var scrollToSelected = false

    /** 一项：分组标题（header）或者一个字体 */
    private class FontItem(val label: String, val pixel: Boolean, val id: String, val header: Boolean)

    /** 列表正在展开 / 展开着；false 时如果 [fontChoice] 还在，就是正在收起 */
    private var fontOpen = false
    /** 弹出动画：和播放栏的菜单同一套（从按钮展开 / 收回，收起时一起淡出） */
    private val fontMotion = PopupMotion()
    private var fontLastNanos = 0L

    /** 马上收起（切标签、恢复默认时），不播动画 */
    private fun closeFontListNow() {
        fontChoice = null
        fontOpen = false
        fontMotion.snap(false)
        fontLastNanos = 0L
    }

    /**
     * 字体列表：从下拉按钮里展开的弹出菜单，外观和播放栏的菜单一样（经典风格浅色玻璃，连续圆角风格跟随那边的设计，见 PopupLook）。
     * 顶上是标题和刷新按钮；像素字体 / 默认，然后按“字体文件夹 / 其它模组 / 系统字体”分组；滚轮滚动，点一项选中
     */
    private fun drawFontList(view: LayoutBounds) {
        val choice = fontChoice ?: return
        // 打开它的那一行滚出视野 / 切走了：直接收起
        if (!fontAnchorSeen) {
            closeFontListNow()
            return
        }
        val now = System.nanoTime()
        // 好一阵子没画（离开了设置页）：回来时不带着旧状态冒出来
        if (fontLastNanos != 0L && now - fontLastNanos > 1_000_000_000L) {
            closeFontListNow()
            return
        }
        val dt = if (fontLastNanos == 0L) 0.016f else ((now - fontLastNanos) / 1e9f).coerceIn(0f, 0.05f)
        fontLastNanos = now
        fontMotion.step(fontOpen, dt)
        if (!fontOpen && !fontMotion.visible) {
            closeFontListNow()
            return
        }

        val items = ArrayList<FontItem>()
        if (choice.smooth != null) items += FontItem(I18n.text("Pixel font"), true, "", false)
        items += FontItem(defaultFontName(choice), false, "", false)
        val entries = LyricFonts.entries()
        for ((kind, title) in listOf(
            LyricFonts.Kind.OWN to "Fonts folder",
            LyricFonts.Kind.MOD to "Other mods",
            LyricFonts.Kind.SYSTEM to "System fonts",
        )) {
            val group = entries.filter { it.kind == kind }
            if (group.isEmpty()) continue
            items += FontItem(I18n.text(title), false, "", true)
            for (e in group) items += FontItem(if (kind == LyricFonts.Kind.MOD) "${e.label} · ${e.source}" else e.label, false, e.id, false)
        }

        val itemH = 28f
        val headerH = 34f
        val bottomLimit = view.bottom - ui.bottomInset
        val w = (view.width - 16f).coerceIn(1f, 260f)
        val listH = items.sumOf { (if (it.header) 24.0 else itemH.toDouble()) }.toFloat()
        val h = (headerH + listH + 8f).coerceAtMost(360f)
        var top = fontAnchor.bottom + 6f
        if (top + h > bottomLimit) top = fontAnchor.y - h - 6f
        top = top.coerceAtMost(bottomLimit - h).coerceAtLeast(view.y)
        val right = fontAnchor.right.coerceAtMost(view.right - 8f).coerceAtLeast(view.x + w)
        val full = LayoutBounds(right - w, top, w, h)
        val p = fontMotion.progress.coerceIn(0f, 1f)
        val menu = fontMotion.bounds(fontAnchor, full)
        fontPanel = menu
        fontMaxScroll = max(0f, listH + 8f - (h - headerH))

        // 已经排队的文字刚画完，把现在的画面截成玻璃背景：菜单透出的是模糊的设置页，而不是盖着一堆字
        val ctx = ui.ctx
        ctx.recaptureBackdrop()
        ctx.pushOpacity(p)
        PopupLook.panel(ctx, menu)
        ctx.popOpacity()
        // 鼠标在列表上时，下面的设置行不显示悬停；列表里的照常
        ui.registerPopup(menu)
        val wasPopup = ui.inPopup
        ui.inPopup = true

        // 内容跟着菜单展开淡入、往上浮一点；收起时一起淡出
        val content = fontMotion.contentOpacity
        val lift = 10f * (1f - p)
        val interactive = fontOpen && p > 0.6f
        val hits = ArrayList<Hit>()
        ui.beginClip(menu)
        ctx.pushOpacity(content)
        try {
            // 标题 + 刷新按钮
            ui.text(I18n.text("Fonts"), full.x + 16f, full.y + 11f + lift, 11f, Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
            val refresh = LayoutBounds(full.right - 38f, full.y + 6f + lift, 26f, 22f)
            val refreshHover = interactive && ui.hover(refresh)
            if (refreshHover) ui.card(refresh, PopupLook.hover, 7f)
            PlayerIcons.draw(ctx, PlayerIcons.refresh, refresh.x + refresh.width / 2f, refresh.y + refresh.height / 2f, 15f,
                if (refreshHover) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY)
            if (interactive) hits += refresh to {
                // 下一帧重新扫目录可能要一会儿，别被当成“离开了设置页”而收起
                fontLastNanos = 0L
                LyricFonts.refresh()
                Library.showStatus(I18n.text("Font list refreshed"))
            }
            ctx.drawShape(LayoutBounds(full.x + 12f, full.y + headerH - 1f + lift, full.width - 24f, 1f), ShapeStyle(PopupLook.divider, 0.5f))
        } finally {
            ctx.popOpacity()
            ui.endClip()
        }

        val list = LayoutBounds(menu.x, max(menu.y, full.y + headerH), menu.width, max(0f, menu.bottom - (full.y + headerH)))
        if (scrollToSelected) {
            scrollToSelected = false
            var yy = 4f
            for (it in items) {
                if (!it.header && isSelected(choice, it)) {
                    fontScroll = (yy - (h - headerH) / 2f + itemH).coerceIn(0f, fontMaxScroll)
                    break
                }
                yy += if (it.header) 24f else itemH
            }
        }
        fontScroll = fontScroll.coerceIn(0f, fontMaxScroll)
        ui.beginClip(list)
        ctx.pushOpacity(content)
        try {
            var y = full.y + headerH + 4f - fontScroll + lift
            for (item in items) {
                val rowH = if (item.header) 24f else itemH
                if (y + rowH < list.y || y > list.bottom) {
                    y += rowH
                    continue
                }
                if (item.header) {
                    ctx.drawShape(LayoutBounds(full.x + 12f, y + 4f, full.width - 24f, 1f), ShapeStyle(PopupLook.divider, 0.5f))
                    ui.text(item.label, full.x + 16f, y + 9f, 9.5f, Theme.TEXT_TERTIARY, Theme.FONT_SEMIBOLD)
                } else {
                    val row = LayoutBounds(full.x + 6f, y + 1f, full.width - 12f, rowH - 2f)
                    val on = isSelected(choice, item)
                    val hover = interactive && ui.hover(row) && list.contains(ui.mx, ui.my)
                    if (on) ui.card(row, PopupLook.selected, PopupLook.rowRadius(row.height))
                    else if (hover) ui.card(row, PopupLook.hover, PopupLook.rowRadius(row.height))
                    val label = ui.trim(item.label, row.width - 40f, 12f, if (on) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
                    ui.text(label, row.x + 12f, row.y + row.height / 2f - 12f * 0.39f - 0.5f, 12f,
                        Theme.TEXT_PRIMARY, if (on) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
                    if (on) PlayerIcons.draw(ctx, PlayerIcons.check, row.right - 16f, row.y + row.height / 2f, 14f, accent)
                    if (interactive) hits += row.intersect(list) to {
                        if (item.pixel) {
                            choice.smooth?.set(false)
                            choice.font.value = ""
                        } else {
                            choice.smooth?.set(true)
                            choice.font.value = item.id
                        }
                        fontOpen = false
                    }
                }
                y += rowH
            }
            // 滚动条
            if (fontMaxScroll > 0f) {
                val total = listH + 8f
                val th = max(24f, list.height * list.height / total)
                val ty = list.y + (list.height - th) * (fontScroll / fontMaxScroll)
                ctx.drawShape(LayoutBounds(menu.right - 6f, ty, 3f, th), ShapeStyle(Color(1f, 1f, 1f, 0.28f), 1.5f))
            }
        } finally {
            ctx.popOpacity()
            ui.endClip()
        }
        ui.inPopup = wasPopup
        // 菜单里的空白处也算菜单：点了不穿透到下面的设置（菜单盖在上面，点击排在最前面）；展开动画中途也一样
        if (fontOpen && p > 0.05f) hits += menu to {}
        for (hh in hits) fontHits += hh.first
        ui.hits.addAll(0, hits)
    }

    /** 驾驶舱字体那一行的值（列表里“默认”显示成“默认粗体”） */
    private val cockpitFont: TextValue? by lazy {
        try {
            fieldsOf(DangoMusic.instance.moduleManager.get(LyricsModule::class.java))["sideFont"]?.second as? TextValue
        } catch (_: Exception) {
            null
        }
    }


    private fun isSelected(choice: FontChoice, item: FontItem): Boolean = when {
        item.pixel -> choice.smooth?.get() == false
        choice.smooth?.get() == false -> false
        else -> choice.font.value == item.id
    }

    // ---------------------------------------------------------------- 恢复默认

    /** 第一次点之后 3 秒内再点一次才真的恢复（防止手滑） */
    private var overflowOpen = false
    private var overflowButton = LayoutBounds()
    private val overflowHits = mutableListOf<LayoutBounds>()
    private var resetArmedUntil = 0L
    private var resetNoticeAt: Long? = null

    @Volatile private var exporting = false
    @Volatile private var exportNotice = TimedNotice("")

    private fun exportSettings() {
        if (exporting) return
        commitEdit()
        exporting = true
        try {
            SettingsExport.chooseAndSave(I18n.text("Export settings"), I18n.text("Replace the existing configuration file?"),
                ClientMusic.settingsExportSnapshot()) { result ->
                result.onSuccess { saved ->
                    if (saved) exportNotice = TimedNotice(I18n.text("Settings exported"))
                }.onFailure(::reportExportFailure)
                exporting = false
            }
        } catch (failure: Exception) {
            reportExportFailure(failure)
            exporting = false
        }
    }

    private fun reportExportFailure(failure: Throwable) {
        DangoLogger.warn("Settings export failed: {}", failure.toString())
        exportNotice = TimedNotice(I18n.text("Could not export settings"))
    }

    private fun drawExportNotice(page: LayoutBounds, contentTop: Float) {
        val notice = exportNotice
        val opacity = notice.opacity()
        if (opacity <= 0f) return
        val font = Theme.FONT_SEMIBOLD
        val label = ui.trim(notice.text, (page.width - 36f).coerceAtLeast(0f), 11f, font)
        val width = ui.width(label, 11f, font) + 22f
        val bounds = LayoutBounds(page.x + (page.width - width) / 2f, contentTop + 12f, width, 28f)
        ui.mt.flush(ui.scale)
        ui.shifted(0f, 0f, opacity) {
            PopupLook.panel(ui.ctx, bounds)
            ui.text(label, bounds.x + 11f, bounds.y + 9f, 11f, Theme.TEXT_PRIMARY, font)
        }
    }

    private fun debugLyricsGroups(): List<Group> = tabs[Tab.LYRICS.ordinal].filter { it.id != "lyric_display" }

    private fun debugHudGroups(): List<Group> = tabs[Tab.HUD.ordinal].mapNotNull { group ->
        when (group.id) {
            "hud_island" -> group
            "hud_requests" -> group.copy(sections = group.sections.filter { it.isCollapsible }
                .map { Section(null, it.rows) })
            else -> null
        }
    }

    /** The drawer reuses the main settings and their persisted values for live preview. */
    fun drawDebugContent(view: LayoutBounds, hudTab: Boolean) {
        if (debugLastHudTab != hudTab) {
            debugLastHudTab = hudTab
            if (hudTab) {
                val island = tabs[Tab.HUD.ordinal].first { it.id == "hud_island" }
                for ((index, section) in island.sections.withIndex()) {
                    if (section.isCollapsible) expandedGroups.add(island.sectionKey(index))
                }
            }
            commitEdit()
            stopDrag()
            closeFontListNow()
            closeChoiceMenuNow()
            closePicker()
            resetScroll()
        }
        val groups = if (hudTab) debugHudGroups() else debugLyricsGroups()
        drawSettingsList(view, place(groups, view))
        drawPresetNotice(view, view.y)
        drawSettingsPopups(view)
        drawTooltip(view)
    }

    private fun drawPresetNotice(page: LayoutBounds, contentTop: Float) {
        val notice = presetAppliedNotice
        val opacity = notice.opacity()
        if (opacity <= 0f) return
        val font = Theme.FONT_SEMIBOLD
        val label = ui.trim(notice.text, (page.width - 36f).coerceAtLeast(0f), 11f, font)
        val width = ui.width(label, 11f, font) + 22f
        val bounds = LayoutBounds(page.x + (page.width - width) / 2f, contentTop + 12f, width, 28f)
        ui.mt.flush(ui.scale)
        ui.shifted(0f, 0f, opacity) {
            PopupLook.panel(ui.ctx, bounds)
            ui.text(label, bounds.x + 11f, bounds.y + 9f, 11f, Theme.TEXT_PRIMARY, font)
        }
    }

    private fun closeOverflow() {
        overflowOpen = false
        resetArmedUntil = 0L
    }

    private fun drawOverflowButton(b: LayoutBounds) {
        overflowButton = b
        ui.card(b, if (overflowOpen || ui.hover(b)) Theme.CARD_HOVER else Theme.CARD, 7f)
        PlayerIcons.draw(ui.ctx, SettingsIcons.moreDots, b.x + b.width / 2f, b.y + b.height / 2f, 15f, Theme.TEXT_PRIMARY)
        ui.hits += b to {
            if (overflowOpen) {
                closeOverflow()
            } else {
                commitEdit()
                stopDrag()
                bindingKey = null
                blurSearch()
                closePicker()
                closeFontListNow()
                closeChoiceMenuNow()
                overflowOpen = true
            }
        }
    }

    private fun drawOverflowMenu(page: LayoutBounds) {
        if (!overflowOpen) return
        val resetTime = System.currentTimeMillis()
        val resetLabel = I18n.text(if (resetTime < resetArmedUntil) "Click again to confirm" else "Reset all")
        val exportLabel = I18n.text("Export settings")
        val debugLabel = I18n.text("Debug mode")
        val width = maxOf(164f, ui.width(resetLabel, 11f) + 30f, ui.width(exportLabel, 11f) + 30f,
            ui.width(debugLabel, 11f) + 46f).coerceAtMost(page.width)
        val panel = LayoutBounds(overflowButton.right - width, overflowButton.bottom + 5f, width, 93f)
        ui.mt.flush(ui.scale)
        ui.ctx.recaptureBackdrop()
        ui.popup(panel) {
            PopupLook.panel(ui.ctx, panel)
            val hits = mutableListOf<Hit>()
            fun item(label: String, y: Float, color: Color, enabled: Boolean = true, icon: VectorIcon? = null, action: () -> Unit) {
                val b = LayoutBounds(panel.x + 5f, panel.y + y, width - 10f, 26f)
                if (enabled && ui.hover(b)) ui.card(b, Theme.CARD_HOVER, 5f)
                val ink = if (enabled) color else Theme.TEXT_TERTIARY
                val x = b.x + if (icon == null) 9f else 28f
                if (icon != null) PlayerIcons.draw(ui.ctx, icon, b.x + 14f, b.y + 13f, 13f, ink)
                ui.text(ui.trim(label, b.right - x - 8f, 11f), x, b.y + 8f, 11f, ink)
                if (enabled) hits += b to action
            }
            item(debugLabel, 5f, Theme.TEXT_PRIMARY, canEnterDebugMode(), SettingsIcons.sliders, ::enterDebugMode)
            ui.ctx.drawShape(LayoutBounds(panel.x + 10f, panel.y + 33f, (width - 20f).coerceAtLeast(0f), 1f),
                ShapeStyle(PopupLook.divider))
            item(exportLabel, 36f, Theme.TEXT_PRIMARY, !exporting) {
                closeOverflow()
                exportSettings()
            }
            item(resetLabel, 62f, Color(0.84f, 0.63f, 0.65f, 1f)) {
                val now = System.currentTimeMillis()
                if (now < resetArmedUntil) {
                    resetAll()
                    resetNoticeAt = System.nanoTime()
                    closeOverflow()
                } else {
                    resetArmedUntil = now + 3000L
                }
            }
            hits += panel to {}
            overflowHits += hits.map { it.first }
            ui.hits.addAll(0, hits)
        }
    }

    private fun drawResetNotice(page: LayoutBounds, contentTop: Float) {
        val startedAt = resetNoticeAt ?: return
        val elapsed = (System.nanoTime() - startedAt) / 1_000_000f
        val enterMs = 220f
        val holdMs = 2000f
        val exitMs = 200f
        if (elapsed >= enterMs + holdMs + exitMs) {
            resetNoticeAt = null
            return
        }

        val enter = ui.easeOut(elapsed / enterMs)
        val exit = ui.easeOut((elapsed - enterMs - holdMs) / exitMs)
        val opacity = enter * (1f - exit)
        val size = 13f
        val font = Theme.FONT_SEMIBOLD
        val label = ui.trim(I18n.text("All settings are back to their defaults"), page.width - 44f, size, font)
        val textWidth = ui.width(label, size, font)
        val centerX = page.x + page.width / 2f
        val centerY = contentTop + 24f
        val expansion = 0.86f + 0.14f * enter
        val width = textWidth + 36f * expansion
        val height = 34f * expansion
        val bounds = LayoutBounds(centerX - width / 2f, centerY - height / 2f, width, height)

        ui.mt.flush(ui.scale)
        ui.shifted(0f, -10f * (1f - enter) - 6f * exit, opacity) {
            PopupLook.panel(ui.ctx, bounds)
            ui.text(label, centerX - textWidth / 2f, centerY - size * 0.39f - 0.5f, size, Theme.TEXT_PRIMARY, font)
        }
    }

    /**
     * 所有标签里的设置恢复默认：开关、滑条、选项、颜色、字体、快捷键，以及灵动岛 / 封面进度这些组标题上的模块开关。
     * 界面语言不动（恢复成别的语言反而找不到按钮）
     */
    private fun resetAll() {
        commitEdit()
        closePicker()
        closeFontListNow()
        closeChoiceMenuNow()
        bindingKey = null
        for (tab in tabs) for (g in tab) for (section in g.sections) for (r in section.rows) resetSetting(r)
        lastAppliedPreset = null
    }

    private fun drawCacheUsage(b: LayoutBounds, clip: LayoutBounds) {
        val armed = System.nanoTime() < clearCacheUntil
        val clear = when {
            clearingCache -> I18n.text("Clearing…")
            armed -> I18n.text("Confirm")
            else -> I18n.text("Clear", "settingsCache")
        }
        val open = I18n.text("Open")
        val buttonW = (ui.width(clear, 10.5f, Theme.FONT_MEDIUM) + 14f).coerceAtMost(b.width * 0.38f)
        val clearBox = LayoutBounds(b.right - buttonW, b.y + 1f, buttonW, 22f)
        val openW = (ui.width(open, 10.5f, Theme.FONT_MEDIUM) + 14f).coerceAtMost(b.width * 0.25f)
        val openBox = LayoutBounds(clearBox.x - 4f - openW, b.y + 1f, openW, 22f)
        val usage = NeteaseDiskCache.usage()
        val available = (openBox.x - b.x - 6f).coerceAtLeast(0f)
        val full = usage?.let { I18n.format("%s / %s · %s files", cacheSize(it.bytes), cacheSize(it.limit), it.fileCount) }
            ?: I18n.text("Reading cache usage…")
        val statusSize = (10.5f * available / ui.width(full, 10.5f).coerceAtLeast(1f)).coerceIn(8f, 10.5f)
        ui.text(ui.trim(full, available, statusSize), b.x, b.y + (b.height - statusSize) / 2f, statusSize, Theme.TEXT_SECONDARY)

        fun ghost(button: LayoutBounds, label: String, color: Color, enabled: Boolean = true, action: () -> Unit) {
            val hit = button.intersect(clip)
            if (enabled && ui.hover(hit)) ui.card(button, Theme.CARD_HOVER, 6f)
            val shown = ui.trim(label, (button.width - 6f).coerceAtLeast(0f), 10.5f, Theme.FONT_MEDIUM)
            val textW = ui.width(shown, 10.5f, Theme.FONT_MEDIUM)
            ui.text(shown, button.x + (button.width - textW) / 2f, button.y + 6f, 10.5f, color, Theme.FONT_MEDIUM)
            if (enabled) ui.hits += hit to action
        }
        ghost(openBox, open, Theme.TEXT_SECONDARY) {
            clearCacheUntil = 0L
            openCacheFolder()
        }
        val clearColor = if (clearingCache) Theme.TEXT_TERTIARY else if (armed) Color(0.84f, 0.63f, 0.65f, 1f) else Theme.TEXT_SECONDARY
        ghost(clearBox, clear, clearColor, !clearingCache) {
            val now = System.nanoTime()
            if (now >= clearCacheUntil) {
                clearCacheUntil = now + 3_000_000_000L
            } else if (!clearingCache) {
                clearCacheUntil = 0L
                clearingCache = true
                Thread({
                    try {
                        NeteaseDiskCache.clear()
                        Library.showStatus(I18n.text("NetEase cache cleared"))
                    } catch (_: Exception) {
                        Library.showStatus(I18n.text("Could not clear the NetEase cache"))
                    } finally {
                        clearingCache = false
                    }
                }, "Dango-ClearCache").apply { isDaemon = true; start() }
            }
        }
    }

    private fun cacheSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.2f GiB".format(bytes.toDouble() / (1L shl 30))
        bytes >= 1L shl 20 -> "%.1f MiB".format(bytes.toDouble() / (1L shl 20))
        bytes >= 1L shl 10 -> "%.1f KiB".format(bytes.toDouble() / (1L shl 10))
        else -> "$bytes B"
    }

    private fun drawBilibiliButton(action: BilibiliAction, b: LayoutBounds, clip: LayoutBounds) {
        if (action == BilibiliAction.STATUS) {
            val status = ui.trim(BilibiliRequests.statusText(), b.width - 8f, 11f)
            ui.text(status, b.right - 4f - ui.width(status, 11f), b.y + 7f, 11f, Theme.TEXT_SECONDARY)
            return
        }
        val label = I18n.text(when (action) {
            BilibiliAction.STATUS -> error("Already drawn")
            BilibiliAction.ROOM -> "Enter room number"
            BilibiliAction.RETRY -> "Reconnect Bilibili"
            BilibiliAction.MOCK -> "Send examples"
        })
        val enabled = action != BilibiliAction.MOCK || BilibiliRequests.state == BilibiliState.CONNECTED
        val text = ui.trim(label, b.width - 12f, 11f, Theme.FONT_SEMIBOLD)
        ui.card(b, if (enabled && ui.hover(b)) Theme.CARD_HOVER else Theme.CARD, 7f)
        ui.text(text, b.x + (b.width - ui.width(text, 11f, Theme.FONT_SEMIBOLD)) / 2f, b.y + 7f, 11f,
            if (enabled) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
        if (enabled) ui.hits += b.intersect(clip) to {
            when (action) {
                BilibiliAction.STATUS -> Unit
                BilibiliAction.ROOM -> BilibiliRequests.configureRoom()
                BilibiliAction.RETRY -> BilibiliRequests.restart()
                BilibiliAction.MOCK -> BilibiliRequests.sendExamples()
            }
        }
    }

    private fun openCacheFolder() {
        val directory = NeteaseDiskCache.directory
        try {
            java.nio.file.Files.createDirectories(directory)
            val os = System.getProperty("os.name").orEmpty().lowercase()
            val app = when {
                os.startsWith("win") -> "explorer.exe"
                os.startsWith("mac") -> "open"
                else -> "xdg-open"
            }
            ProcessBuilder(app, directory.toAbsolutePath().toString()).start()
        } catch (_: Exception) {
            Library.showStatus(I18n.text("Cache folder: ") + directory.toAbsolutePath())
        }
    }

    private fun drawSlider(b: LayoutBounds, r: Row, clip: LayoutBounds, cx: Float, cy: Float, enabled: Boolean = true) {
        val ctx = ui.ctx
        val track = LayoutBounds(cx + 2f, cy - 2f, (b.right - cx - 58f).coerceAtLeast(1f), 4f)
        val p = when (val v = r.value) {
            is IntValue -> v.normalize()
            is FloatValue -> v.normalize()
            else -> 0f
        }.coerceIn(0f, 1f)
        val active = enabled && dragValue === r.value
        if (active && dragScale == 0f) dragTrack = track
        ctx.drawShape(track, ShapeStyle(Theme.TRACK, 2f))
        ctx.drawShape(LayoutBounds(track.x, track.y, track.width * p, track.height), ShapeStyle(accent, 2f))
        val k = if (enabled && (active || ui.hover(track.expand(6f, 10f)))) 14f else 11f
        ctx.drawShape(LayoutBounds(track.x + track.width * p - k / 2f, cy - k / 2f, k, k), ShapeStyle(Color(1f, 1f, 1f, 1f), k / 2f))
        // 数值：点一下可以直接输入
        val vb = LayoutBounds(b.right - 46f, cy - 10f, 46f, 20f)
        if (enabled && editRow === r) {
            editRect = vb
            ui.card(vb, Theme.CARD_HOVER, 6f)
            ctx.drawShape(vb, ShapeStyle(Color(0f, 0f, 0f, 0f), 6f, 1f, accent))
            val caret = if (caretVisible()) "|" else ""
            val et = editText + caret
            ui.text(et, vb.right - 6f - ui.width(et, 11f, Theme.FONT_SEMIBOLD), cy - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
        } else {
            val s = r.fmt(r.value)
            val sw = ui.width(s, 11f, Theme.FONT_SEMIBOLD)
            val hot = enabled && ui.hover(vb)
            if (hot) ui.card(LayoutBounds(b.right - sw - 6f, cy - 10f, sw + 6f, 20f), Theme.CARD_HOVER, 6f)
            ui.text(s, b.right - sw - (if (hot) 3f else 0f), cy - 11f * 0.39f - 0.5f, 11f,
                if (active) accent else if (hot) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
        }
        if (!enabled) return
        ui.hits += vb.intersect(clip) to { startEdit(r) }
        ui.hits += track.expand(8f, 12f).intersect(clip) to {
            dragValue = r.value
            dragTrack = track
            dragScale = if (r.key.endsWith("MenuTextSize")) ui.scale else 0f
            applyDrag()
        }
    }

    private fun drawKeyButton(v: IntValue, clip: LayoutBounds, cx: Float, cy: Float, keyWidth: Float) {
        val kb = LayoutBounds(cx, cy - 12f, keyWidth, 24f)
        val binding = bindingKey === v
        ui.card(kb, if (binding) accent.copy(a = 0.22f) else if (ui.hover(kb)) Theme.CARD_HOVER else Theme.CARD, 7f)
        if (binding) ui.ctx.drawShape(kb, ShapeStyle(Color(0f, 0f, 0f, 0f), 7f, 1f, accent))
        val name = when {
            binding -> I18n.text("Press a key")
            v.value == 0 -> I18n.text("None")
            else -> {
                val label = module.keyDisplayName(v) ?: Keys.name(v.value) ?: "#${v.value}"
                val key = label.substringAfterLast(" + ")
                val arrow = when (key.uppercase(java.util.Locale.ROOT)) {
                    "LEFT" -> "←"
                    "RIGHT" -> "→"
                    "UP" -> "↑"
                    "DOWN" -> "↓"
                    else -> key
                }
                label.substringBeforeLast(" + ", "").let { if (it.isEmpty()) arrow else "$it+$arrow" }
            }
        }
        val size = (11f * (kb.width - 10f) / ui.width(name, 11f, Theme.FONT_SEMIBOLD).coerceAtLeast(1f)).coerceIn(8f, 11f)
        val s = ui.trim(name, kb.width - 10f, size, Theme.FONT_SEMIBOLD)
        ui.text(s, kb.x + (kb.width - ui.width(s, size, Theme.FONT_SEMIBOLD)) / 2f, cy - size * 0.39f - 0.5f, size,
            if (binding) accent else if (v.value == 0) Theme.TEXT_TERTIARY else Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
        val hb = kb.intersect(clip)
        keyButtons += hb
        ui.hits += hb to { bindingKey = if (bindingKey === v) null else v }

        val reset = LayoutBounds(kb.right + 6f, kb.y, 52f, kb.height)
        ui.card(reset, if (ui.hover(reset)) Theme.CARD_HOVER else Theme.CARD, 7f)
        val label = I18n.text("Reset")
        ui.text(label, reset.x + (reset.width - ui.width(label, 11f, Theme.FONT_MEDIUM)) / 2f,
            cy - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_SECONDARY, Theme.FONT_MEDIUM)
        val resetHit: Hit = reset.intersect(clip) to {
            bindingKey = null
            module.resetKeyBinding(v)
        }
        keyResetButtons += resetHit
        ui.hits += resetHit
    }

    /** 重置优先于鼠标录制，避免点击重置时反而绑定成鼠标左键。 */
    fun resetKeyAt(x: Int, y: Int): Boolean {
        val hit = keyResetButtons.firstOrNull { it.first.contains(x, y) } ?: return false
        commitEdit()
        screen.blurTextFields()
        hit.second.invoke()
        return true
    }

    private fun applyDrag() {
        val v = dragValue ?: return
        if (dragTrack.width <= 0f) return
        // Keep the original mouse mapping while the text-size slider reflows its own menu.
        val x = if (dragScale == 0f) ui.mx.toFloat() else DangoClient.platform.mouseX / dragScale
        val p = ((x - dragTrack.x) / dragTrack.width).coerceIn(0f, 1f)
        when (v) {
            is IntValue -> v.setValue((v.minRange + p * (v.maxRange - v.minRange)).roundToInt())
            is FloatValue -> v.setValue(v.minRange + p * (v.maxRange - v.minRange))
        }
    }

    // ---------------------------------------------------------------- 按键

    /** 正在输入数值或录快捷键时的按键；返回 true 表示按键被吃掉了 */
    fun keyTyped(typedChar: Char, keyCode: Int): Boolean {
        if (overflowOpen && keyCode == Keys.ESCAPE) {
            closeOverflow()
            return true
        }
        // 取色器里输入十六进制：Enter 确定，Esc 取消
        if (hexEditing) {
            when {
                keyCode == Keys.RETURN || keyCode == Keys.NUMPADENTER -> applyHex()
                keyCode == Keys.ESCAPE -> hexEditing = false
                keyCode == Keys.BACK -> if (hexText.isNotEmpty()) hexText = hexText.dropLast(1)
                DangoClient.platform.ctrlDown && keyCode == Keys.A -> hexText = ""
                (typedChar.isDigit() || typedChar.lowercaseChar() in 'a'..'f') && hexText.length < 6 -> hexText += typedChar.uppercaseChar()
            }
            return true
        }
        if (choiceOpen && keyCode == Keys.ESCAPE) {
            choiceOpen = false
            return true
        }
        if (fontOpen && keyCode == Keys.ESCAPE) {
            fontOpen = false
            return true
        }
        if (picker != null && keyCode == Keys.ESCAPE) {
            closePicker()
            return true
        }
        // 正在输入数值：Enter 确定，Esc 取消
        if (editRow != null) {
            when {
                keyCode == Keys.RETURN || keyCode == Keys.NUMPADENTER -> commitEdit()
                keyCode == Keys.ESCAPE -> editRow = null
                keyCode == Keys.BACK -> if (editText.isNotEmpty()) editText = editText.dropLast(1)
                DangoClient.platform.ctrlDown && keyCode == Keys.A -> editText = ""
                (typedChar.isDigit() || typedChar == '.' || typedChar == ',' || typedChar == '-') && editText.length < 10 ->
                    editText += typedChar
            }
            return true
        }
        // 正在录按键：Esc 取消；Backspace / Delete 清空。
        val v = bindingKey ?: return searchKeyTyped(typedChar, keyCode)
        when {
            keyCode == Keys.ESCAPE -> {}
            (keyCode == Keys.BACK || keyCode == Keys.DELETE) && v.minRange <= 0 -> module.rebindKey(v, Keys.NONE)
            DangoClient.platform.isPlayerKeyModifier(keyCode) -> {
                pendingModifierKey = keyCode
                return true
            }
            keyCode == Keys.NONE -> return true
            else -> module.rebindKey(v, keyCode, DangoClient.platform.activePlayerKeyModifier())
        }
        bindingKey = null
        return true
    }

    fun bindMouse(button: Int): Boolean {
        dismissTooltip()
        val value = bindingKey ?: return false
        // 左键 / 右键不能绑（绑上以后界面点不了），照常当点击处理
        if (allowedPlayerKey(Keys.mouse(button)) == Keys.NONE) return false
        module.rebindKey(value, Keys.mouse(button), DangoClient.platform.activePlayerKeyModifier())
        bindingKey = null
        return true
    }
}
