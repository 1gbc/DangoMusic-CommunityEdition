package dangomusicce.platform

import dangomusicce.DangoLogger
import dangomusicce.DangoMusic
import dangomusicce.font.FontManager
import dangomusicce.font.ModernFontTextures
import dangomusicce.font.UiFont
import dangomusicce.shader.ShaderManager

/** 高版本平台层自己的 GL 资源：着色器和菜单字体（首次可用时初始化）。 */
object ModernGl {
    val shaderManager by lazy { ShaderManager(DangoMusic.instance.eventManager) }
    val fontManager = FontManager(ModernFontTextures)
    fun font(path: String): UiFont = fontManager.get(path)

    private var glReady = false
    private var glFailed = false

    fun init() {
        if (glReady || glFailed) return

        shaderManager.load()
        fontManager.load()
        glReady = true
    }

    fun ensureReady(): Boolean {
        if (glReady) return true
        if (glFailed) return false
        return try {
            init()
            glReady
        } catch (t: Throwable) {
            glFailed = true
            DangoLogger.error("Dango Music GL init failed: {}", t.toString())
            false
        }
    }
}
