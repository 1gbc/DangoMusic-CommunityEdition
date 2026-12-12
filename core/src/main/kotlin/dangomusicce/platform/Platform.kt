package dangomusicce.platform

import java.nio.file.Path

enum class WallCell { UNLOADED, OPEN, BACKING, BLOCKED, FOLIAGE, WATER }

/**
 * 共用代码需要从游戏拿的东西。每个 Minecraft 版本的平台层各实现一份。
 *
 * 坐标约定：窗口像素，原点在左上角。
 * 按键约定：一律用 [Keys] 里的键码（和 LWJGL 2 相同），平台层负责和游戏自己的键码互相转换。
 */
interface Platform {

    /** 配置、登录凭证、缓存目录（.minecraft/config/dangomusic） */
    val configDir: Path

    /** 当前登录的玩家名 */
    val playerName: String

    /** 游戏语言代码；客户端早期设置尚未创建时返回 null，不能据此保存默认语言。 */
    val languageCode: String?

    // ---------------------------------------------------------------- 窗口 / 输入

    val windowWidth: Int
    val windowHeight: Int

    /** 鼠标位置（窗口像素，左上角为原点） */
    val mouseX: Int
    val mouseY: Int

    fun isMouseDown(button: Int): Boolean

    /** [key] 是 [Keys] 键码 */
    fun isKeyDown(key: Int): Boolean

    /** 设置对象创建后同步原版按键页面和模组内绑定。 */
    fun syncKeyBindings(bindings: Collection<PlayerKeyBinding>) {}

    /** Snapshot of native modifier assignments for settings export. */
    fun exportPlayerKeyBindings(): Map<String, String> = emptyMap()

    /** 按动作查询原版组合键的修饰键，允许不同动作共用同一个主键。 */
    fun isPlayerKeyModifier(keyCode: Int): Boolean = false

    fun activePlayerKeyModifier(): String? = null

    fun playerKeyModifierActive(action: PlayerAction): Boolean = true

    fun playerKeyDisplayName(action: PlayerAction): String? = null

    val ctrlDown: Boolean

    var clipboard: String

    // ---------------------------------------------------------------- 游戏状态

    /** 在游戏画面里：世界已加载，并且没有打开任何界面 */
    val inGame: Boolean

    /** Both a level and the local player exist, including while a screen is open. */
    val inWorld: Boolean get() = inGame

    /** The dedicated HUD input screen may remain open while draining a release event. */
    val hudPointerOpen: Boolean get() = false
    val hudPointerActive: Boolean get() = false

    /** 原版主菜单（或其子类）；其他界面不接管播放器打开键。 */
    val inMainMenu: Boolean get() = false

    /** 单机暂停（按 Esc）或游戏窗口退到后台：用于自动压低/静音播放音量。 */
    val playbackDucked: Boolean get() = false

    /** 聊天栏开着 */
    val chatOpen: Boolean

    /** Whether the player has hidden the vanilla HUD with F1. */
    val hudHidden: Boolean get() = false

    /** 原版 GUI 缩放倍数（设置里的"界面尺寸"实际生效的值） */
    val guiScale: Int

    val fps: Int

    /** 设置里的视野（FOV，竖直方向，角度） */
    val fov: Float

    /** 到服务器的延迟（毫秒）；单人游戏或拿不到时是 0 */
    val pingMs: Int

    /** 玩家眼睛的位置和朝向；不在世界里时是 null */
    val player: PlayerPose?

    /** 玩家所在维度；用于远端歌词投影的同维度判断。 */
    val dimension: Int get() = 0

    /** Identity of the current world, or null when no world is loaded. */
    val wallWorldToken: Any? get() = null

    /** Query loaded wall geometry on the game thread. */
    fun wallCell(x: Int, y: Int, z: Int): WallCell = WallCell.UNLOADED

    /** 天黑的程度（原版的 sky darken：0 = 白天，11 = 半夜，下雨也会变暗）；不在世界里时是 null */
    val skyDarken: Int? get() = null

    /** 玩家周围的环境（环境音效用）；不在世界里时是 null。在游戏线程上调用 */
    val environment: ListenerEnvironment? get() = null

    /**
     * 这一格的方块吸音多少（环境音效的房间回声用）：0 = 全反射（石头），1 = 全吸收；
     * 声音能直接穿过去的（空气、水、花草、火把）返回 -1。在游戏线程上调用
     */
    fun soundAbsorption(x: Int, y: Int, z: Int): Float = -1f

    /**
     * 从 (x0,y0,z0) 看向 (x1,y1,z1)：线段上第一个有碰撞箱的方块挡在多远处（0..1，占整段的比例），
     * 没挡住返回 1。花草、火把这类没有碰撞箱的方块不算；树叶、玻璃算。在渲染线程上调用
     */
    fun clearFraction(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double): Double = 1.0

    // ---------------------------------------------------------------- 界面

    /** 仅在本地聊天栏显示提示；世界未就绪时返回 false，不能向服务器发送聊天消息。 */
    fun showChatMessage(message: String, copyText: String = "", copyHint: String = ""): Boolean = false

    /** 打开内置播放器 */
    fun openMusicScreen()

    // ---------------------------------------------------------------- 声音

    /**
     * 用游戏自己的声音系统（OpenAL）放歌：Java Sound 用不了（安卓等）时用。
     * 声音是 16 位有符号小端 PCM；打不开返回 null。
     */
    fun openAudioOutput(sampleRate: Int, channels: Int): dangomusicce.music.AudioOutput? = null

    /** [openAudioOutput] 能不能用（设置里要不要显示"音频输出"） */
    val hasGameAudio: Boolean get() = false
}

/**
 * 玩家周围的环境。
 * @param underwater 眼睛在水里
 * @param skyVisible 头顶能看到天空
 * @param enclosure  周围多闭塞：从眼睛往各个方向看几格，碰到方块的比例 0..1
 * @param rain       0 = 没下雨，0.5 = 下雨，1 = 打雷（只算玩家所在位置真的在下雨时）
 */
class ListenerEnvironment(
    val underwater: Boolean,
    val skyVisible: Boolean,
    val enclosure: Float,
    val rain: Float,
)

/** yaw / pitch 和原版一致（角度） */
class PlayerPose(
    val eyeX: Double,
    val eyeY: Double,
    val eyeZ: Double,
    val yaw: Float,
    val pitch: Float,
)
