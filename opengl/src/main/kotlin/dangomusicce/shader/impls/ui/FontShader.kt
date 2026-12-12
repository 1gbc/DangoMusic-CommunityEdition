package dangomusicce.shader.impls.ui

import dangomusicce.shader.GlShader
import dangomusicce.shader.ShaderMatrix
import dangomusicce.ui.Size
import dangomusicce.utils.Color

class FontShader : GlShader(
    "ui/font.vert",
    "ui/font.frag",
) {
    override fun uniformsFields(): Array<String> = arrayOf(
        "u_Transform",
        "u_ScreenSize",
        "u_Font",
        "u_Color",
        "u_Opacity",
    )

    fun setup(mat4: ShaderMatrix, screenSize: Size, color: Color, opacity: Float) {
        setTransform(mat4, screenSize)
        setUniform1i("u_Font", 0)
        setUniformColor("u_Color", color)
        setUniform1f("u_Opacity", opacity)
    }
}
