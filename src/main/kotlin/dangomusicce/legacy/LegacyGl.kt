package dangomusicce.legacy

import dangomusicce.DangoMusic
import dangomusicce.font.FontManager
import dangomusicce.font.LegacyFontTextures
import dangomusicce.font.UiFont
import dangomusicce.shader.ShaderManager

/** 1.7.10 平台层自己的 GL 资源：着色器和菜单字体（第一次游戏 tick 时初始化） */
object LegacyGl {
    val shaderManager by lazy { ShaderManager(DangoMusic.instance.eventManager) }
    val fontManager = FontManager(LegacyFontTextures)
    fun font(path: String): UiFont = fontManager.get(path)

    private var glReady = false

    /** 第一次游戏 tick 时调用（这时 OpenGL 已经可用）：编译着色器、加载字体 */
    fun init() {
        if (glReady) return
        glReady = true

        shaderManager.load()
        fontManager.load()
    }
}
