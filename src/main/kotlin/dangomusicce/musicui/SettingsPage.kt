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
import dangomusicce.platform.allowedPlayerKey
import dangomusicce.ui.GlassStyle
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.ShadowStyle
import dangomusicce.ui.ShapeStyle
import dangomusicce.ui.Theme
import dangomusicce.ui.UiStyle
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
    private val islandPreviewBackdrop = HudBackdrop { ui.ctx }
    private val ui = screen.ui

    private enum class Ctl { TOGGLE, SLIDER, KEY, LANGUAGE, COLOR, FONT, CHOICE, CACHE, BILIBILI, PRESET }
    private enum class CacheAction { USAGE, OPEN, CLEAR }
    private enum class BilibiliAction { STATUS, ROOM, RETRY, MOCK }
    private enum class LyricPreset(val label: String) {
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
        commitEdit()
        stopDrag()
        bindingKey = null
        blurSearch(clear = true)
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
        debugMode = true
        debugLastHudTab = null
        resetScroll()
    }

    fun exitDebugMode() {
        if (!debugMode) return
        commitEdit()
        stopDrag()
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
        debugMode = false
        debugLastHudTab = null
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

    /**
     * owner：所属模块（模块关掉时整组变暗）；toggle：组标题右边显示模块总开关。
     * [show]：不满足时整组收起（比如只用驾驶舱歌词时 3D 歌词的几组）；
     * [dim]：不满足时整组变暗，标题旁边换成 [note] 说明原因
     */
    private class Section(val title: String?, val rows: List<Row>)

    private class Group(
        val title: String, val sub: String, val owner: Module, val toggle: Boolean, rows: List<Row>,
        val show: (() -> Boolean)? = null,
        val dim: (() -> Boolean)? = null,
        val note: (() -> String?)? = null,
        val collapsible: Boolean = true,
        val fullWidth: Boolean = false,
        val sections: List<Section> = listOf(Section(null, rows)),
        val tip: String? = null,
    ) {
        val key = owner.name to title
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
        "lyricStyle" to listOf("3D world lyrics", "Cockpit lyrics", "Both", "Hidden", "Wall lyrics"),
        "wallLook" to listOf("Painted graffiti", "Holographic projection"),
        "wallFallback" to listOf("Float automatically", "Hide until a wall is available"),
        "worldLyricLayout" to listOf("Scattered", "Stanza blocks"),
        "sidePosition" to listOf("Left middle", "Left bottom", "Right middle"),
        "sideColors" to listOf("Cover color", "Custom color", "Cover gradient", "Rainbow", "Aurora"),
        "shareQuality" to listOf("Standard (128k)", "Higher (192k)", "High (320k)"),
    )
    private val choiceOrder = mapOf(
        "lyricStyle" to listOf(0, 4, 1, 2, 3),
    )

    /** 显示成百分比的选项 */
    private val percentKeys = setOf(
        "glowRadius", "posX", "posY", "danceSquash", "danceStretch", "inactiveVolume",
        "sideOpacity", "sideTint", "sideBrightness", "sideOtherLines", "sideGlowStrength", "sideRefraction",
        "sideInertiaStrength",
    )

    private enum class Tab(val label: String) {
        GENERAL("General & Appearance"),
        PLAYBACK("Playback & Audio"),
        LYRICS("Lyrics"),
        HUD("HUD & Overlay"),
        SOCIAL("Fun & Multiplayer"),
        HOTKEYS("Hotkeys"),
    }

    private val tabs: List<List<Group>> by lazy { buildSettings() }
    private val expandedGroups get() = ScreenState.expandedSettingsGroups
    private val selectedTab get() = Tab.values()[ScreenState.settingsTab.coerceIn(0, Tab.values().lastIndex)]

    private class SearchHit(val tab: Tab, val group: Group, val row: Row?) {
        val label get() = row?.label ?: group.title
        val visible get() = group.show?.invoke() != false && row?.show?.invoke() != false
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
        commitEdit()
        stopDrag()
        bindingKey = null
        debugMode = false
        debugLastHudTab = null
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
                    k in setOf("lyricFont", "wallFont", "sideFont", "requestHudFont", "islandFont") || k.endsWith("MenuFont") -> Ctl.FONT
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
        // “歌词样式”是唯一的总开关：3D 世界 / 驾驶舱 / 两者 / 不显示；用不上的那几组整组收起
        val lm = mm.get(LyricsModule::class.java)
        val style = lm.lyricStyle
        val world = { style.value == 0 || style.value == 2 }
        val wall = { style.value == 4 }
        val worldOrWall = { world() || wall() }
        val side = { style.value == 1 || style.value == 2 }
        val anyLyrics = { style.value != 3 }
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
            ),
            fmts = mapOf(
                "spread" to degrees,
                "glowRadius" to ::percent,
                "wallScale" to ::percent,
                "wallMaxDistance" to { v: Any -> I18n.format("%s blocks", (v as IntValue).value) },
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
                "lyricFont" to world, "wallFont" to wall,
                "sideColor" to { lm.sideColors.value == 1 },
                // 音译 3D 和驾驶舱都有；翻译的动画只有 3D 歌词有
                "romanization" to anyLyrics, "translationAnimation" to world, "translationWiggle" to world,
                "textColor" to { colors.value == 0 },
                "translationColor" to { colors.value == 0 },
                "rainbowSpeed" to { colors.value == 3 },
                // 转圈速度跟着"转圈"走（deps），总开关关了也要收起
                "danceSpinSpeed" to bool(lm, "dance")::get,
                // 文闪自己排版，只用一句：开着文闪（非 KTV）时收起句数与多行排版
                "scale" to bool(lm, "textFlash").let { flash ->
                    { lm.worldLyricLines.value <= 1 || (flash.get() && !lm.ktvMode.get()) }
                },
                "multiLineScale" to bool(lm, "textFlash").let { flash ->
                    { lm.worldLyricLines.value >= 2 && (!flash.get() || lm.ktvMode.get()) }
                },
                "worldLyricLines" to bool(lm, "textFlash").let { flash -> { !flash.get() || lm.ktvMode.get() } },
                "worldLyricLayout" to bool(lm, "textFlash").let { flash ->
                    { lm.worldLyricLines.value >= 2 && (!flash.get() || lm.ktvMode.get()) }
                },
                "stanzaTilt" to bool(lm, "textFlash").let { flash ->
                    { lm.worldLyricLines.value >= 2 && (!flash.get() || lm.ktvMode.get()) }
                },
                "stanzaHideSung" to bool(lm, "textFlash").let { flash ->
                    { lm.worldLyricLines.value >= 2 && lm.worldLyricLayout.value == 1 && (!flash.get() || lm.ktvMode.get()) }
                },
                "ktvSungColor" to { lm.ktvMode.get() && lm.ktvLyricColors.value == 0 },
                "sideGlowStrength" to { lm.sideGlow.get() || lm.sideTextGlow.get() },
            ),
        )
        ly.left.remove("smoothFont")   // 合进了"歌词字体"那一行
        ly.left.remove("wallSmoothFont") // 合进了"墙面歌词字体"那一行
        ly.left.remove("sideSmoothFont") // 合进了"驾驶舱字体"那一行
        ly.left.remove("worldMode")    // 由“歌词样式”统一管（旧存档里关着的话，启动时换算成“不显示”）
        ly.left.remove("styleBeforeOff") // 快捷键内部记的值
        val lyrics = mutableListOf<Group>()
        val worldF1 = ly.take(listOf("worldWhileHudHidden"))
        val presetRow = Row("Quick presets", "One-click lyric styles", Unit, Ctl.PRESET, null, { "" }, key = "lyricPreset")
        lyrics += Group("Lyrics", "Style, translation & quick presets", lm, false,
            ly.take(listOf("lyricStyle", "translation", "romanization")) + listOf(presetRow), collapsible = false)
        val multiLineGroupShow = bool(lm, "textFlash").let { flash ->
            { world() && lm.worldLyricLines.value >= 2 && (!flash.get() || lm.ktvMode.get()) }
        }
        lyrics += Group("3D lyrics · Basic", "Font, colors and visibility", lm, false,
            ly.take(listOf("scale", "multiLineScale", "distance", "worldLyricLines", "glow")),
            show = world, collapsible = false)
        lyrics += Group("Wall lyrics · Basic", "Wall scanning, trail and visual look", lm, false,
            ly.take(listOf("wallScale", "wallLines", "wallMaxDistance", "wallLook", "wallFallback")),
            show = wall, collapsible = false)
        lyrics += Group("3D and wall lyrics · Font and colors", "Font, color palette and rainbow speed", lm, false,
            ly.take(listOf("lyricFont", "wallFont", "lyricColors", "textColor", "translationColor", "rainbowSpeed")),
            show = worldOrWall, collapsible = false)
        lyrics += Group("3D lyrics · Multi-line", "Layout, tilt and fade behavior", lm, false,
            ly.take(listOf("worldLyricLayout", "stanzaTilt", "stanzaHideSung")),
            show = multiLineGroupShow)
        lyrics += Group("3D lyrics · Advanced", "Placement, glow and motion", lm, false, ly.take(listOf(
            "stayOnScreen", "facePlayer", "keepAway", "aboveGround", "avoidBlocks", "spread",
            "glowNightOnly", "glowStrength", "glowRadius",
            "wiggle", "wiggleFps", "wiggleAmount", "wordPop", "textFlash", "flashSize", "translationAnimation", "translationWiggle",
        )), show = world)
        lyrics += Group("3D and wall lyrics · KTV", "Word-by-word highlight and shadow", lm, false, ly.take(listOf(
            "ktvMode", "ktvInstrumental", "ktvLyricColors", "ktvBaseColor", "ktvSungColor", "ktvBaseShadow", "ktvSungShadow",
        )), show = worldOrWall)
        lyrics += Group("Cockpit lyrics · Basic", "Position, font and style", lm, false, ly.take(listOf(
            "sidePosition", "sideFont", "sideLines", "sideTextSize", "sideColors", "sideColor", "sideGlow", "sideGlass",
        )), show = side, collapsible = false,
            tip = "Hold the HUD Mouse key (default Left Alt) to hover, scroll, and click any lyric line to seek")
        lyrics += Group("Cockpit lyrics · Advanced", "Fine offsets, tilt, opacity and glass", lm, false, ly.take(listOf(
            "sideOffsetX", "sideOffsetY", "sideWidth", "sideLineSpacing", "sideTilt", "sidePitch", "sideItalic",
            "sideGuide", "sideInertia", "sideInertiaStrength",
            "sideTint", "sideBrightness", "sideOpacity", "sideOtherLines", "sideTextGlow", "sideGlowStrength", "sideRefraction",
        )), show = side)
        lyrics += Group("Lyric processing", "Contrast and line splitting", lm, false, ly.take(listOf("autoContrast", "splitLines")))
        val dance = ly.take(listOf("dance", "danceRadius", "danceSquash", "danceStretch", "danceSpin", "danceSpinSpeed", "danceAuto", "danceTap", "danceOffset"))
        ly.take().let { if (it.isNotEmpty()) lyrics += Group("Other", "More", lm, false, it) }

        // ---------------------------------------------------------------- 音乐与 HUD
        val original = bool(module, "originalAudio")
        val player = Src(module,
            deps = mapOf("envRain" to "envAudio", "envStrength" to "envAudio", "envRays" to "envAudio"),
            fmts = mapOf("envStrength" to ::percent, "inactiveVolume" to ::percent,
                "requestPosX" to ::percent, "requestPosY" to ::percent,
                "requestHudTextSize" to { (it as IntValue).value.toString() + "%" },
                "requestNoticeSeconds" to { I18n.format("%s s", (it as IntValue).value) }),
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
        player.left.remove("inactiveAutoPause") // 合进「ESC 或后台时音量」同一行内显示
        val playback = player.take(listOf("inactiveVolume", "originalAudio", "normalize", "playbackFades", "resumeSession"))
        val environment = player.take(listOf("envAudio", "envRain", "envStrength"))
        val looks = player.take(listOf("language", "collapseSettingsOnClose"))
        val neteaseLooks = player.take(listOf(
            "neteaseInterfaceStyle", "neteaseMenuTextSize", "neteaseMenuFont", "neteasePlayerBarSize", "songCommentsEnabled",
        ))
        val appleLooks = player.take(listOf("appleSidebarStyle", "appleMenuTextSize", "appleMenuFont", "applePlayerBarSize"))
        val islandF1 = island.take(listOf("islandWhileHudHidden"))
        val requestF1 = player.take(listOf("requestHudWhileHidden"))
        fun Row.withLabel(newLabel: String) = Row(newLabel, desc, value, ctl, dep, fmt, scale, key, show)
        val f1Rows = worldF1.map { it.withLabel("Lyrics") } +
            islandF1.map { it.withLabel("Dynamic Island") } +
            requestF1.map { it.withLabel("Bilibili song requests") }
        val advanced = player.take(listOf("audioOutput", "audioBuffer", "envRays")) + listOf(
            Row("Cache usage", "NetEase audio stored on disk", CacheAction.USAGE, Ctl.CACHE, null, { "" }),
            Row("Open cache folder", "Open the NetEase audio cache location", CacheAction.OPEN, Ctl.CACHE, null, { "" }),
            Row("Clear cache", "Remove downloaded NetEase audio from disk", CacheAction.CLEAR, Ctl.CACHE, null, { "" }),
        )
        val generalGroups = listOf(
            Group("General", "Language and behavior", module, false, looks, collapsible = false),
            Group("NetEase interface settings", "Player menu appearance", module, false, neteaseLooks),
            Group("Apple Music interface settings", "Player menu appearance", module, false, appleLooks),
            Group("F1 hidden HUD visibility", "Choose what stays visible when pressing F1", module, false, f1Rows),
        )
        val playbackGroups = listOf(
            Group("Playback", "Core audio behavior", module, false, playback, collapsible = false),
            Group("Environment audio", "Sound around you", module, false, environment,
                dim = { original.get() }, note = { if (original.get()) "Off while Original audio is on" else null }),
            Group("Output, buffering & cache", "Audio device and NetEase disk cache", module, false, advanced),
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
        val hudGroups = listOf(
            Group("Dynamic Island", "Top status and lyric capsule", islandModule, true, island.take(listOf(
                "islandLayout", "islandBackground", "islandFont",
                "scale", "posX", "posY", "islandLocked", "islandAnimations",
            )) + island.take(), collapsible = false,
                tip = "Unlock position and hold the HUD Mouse key (default Left Alt) to drag the Island"),
            Group("Bilibili song requests", "Live danmaku and request queue", module, false, emptyList(),
                tip = "Hold the HUD Mouse key (default Left Alt) to reorder queue, play early, or remove tracks",
                sections = listOf(
                    Section("Requests and connection", requestFunction),
                    Section("Appearance and position", requestAppearance),
                )),
        )
        val hotkeys = listOf(Group("Hotkeys", "Click, then press a key · Backspace clears",
            module, false, player.take(), collapsible = false))

        // ---------------------------------------------------------------- 多人
        val nearbyModule = mm.get(NearbyModule::class.java)
        val shareMusic = bool(nearbyModule, "shareMusic")
        val shareGroup = bool(nearbyModule, "shareGroup")
        val nearby = Src(nearbyModule,
            deps = mapOf("resumeAfterGroup" to "groupTakeover"),
            // 音质对附近共享和听歌房共享都有效，两个都关着时收起
            shows = mapOf("shareQuality" to { shareMusic.get() || shareGroup.get() }))
        val socialGroups = mutableListOf(
            Group("Dance", "Mobs on the beat", lm, false, dance),
            Group("Nearby music", "Players within the server radius", nearbyModule, false,
                nearby.take(listOf("shareMusic", "shareQuality", "hearNearby")), collapsible = false),
            Group("Nearby lyrics", "Line projection over the host", nearbyModule, false,
                nearby.take(listOf("shareLyrics", "seeLyrics")),
                note = {
                    when {
                        style.value == 3 -> "Lyric style is set to Hidden"
                        side() -> "Others' lyrics show in your cockpit list"
                        else -> null
                    }
                }),
            Group("Music group", "Distance-free listening", nearbyModule, false,
                nearby.take(listOf("shareGroup", "groupTakeover", "resumeAfterGroup"))),
        )
        // 收听听歌房由进出房间决定，不再单独给开关；“在房间里放歌时共享”只在这里保留一份（听歌房页面不再重复）
        nearby.left.remove("hearGroup")
        nearby.take().let { if (it.isNotEmpty()) socialGroups += Group("Other", "More", nearbyModule, false, it) }
        return listOf(generalGroups, playbackGroups, lyrics, hudGroups, socialGroups, hotkeys)
    }

    // ---------------------------------------------------------------- 绘制

    fun draw(page: LayoutBounds) {
        val names = Tab.values().map { I18n.text(it.label) }
        val debugLabel = I18n.text("Debug mode")
        val debugWidth = ui.width(debugLabel, 11f, Theme.FONT_SEMIBOLD) + 22f
        val resetLabel = I18n.text(if (System.currentTimeMillis() < resetArmedUntil) "Click again to confirm" else "Reset all")
        val resetWidth = (ui.width(resetLabel, 11f, Theme.FONT_SEMIBOLD) + 22f).coerceAtMost(page.width * 0.40f)
        val exportLabel = I18n.text("Export settings")
        val exportWidth = (ui.width(exportLabel, 11f, Theme.FONT_SEMIBOLD) + 22f).coerceAtMost(page.width * 0.32f)
        val actionsWidth = debugWidth + exportWidth + resetWidth + 12f
        val available = page.width - actionsWidth - 10f
        val stackedHeader = available < 136f
        val headerBottom = page.y + if (stackedHeader) 60f else 30f
        val twoPane = page.width >= 480f
        val railW = if (twoPane) 148f else 0f
        val compactTabs = page.width < 300f
        val tabStep = if (compactTabs) 28f else 32f
        val preferredTabWidth = names.maxOf { ui.width(it, 11.5f, Theme.FONT_SEMIBOLD) } + 20f
        val tabsPerRow = if (compactTabs) 2 else (page.width / preferredTabWidth).toInt().coerceIn(1, names.size)
        val tabRows = if (twoPane) 0 else (names.size + tabsPerRow - 1) / tabsPerRow
        val bodyTop = headerBottom + 8f
        val top = if (twoPane) bodyTop else bodyTop + tabRows * tabStep + 6f

        ui.headerAnim {
            drawSearchField(LayoutBounds(page.x, page.y + 2f,
                if (stackedHeader) page.width else minOf(280f, available), 24f))
            val btnY = page.y + if (stackedHeader) 30f else 2f
            val reset = LayoutBounds(page.right - resetWidth, btnY, resetWidth, 24f)
            val export = LayoutBounds(reset.x - exportWidth - 6f, btnY, exportWidth, 24f)
            val debugBtn = LayoutBounds(export.x - debugWidth - 6f, btnY, debugWidth, 24f)
            drawDebugButton(debugBtn, debugLabel)
            drawHeaderButton(export, exportLabel, enabled = !exporting, action = ::exportSettings)
            drawResetButton(reset, resetLabel)
            if (twoPane) {
                drawCategoryRail(LayoutBounds(page.x, bodyTop, railW, (page.bottom - bodyTop - ui.bottomInset).coerceAtLeast(40f)), names)
            } else {
                drawTabs(page, bodyTop, names, tabsPerRow, tabStep)
            }
        }

        val contentX = if (twoPane) page.x + railW + 12f else page.x
        val contentW = (page.right - contentX).coerceAtLeast(160f)
        val view = LayoutBounds(contentX, top, contentW, (page.bottom - top).coerceAtLeast(0f))
        area = view
        val placed = place(tabs[selectedTab.ordinal], view)
        val contentH = placed.maxOfOrNull { it.y + it.h } ?: 0f
        maxScroll = max(0f, contentH + ui.bottomInset - view.height)
        alignSearchHit(placed)
        target = target.coerceIn(0f, maxScroll)
        pos = pos.coerceIn(0f, maxScroll)

        ui.beginClip(view)
        ui.shifted(0f, 0f, tabFade.tick(1f).coerceIn(0f, 1f)) {
            placed.forEachIndexed { index, p ->
                val bounds = LayoutBounds(view.x + p.x, view.y + p.y - pos, p.width, p.h)
                if (p.vis >= 0.02f && bounds.bottom > view.y && bounds.y < view.bottom) {
                    ui.itemAnim(index) { drawGroup(bounds, p, view) }
                }
            }
        }
        ui.endClip()

        // 滚动条（只显示位置）
        if (maxScroll > 0f && contentH > 0f) {
            val trackHeight = (view.height - ui.bottomInset).coerceAtLeast(0f)
            val th = max(30f, trackHeight * trackHeight / contentH).coerceAtMost(trackHeight)
            val ty = view.y + (trackHeight - th) * (pos / maxScroll)
            ui.ctx.drawShape(LayoutBounds(view.right - 4f, ty, 4f, th), ShapeStyle(Color(1f, 1f, 1f, 0.30f), 2f))
        }
        drawResetNotice(page, top)
        drawExportNotice(page, top)
        drawPresetNotice(page, top)
        if (picker != null || fontChoice != null || choiceRow != null) ui.mt.flush(ui.scale)
        drawPicker(view)
        drawFontList(view)
        drawChoiceMenu(view)
        drawSearchResults(page)
    }


    private fun drawSearchField(bounds: LayoutBounds) {
        searchRect = bounds
        ui.drawNeteaseAppleSearchField(bounds, searchQuery, I18n.text("Search settings"), searchFocused,
            bounds.x + 13f, 12f, bounds.x + 25f, bounds.right - 9f, 11f, accent)
    }

    private fun focusSearch() {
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
                fun consider(row: Row?) {
                    val hit = SearchHit(tab, group, row)
                    val description = row?.desc ?: group.sub
                    val choices = row?.let { choiceLabels[it.key] }.orEmpty()
                    val detail = (listOf(description, hit.label, group.title, tab.label) + choices)
                        .flatMap { listOf(it, I18n.text(it)) }.distinct().joinToString(" ")
                    val rank = SettingsSearchRank.score(searchQuery, I18n.text(hit.label),
                        detail, I18n.text(group.title), I18n.text(tab.label))
                    if (rank >= 0) matches += hit to (rank + if (hit.visible) 2 else 0)
                }
                consider(null)
                for (section in group.sections) for (row in section.rows) consider(row)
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

    private fun revealSearchHit(hit: SearchHit) {
        blurSearch(clear = true)
        ScreenState.settingsTab = hit.tab.ordinal
        val destination = when {
            hit.visible -> hit
            hit.group.show?.invoke() != false -> SearchHit(hit.tab, hit.group, null)
            else -> tabs[hit.tab.ordinal].firstOrNull { it.show?.invoke() != false }
                ?.let { SearchHit(hit.tab, it, null) } ?: return
        }
        if (destination.group.collapsible) expandedGroups.add(destination.group.key)
        groupVis.getOrPut(destination.group) { Spring(240f, 28f, 1f) }.apply { x = 1f; v = 0f }
        for (section in destination.group.sections) for (row in section.rows) {
            val visible = if (row.show?.invoke() != false) 1f else 0f
            rowVis.getOrPut(row) { Spring(260f, 30f, visible) }.apply { x = visible; v = 0f }
        }
        pendingSearch = destination
        highlightedSearch = destination
        searchHighlightUntil = System.nanoTime() + 1_800_000_000L
    }

    private fun alignSearchHit(placed: List<Placed>) {
        val hit = pendingSearch ?: return
        pendingSearch = null
        val group = placed.firstOrNull { it.g === hit.group } ?: return
        var y = group.y
        val section = hit.row?.let { row -> group.sections.firstOrNull { row in it.section.rows } }
        if (section != null) {
            y += headH + group.tipH + section.y + section.heading
            for (row in section.section.rows) {
                if (row === hit.row) break
                y += rowHeight(row, section.width) * (rowVis[row]?.x ?: 0f).coerceIn(0f, 1f)
            }
        }
        target = (y - 10f).coerceIn(0f, maxScroll)
        pos = target
    }

    fun searchClick(x: Int, y: Int): Boolean {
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
        if (!searchFocused || !searchPopup.contains(x, y)) return false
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

    private val gap = 12f
    private val rowH = 46f
    private val headH = 40f

    private class PlacedSection(val section: Section, val x: Float, val y: Float, val width: Float, val heading: Float)
    private class Placed(
        val g: Group, val x: Float, val y: Float, val width: Float, val h: Float, val vis: Float,
        val tipH: Float, val sections: List<PlacedSection>,
    )

    private val groupVis = HashMap<Group, Spring>()
    private val rowVis = HashMap<Row, Spring>()

    private fun place(groups: List<Group>, view: LayoutBounds): List<Placed> {
        val width = (view.width - 10f).coerceAtLeast(0f)
        val inner = (width - 28f).coerceAtLeast(0f)
        var cursorY = 0f
        return groups.mapNotNull { g ->
            val shown = g.show?.invoke() != false
            val vis = groupVis.getOrPut(g) { Spring(240f, 28f, if (shown) 1f else 0f) }
                .tick(if (shown) 1f else 0f).coerceIn(0f, 1f)
            val expanded = shown && (!g.collapsible || g.key in expandedGroups)
            val tipOpen = expanded && g.tip != null
            val tipH = if (tipOpen) 30f else 0f
            var rows = 0f
            val sections = g.sections.map { section ->
                var height = 0f
                for (r in section.rows) {
                    val on = expanded && r.show?.invoke() != false
                    height += rowVis.getOrPut(r) { Spring(260f, 30f, if (on) 1f else 0f) }
                        .tick(if (on) 1f else 0f).coerceIn(0f, 1f) * rowHeight(r, inner)
                }
                val heading = if (section.title == null) 0f else
                    26f * (section.rows.firstOrNull()?.let { rowVis[it]?.x } ?: 0f).coerceIn(0f, 1f)
                val placed = PlacedSection(section, 0f, rows, inner, heading)
                rows += height + heading
                placed
            }
            if (vis < 0.02f && rows < 0.02f) return@mapNotNull null
            val height = (headH + 6f) * vis + tipH + rows
            val y = cursorY
            cursorY += height + gap * vis
            Placed(g, 0f, y, width, height, vis, tipH, sections)
        }
    }

    private fun switchTab(index: Int) {
        if (index == selectedTab.ordinal) return
        commitEdit()
        clearCacheUntil = 0L
        ScreenState.settingsTab = index
        tabFade.x = 0f
        tabFade.v = 0f
        resetScroll()
        bindingKey = null
        closeFontListNow()
        closeChoiceMenuNow()
        closePicker()
    }

    private fun drawCategoryRail(rail: LayoutBounds, names: List<String>) {
        ui.card(rail, Theme.CARD.copy(a = Theme.CARD.a * 0.65f), 12f)
        val itemH = 34f
        val itemGap = 4f
        var y = rail.y + 8f
        names.forEachIndexed { index, name ->
            if (y + itemH > rail.bottom) return@forEachIndexed
            val b = LayoutBounds(rail.x + 6f, y, rail.width - 12f, itemH)
            val active = index == selectedTab.ordinal
            val hovered = ui.hover(b)
            if (active) {
                ui.card(b, accent.copy(a = 0.16f), 8f)
                ui.ctx.drawShape(LayoutBounds(b.x + 2f, b.y + 7f, 3f, b.height - 14f), ShapeStyle(accent, 1.5f))
            } else if (hovered) {
                ui.card(b, Theme.CARD_HOVER, 8f)
            }
            val label = ui.trim(name, b.width - 22f, 11.5f, if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
            ui.text(label, b.x + 12f, b.y + (b.height - 10.5f) / 2f, 11.5f,
                if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY,
                if (active) Theme.FONT_SEMIBOLD else Theme.FONT_MEDIUM)
            ui.hits += b to { switchTab(index) }
            y += itemH + itemGap
        }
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
                if (active || ui.hover(b)) ui.card(b, if (active) accent else Theme.CARD_HOVER, 8f)
                val label = ui.trim(name, b.width - 10f, 11.5f, Theme.FONT_SEMIBOLD)
                val labelWidth = ui.width(label, 11.5f, Theme.FONT_SEMIBOLD)
                ui.text(label, b.x + (b.width - labelWidth) / 2f, b.y + (b.height - 10f) / 2f, 11.5f,
                    if (active) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
                ui.hits += b to { switchTab(index) }
            }
        }
    }

    private fun isModified(r: Row): Boolean = when (val v = r.value) {
        is BooleanValue -> v.get() != v.default
        is IntValue -> if (r.ctl == Ctl.LANGUAGE) false else v.value != v.default
        is FloatValue -> kotlin.math.abs(v.value - v.default) > 1e-4f
        is ColorValue -> v.value != (v.default and 0xFFFFFF)
        is FontChoice -> v.font.value != v.font.default || (v.smooth != null && v.smooth.get() != v.smooth.default)
        else -> false
    }

    private fun groupModifiedCount(g: Group): Int {
        var count = if (g.toggle && g.owner.enabled != g.owner.enabledByDefault) 1 else 0
        for (section in g.sections) for (r in section.rows) {
            if (isModified(r)) count++
        }
        return count
    }

    private fun groupRowCount(g: Group): Int = g.sections.sumOf { section ->
        section.rows.count { it.show?.invoke() != false }
    }

    private fun supportsRowReset(g: Group, r: Row): Boolean = when (r.key) {
        "posX", "posY", "requestHudWidth", "requestHudHeight", "requestPosX", "requestPosY" -> true
        "scale" -> g.title == "Dynamic Island"
        else -> false
    }

    private fun resetSingleRow(r: Row) {
        commitEdit()
        when (val v = r.value) {
            is BooleanValue -> v.reset()
            is IntValue -> v.reset()
            is FloatValue -> v.reset()
            is ColorValue -> v.reset()
        }
    }

    private fun resetGroup(g: Group) {
        commitEdit()
        closePicker()
        closeFontListNow()
        closeChoiceMenuNow()
        bindingKey = null
        if (g.toggle && g.owner.enabled != g.owner.enabledByDefault) g.owner.enabled = g.owner.enabledByDefault
        for (section in g.sections) for (r in section.rows) {
            when (val v = r.value) {
                is BooleanValue -> v.reset()
                is IntValue -> when (r.ctl) {
                    Ctl.LANGUAGE -> Unit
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
        presetAppliedNotice = TimedNotice(I18n.text("Group reset to defaults"))
    }

    private fun drawGroup(b: LayoutBounds, p: Placed, clip: LayoutBounds) {
        val g = p.g
        val ctx = ui.ctx
        // 整组出现 / 收起时一起淡入淡出（平方：收起时先淡掉，再让出位置）
        val groupAlpha = p.vis * p.vis
        val fadedGroup = groupAlpha < 0.999f
        if (fadedGroup) ctx.pushOpacity(groupAlpha)
        try {
            ui.card(b, Theme.CARD, 14f)
            val selected = highlightedSearch
            if (selected?.group === g && selected.row == null && System.nanoTime() < searchHighlightUntil) {
                ui.card(b.copy(height = headH), accent.copy(a = 0.18f), 10f)
            }
            val x = b.x + 14f
            val iw = b.width - 28f
            val visible = g.show?.invoke() != false
            val modCount = groupModifiedCount(g)
            val open = !g.collapsible || g.key in expandedGroups
            val arrowWidth = if (g.collapsible) 24f else 0f
            val switchWidth = if (g.toggle) ui.switchWidth + 10f else 0f
            val resetLabel = I18n.text("Reset")
            val resetBtnW = if (modCount > 0 && visible) ui.width(resetLabel, 10f, Theme.FONT_MEDIUM) + 14f else 0f
            val resetGap = if (resetBtnW > 0f) 8f else 0f
            val badgeText = if (g.collapsible && !open) {
                if (modCount > 0) I18n.format("%d modified", modCount) else I18n.format("%d items", groupRowCount(g))
            } else ""
            val badgeW = if (badgeText.isNotEmpty()) ui.width(badgeText, 9.5f, Theme.FONT_MEDIUM) + 12f else 0f
            val badgeGap = if (badgeW > 0f) 6f else 0f
            val rightReserved = arrowWidth + switchWidth + resetBtnW + resetGap + badgeW + badgeGap

            val title = ui.trim(I18n.text(g.title), (iw - rightReserved - 3f).coerceAtLeast(0f), 13f, Theme.FONT_SEMIBOLD)
            val titleW = ui.width(title, 13f, Theme.FONT_SEMIBOLD)
            ui.text(title, x, b.y + 15f, 13f, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
            // 有说明（比如“已合并进灵动岛”）时代替副标题，说明这组为什么用不上
            val note = g.note?.invoke()
            val subW = iw - titleW - 8f - rightReserved
            if (subW > 20f) {
                ui.text(ui.trim(I18n.text(note ?: g.sub), subW, 10f), x + titleW + 8f, b.y + 16.5f, 10f,
                    if (note != null) Theme.TEXT_SECONDARY else Theme.TEXT_TERTIARY)
            }
            var rightEdge = b.right - 14f
            if (g.collapsible && visible) {
                val arrow = LayoutBounds(rightEdge - arrowWidth, b.y + 8f, arrowWidth, 24f)
                val header = LayoutBounds(b.x, b.y, (b.width - rightReserved - 14f).coerceAtLeast(0f), headH)
                val action = {
                    if (!expandedGroups.add(g.key)) {
                        expandedGroups.remove(g.key)
                        clearCacheUntil = 0L
                        commitEdit()
                        closeFontListNow()
                        closeChoiceMenuNow()
                        closePicker()
                        stopDrag()
                    }
                    Unit
                }
                if (ui.hover(arrow) || ui.hover(header)) ui.card(arrow, Theme.CARD_HOVER, 7f)
                Theme.drawChevron(ctx, arrow.x + arrow.width / 2f, arrow.y + arrow.height / 2f, 8f,
                    if (open) 90f else 0f, Theme.TEXT_SECONDARY)
                ui.hits += header.intersect(clip) to action
                ui.hits += arrow.intersect(clip) to action
                rightEdge -= arrowWidth + 4f
            }
            if (g.toggle && visible) {
                ui.toggleSwitch(LayoutBounds(rightEdge - ui.switchWidth, b.y + 10f, ui.switchWidth, 20f),
                    g.owner.enabled, clip, key = g.owner, accent = accent) { g.owner.enabled = !g.owner.enabled }
                rightEdge -= ui.switchWidth + 8f
            }
            if (badgeW > 0f) {
                val badgeBox = LayoutBounds(rightEdge - badgeW, b.y + 11f, badgeW, 18f)
                ui.card(badgeBox, if (modCount > 0) accent.copy(a = 0.16f) else Theme.CARD_HOVER, 9f)
                ui.text(badgeText, badgeBox.x + 6f, badgeBox.y + 4.5f, 9.5f,
                    if (modCount > 0) Theme.TEXT_PRIMARY else Theme.TEXT_TERTIARY, Theme.FONT_MEDIUM)
                rightEdge -= badgeW + badgeGap
            }
            if (resetBtnW > 0f) {
                val resetBox = LayoutBounds(rightEdge - resetBtnW, b.y + 10f, resetBtnW, 20f)
                ui.card(resetBox, if (ui.hover(resetBox)) Theme.CARD_HOVER else Theme.CARD, 6f)
                ui.text(resetLabel, resetBox.x + 7f, resetBox.y + 5f, 10f, Theme.TEXT_SECONDARY, Theme.FONT_MEDIUM)
                ui.hits += resetBox.intersect(clip) to { resetGroup(g) }
            }
            if (p.tipH > 0f && g.tip != null) {
                val tipBox = LayoutBounds(x, b.y + headH, iw, 24f)
                ui.card(tipBox, accent.copy(a = 0.10f), 6f)
                ctx.drawShape(LayoutBounds(tipBox.x + 2f, tipBox.y + 5f, 2f, 14f), ShapeStyle(accent, 1f))
                val tipText = ui.trim(I18n.text(g.tip), iw - 18f, 10f)
                ui.text(tipText, tipBox.x + 10f, tipBox.y + 7f, 10f, Theme.TEXT_SECONDARY)
            }
            for (section in p.sections) drawGroupRows(g, section, x, b.y + headH + p.tipH, clip, visible)
        } finally {
            if (fadedGroup) ctx.popOpacity()
        }
    }

    private fun drawGroupRows(g: Group, section: PlacedSection, left: Float, top: Float, clip: LayoutBounds, visible: Boolean) {
        val ctx = ui.ctx
        val x = left + section.x
        val iw = section.width
        var y = top + section.y
        section.section.title?.takeIf { section.heading > 12f }?.let { title ->
            ctx.pushOpacity((section.heading - 12f) / 14f)
            ui.text(ui.trim(I18n.text(title), iw, 11f, Theme.FONT_SEMIBOLD),
                x, y + 7f, 11f, Theme.TEXT_SECONDARY, Theme.FONT_SEMIBOLD)
            ctx.popOpacity()
        }
        y += section.heading
        val groupDim = !g.owner.enabled || g.dim?.invoke() == true
        for (r in section.section.rows) {
            val rv = rowVis[r]?.x ?: 1f
            if (rv < 0.02f) continue
            val rowHeight = rowHeight(r, iw)
            // 依赖的开关 / 整个模块关掉时变暗：渐变过去，不是一下子变
            val dim = groupDim || (r.dep != null && !r.dep.invoke())
            val target = if (dim) 0.4f else 1f
            val alpha = rowFade.getOrPut(r) { Spring(170f, 26f, target) }.tick(target).coerceIn(0.4f, 1f)
            // 展开 / 收起：位置先让出来，字再淡入；还没完全展开的行不接受点击
            val appear = ((rv - 0.4f) / 0.6f).coerceIn(0f, 1f)
            val a = alpha * appear
            if (a > 0.01f) {
                val faded = a < 0.999f
                if (faded) ctx.pushOpacity(a)
                val keep = ui.hits.size
                try {
                    val bounds = LayoutBounds(x, y, iw, rowHeight)
                    if (highlightedSearch?.row === r && System.nanoTime() < searchHighlightUntil) {
                        ui.card(bounds, accent.copy(a = 0.18f), 8f)
                    }
                    ctx.drawShape(bounds.copy(height = 1f), ShapeStyle(Theme.SEPARATOR))
                    drawRow(bounds, r, clip, allowRowReset = supportsRowReset(g, r))
                } finally {
                    if (faded) ctx.popOpacity()
                }
                if (!visible || (g.collapsible && g.key !in expandedGroups) || r.show?.invoke() == false || rv < 0.9f) {
                    while (ui.hits.size > keep) ui.hits.removeAt(ui.hits.size - 1)
                }
            }
            y += rowHeight * rv
        }
    }

    private fun preferredControlWidth(r: Row, width: Float): Float = when (r.ctl) {
            Ctl.TOGGLE -> ui.switchWidth
            Ctl.SLIDER -> 166f
            Ctl.KEY -> (width * 0.4f).coerceIn(130f, 260f)
            Ctl.LANGUAGE -> 142f
            Ctl.COLOR -> 92f
            Ctl.FONT -> 166f
            Ctl.CHOICE -> {
                val labels = choiceLabels[r.key]
                if (labels != null && labels.size <= 3) (width * 0.46f).coerceIn(144f, 240f) else 156f
            }
            Ctl.CACHE -> if (r.value == CacheAction.USAGE) 210f else 144f
            Ctl.BILIBILI -> (width * 0.48f).coerceIn(118f, 250f)
            Ctl.PRESET -> 156f
    }

    private fun rowHeight(r: Row, width: Float): Float {
        if (r.key == "inactiveVolume") {
            return if (width >= preferredControlWidth(r, width) + 76f) 66f else 88f
        }
        return if (width >= preferredControlWidth(r, width) + 76f) rowH else if (r.desc.isEmpty()) 54f else 68f
    }

    private fun drawRow(b: LayoutBounds, r: Row, clip: LayoutBounds, allowRowReset: Boolean = false) {
        val ctlW = preferredControlWidth(r, b.width).coerceAtMost(b.width.coerceAtLeast(0f))
        val stacked = if (r.key == "inactiveVolume") b.height > 66f else b.height > rowH
        val hasIslandPreview = r.key == "islandLayout" || r.key == "islandBackground"
        val forcedLyricPosition = (r.key == "facePlayer" || r.key == "keepAway") &&
            module.lyrics()?.staysOnScreen() == true
        val resetLead = if (allowRowReset) 22f else 0f
        if (allowRowReset) {
            val modified = isModified(r)
            val rb = LayoutBounds(b.x, b.y + 8f, 18f, 18f)
            val hovered = modified && ui.hover(rb)
            ui.ctx.drawShape(rb, ShapeStyle(
                when {
                    hovered -> Theme.CARD_HOVER
                    modified -> Theme.CARD
                    else -> Color(1f, 1f, 1f, 0.03f)
                }, 5f,
            ))
            val iconColor = when {
                hovered -> accent
                modified -> Theme.TEXT_PRIMARY
                else -> Theme.TEXT_TERTIARY.copy(a = 0.35f)
            }
            PlayerIcons.draw(ui.ctx, rowResetIcon, rb.x + rb.width / 2f, rb.y + rb.height / 2f, 10.5f, iconColor)
            if (modified) ui.hits += rb.intersect(clip) to { resetSingleRow(r) }
        }
        val textX = b.x + resetLead
        val textW = ((if (stacked) b.width else b.width - ctlW - 14f) - resetLead -
            (if (hasIslandPreview && (stacked && b.width >= 136f || !stacked && b.width - ctlW >= 144f)) 54f else 0f))
            .coerceAtLeast(0f)
        ui.text(ui.trim(I18n.text(r.label), textW, 12f, Theme.FONT_MEDIUM), textX, b.y + 10f, 12f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
        val descSize = maxOf(9.5f, (9f / ui.scale).coerceAtMost(12f))
        val description = when {
            forcedLyricPosition -> "Required while Stay on screen is enabled"
            r.key == "inactiveVolume" && module.inactiveAutoPause.get() ->
                "Auto-pause is on; turn it off to adjust paused/background volume instead"
            else -> r.desc
        }
        if (description.isNotEmpty()) ui.text(ui.trim(I18n.text(description), textW, descSize),
            textX, b.y + 27f, descSize, Theme.TEXT_TERTIARY)
        val cy = if (stacked) b.bottom - 15f else b.y + b.height / 2f
        val cx = b.right - ctlW
        when (r.ctl) {
            Ctl.TOGGLE -> {
                val v = r.value as BooleanValue
                ui.toggleSwitch(LayoutBounds(cx, cy - 10f, ui.switchWidth, 20f),
                    forcedLyricPosition || v.get(), clip, key = v, enabled = !forcedLyricPosition, accent = accent) { v.toggle() }
            }
            Ctl.SLIDER -> if (r.key == "inactiveVolume") {
                val ap = module.inactiveAutoPause
                val apOn = ap.get()
                val toggleY = if (stacked) b.bottom - 42f else b.y + 8f
                val swBox = LayoutBounds(b.right - ui.switchWidth, toggleY, ui.switchWidth, 20f)
                val apLabel = I18n.text("Auto-pause")
                val apW = ui.width(apLabel, 11f, Theme.FONT_MEDIUM)
                ui.text(apLabel, swBox.x - apW - 8f, toggleY + 10f - 11f * 0.39f - 0.5f, 11f,
                    if (apOn) Theme.TEXT_PRIMARY else Theme.TEXT_SECONDARY, Theme.FONT_MEDIUM)
                ui.toggleSwitch(swBox, apOn, clip, key = ap, enabled = true, accent = accent) { ap.toggle() }
                val sliderCy = if (stacked) b.bottom - 14f else b.bottom - 16f
                if (apOn) {
                    ui.ctx.pushOpacity(0.35f)
                    drawSlider(b, r, clip, cx, sliderCy, enabled = false)
                    ui.ctx.popOpacity()
                } else {
                    drawSlider(b, r, clip, cx, sliderCy, enabled = true)
                }
            } else drawSlider(b, r, clip, cx, cy)
            Ctl.CACHE -> drawCacheButton(r.value as CacheAction, LayoutBounds(cx, cy - 12f, ctlW, 24f), clip)
            Ctl.BILIBILI -> drawBilibiliButton(r.value as BilibiliAction, LayoutBounds(cx, cy - 12f, ctlW, 24f), clip)
            Ctl.PRESET -> drawPresets(r, LayoutBounds(cx, cy - 12f, ctlW, 24f), clip)
            Ctl.KEY -> drawKeyButton(r.value as IntValue, clip, cx, cy, ctlW - 58f)
            Ctl.COLOR -> {
                // 颜色块 + 十六进制值，点一下弹出取色器
                val v = r.value as ColorValue
                val open = picker === v
                val box = LayoutBounds(cx - 4f, cy - 13f, 96f, 26f)
                if (open || ui.hover(box)) ui.card(box, Theme.CARD_HOVER, 7f)
                ui.ctx.drawShape(LayoutBounds(cx, cy - 9f, 18f, 18f), ShapeStyle(rgb(v.value), 6f, 1f, Color(1f, 1f, 1f, 0.35f)))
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
                if (r.key == "islandLayout" || r.key == "islandBackground") drawIslandPreview(r.key, v.value, cx, cy, b, stacked)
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
                listOf("English", "中文").forEachIndexed { i, _ ->
                    val button = LayoutBounds(cx + i * 74f, cy - 12f, 68f, 24f)
                    ui.card(button, if (ui.hover(button) && v.value != i) Theme.CARD_HOVER else Theme.CARD, 7f)
                }
                if (v.value >= 0) ui.card(LayoutBounds(cx + sel * 74f, cy - 12f, 68f, 24f), accent, 7f)
                listOf("English", "中文").forEachIndexed { i, label ->
                    val button = LayoutBounds(cx + i * 74f, cy - 12f, 68f, 24f)
                    ui.text(label, button.x + (button.width - ui.width(label, 11f, Theme.FONT_MEDIUM)) / 2f,
                        cy - 11f * 0.39f - 0.5f, 11f, Theme.TEXT_PRIMARY, Theme.FONT_MEDIUM)
                    ui.hits += button.intersect(clip) to {
                        v.setValue(i)
                        module.applyLanguage()
                    }
                }
            }
        }
    }

    private fun drawIslandPreview(key: String, value: Int, cx: Float, cy: Float, row: LayoutBounds, stacked: Boolean) {
        val material = key == "islandBackground"
        val width = if (!material && value == 1) 37f else 46f
        val height = if (!material && value == 2) 11f else 16f
        val x = if (stacked) row.right - width else cx - width - 8f
        if (x < row.x + 90f) return
        val b = LayoutBounds(x, if (stacked) row.y + 7f else cy - height / 2f, width, height)
        val radius = if (!material && value in listOf(1, 3)) height / 2f else 4f
        if (material) {
            islandPreviewBackdrop.draw(b, Theme.GLASS_WINDOW.copy(radius = radius), HudBackground.entries[value],
                dangomusicce.music.PlaybackView.snapshot().track)
        }
        ui.ctx.drawShape(b, ShapeStyle(Color.TRANSPARENT, radius, 1f, Theme.TEXT_TERTIARY))
        ui.card(LayoutBounds(b.x + 4f, b.y + 3f, height - 6f, height - 6f), Theme.TEXT_SECONDARY.copy(a = 0.30f), 2f)
        ui.card(LayoutBounds(b.x + height + 1f, b.y + height / 2f - 2f, b.width - height - 7f, 2f), Theme.TEXT_SECONDARY, 1f)
        if (!material && value in listOf(0, 3)) {
            ui.card(LayoutBounds(b.x + height + 1f, b.y + height / 2f + 3f, b.width - height - 11f, 1f), Theme.TEXT_TERTIARY, 0.5f)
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
                choiceValue = null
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
            LyricPreset.MINIMAL -> {
                lm.lyricStyle.setValue(1)
                lm.sideGlow.set(false)
                lm.sideGlass.set(false)
                setBool("translation", true)
            }
            LyricPreset.WORLD_GLOW -> {
                lm.lyricStyle.setValue(0)
                setBool("stayOnScreen", true)
                setBool("glow", true)
                setBool("translation", true)
            }
            LyricPreset.COCKPIT_GLASS -> {
                lm.lyricStyle.setValue(1)
                lm.sideGlass.set(true)
                lm.sideGlow.set(true)
                setBool("translation", true)
            }
            LyricPreset.HIDDEN -> {
                lm.lyricStyle.setValue(3)
            }
        }
        lastAppliedPreset = preset
        presetAppliedNotice = TimedNotice(I18n.text("Preset applied"))
    }

    // ---------------------------------------------------------------- 多选下拉菜单（4 项及以上 / 预设）

    private var choiceRow: Row? = null
    private var choiceValue: IntValue? = null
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

    val dropdownOpen: Boolean get() = (fontOpen && fontPanel.contains(ui.mx, ui.my)) || (choiceOpen && choicePanel.contains(ui.mx, ui.my))

    private fun closeChoiceMenuNow() {
        choiceRow = null
        choiceValue = null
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
                val order = choiceOrder[r.key]
                choiceRow = r
                choiceValue = v
                choiceOptions = if (order == null) labels else order.map { labels[it] }
                choiceSelectedIndex = { if (order == null) v.value - v.minRange else order.indexOf(v.value) }
                choiceOnSelect = { idx -> v.setValue(if (order == null) v.minRange + idx else order[idx]) }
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

    private fun debugLyricsGroups(): List<Group> = tabs[Tab.LYRICS.ordinal].map { g ->
        if (g.tip == null) g else Group(g.title, g.sub, g.owner, g.toggle, emptyList(),
            g.show, g.dim, g.note, g.collapsible, g.fullWidth, g.sections, tip = null)
    }

    private fun debugHudGroups(): List<Group> = tabs[Tab.HUD.ordinal].map { group ->
        if (group.title != "Bilibili song requests") {
            if (group.tip == null) group else Group(group.title, group.sub, group.owner, group.toggle, emptyList(),
                group.show, group.dim, group.note, group.collapsible, group.fullWidth, group.sections, tip = null)
        } else {
            val appearance = group.sections.filter { it.title == "Appearance and position" }
            Group(group.title, group.sub, group.owner, group.toggle, emptyList(),
                group.show, group.dim, group.note, collapsible = false,
                sections = appearance.ifEmpty { group.sections }, tip = null)
        }
    }

    /** 左侧调试抽屉内复用现有设置控件（仅歌词或灵动岛/点歌台外观），直接读写同一份配置 */
    fun drawDebugContent(view: LayoutBounds, hudTab: Boolean) {
        if (debugLastHudTab != hudTab) {
            debugLastHudTab = hudTab
            commitEdit()
            stopDrag()
            closeFontListNow()
            closeChoiceMenuNow()
            closePicker()
            resetScroll()
        }
        val groups = if (hudTab) debugHudGroups() else debugLyricsGroups()
        area = view
        val placed = place(groups, view)
        val contentH = placed.maxOfOrNull { it.y + it.h } ?: 0f
        maxScroll = max(0f, contentH + 8f - view.height)
        target = target.coerceIn(0f, maxScroll)
        pos = pos.coerceIn(0f, maxScroll)

        ui.beginClip(view)
        placed.forEachIndexed { index, p ->
            val bounds = LayoutBounds(view.x + p.x, view.y + p.y - pos, p.width, p.h)
            if (p.vis >= 0.02f && bounds.bottom > view.y && bounds.y < view.bottom) {
                ui.itemAnim(index) { drawGroup(bounds, p, view) }
            }
        }
        ui.endClip()

        if (maxScroll > 0f && contentH > 0f) {
            val trackHeight = view.height.coerceAtLeast(0f)
            val th = max(28f, trackHeight * trackHeight / contentH).coerceAtMost(trackHeight)
            val ty = view.y + (trackHeight - th) * (pos / maxScroll)
            ui.ctx.drawShape(LayoutBounds(view.right - 3f, ty, 3f, th), ShapeStyle(Color(1f, 1f, 1f, 0.28f), 1.5f))
        }
        drawResetNotice(view, view.y)
        drawPresetNotice(view, view.y)
        if (picker != null || fontChoice != null || choiceRow != null) ui.mt.flush(ui.scale)
        drawPicker(view)
        drawFontList(view)
        drawChoiceMenu(view)
    }

    private fun drawDebugButton(b: LayoutBounds, label: String) {
        val enabled = canEnterDebugMode()
        val shown = ui.trim(label, b.width - 12f, 11f, Theme.FONT_SEMIBOLD)
        val fill = if (enabled && ui.hover(b)) Theme.CARD_HOVER else Theme.CARD
        ui.card(b, fill, 8f)
        ui.text(shown, b.x + (b.width - ui.width(shown, 11f, Theme.FONT_SEMIBOLD)) / 2f,
            b.y + 12f - 11f * 0.39f - 0.5f, 11f,
            if (enabled) Theme.TEXT_PRIMARY else Theme.TEXT_TERTIARY, Theme.FONT_SEMIBOLD)
        if (enabled) ui.hits += b to { enterDebugMode() }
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

    private fun drawHeaderButton(b: LayoutBounds, label: String, armed: Boolean = false,
                                 enabled: Boolean = true, action: () -> Unit) {
        val shown = ui.trim(label, b.width - 12f, 11f, Theme.FONT_SEMIBOLD)
        ui.card(b, if (armed) RED else if (enabled && ui.hover(b)) Theme.CARD_HOVER else Theme.CARD, 8f)
        ui.text(shown, b.x + (b.width - ui.width(shown, 11f, Theme.FONT_SEMIBOLD)) / 2f,
            b.y + 12f - 11f * 0.39f - 0.5f, 11f,
            if (enabled) Theme.TEXT_PRIMARY else Theme.TEXT_TERTIARY, Theme.FONT_SEMIBOLD)
        if (enabled) ui.hits += b to action
    }

    private fun drawResetButton(b: LayoutBounds, label: String) {
        drawHeaderButton(b, label, armed = System.currentTimeMillis() < resetArmedUntil) {
            if (System.currentTimeMillis() < resetArmedUntil) {
                resetArmedUntil = 0L
                resetAll()
                resetNoticeAt = System.nanoTime()
            } else {
                resetArmedUntil = System.currentTimeMillis() + 3000L
            }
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
        for (tab in tabs) for (g in tab) {
            if (g.toggle && g.owner.enabled != g.owner.enabledByDefault) g.owner.enabled = g.owner.enabledByDefault
            for (section in g.sections) for (r in section.rows) {
                when (val v = r.value) {
                    is BooleanValue -> v.reset()
                    is IntValue -> when (r.ctl) {
                        Ctl.LANGUAGE -> Unit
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
        }
    }

    private fun drawCacheButton(action: CacheAction, b: LayoutBounds, clip: LayoutBounds) {
        if (action == CacheAction.USAGE) {
            val usage = NeteaseDiskCache.usage()
            val status = usage?.let {
                I18n.format("%s / %s · %s files", cacheSize(it.bytes), cacheSize(it.limit), it.fileCount)
            } ?: I18n.text("Reading cache usage…")
            val text = ui.trim(status, b.width, 11f)
            ui.text(text, b.right - ui.width(text, 11f), b.y + 7f, 11f, Theme.TEXT_SECONDARY)
            return
        }
        val clear = action == CacheAction.CLEAR
        val armed = clear && System.nanoTime() < clearCacheUntil
        val busy = clear && clearingCache
        val label = I18n.text(when {
            busy -> "Clearing cache…"
            armed -> "Click again to confirm"
            clear -> "Clear cache"
            else -> "Open folder"
        })
        val shown = ui.trim(label, b.width - 12f, 11f, Theme.FONT_SEMIBOLD)
        ui.card(b, if (armed) RED else if (!busy && ui.hover(b)) Theme.CARD_HOVER else Theme.CARD, 7f)
        ui.text(shown, b.x + (b.width - ui.width(shown, 11f, Theme.FONT_SEMIBOLD)) / 2f, b.y + 7f,
            11f, Theme.TEXT_PRIMARY, Theme.FONT_SEMIBOLD)
        if (busy) return
        ui.hits += b.intersect(clip) to {
            if (!clear) {
                clearCacheUntil = 0L
                openCacheFolder()
            } else if (System.nanoTime() >= clearCacheUntil) {
                clearCacheUntil = System.nanoTime() + 3_000_000_000L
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
        val value = bindingKey ?: return false
        // 左键 / 右键不能绑（绑上以后界面点不了），照常当点击处理
        if (allowedPlayerKey(Keys.mouse(button)) == Keys.NONE) return false
        module.rebindKey(value, Keys.mouse(button), DangoClient.platform.activePlayerKeyModifier())
        bindingKey = null
        return true
    }
}
