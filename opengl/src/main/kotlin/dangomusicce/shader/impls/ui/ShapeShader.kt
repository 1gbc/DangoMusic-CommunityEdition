package dangomusicce.shader.impls.ui

import dangomusicce.shader.GlShader
import dangomusicce.shader.ShaderMatrix
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.ShapeStyle
import dangomusicce.ui.Size

class ShapeShader : GlShader(
    "ui/shape.vert",
    "ui/shape.frag",
) {
    override fun uniformsFields(): Array<String> = arrayOf(
        "u_Transform",
        "u_ScreenSize",
        "u_Bounds",
        "u_Radius",
        "u_FillColor",
        "u_FillEndColor",
        "u_ClipBounds",
        "u_ClipRadius",
        "u_BorderWidth",
        "u_BorderColor",
        "u_ShadowColor",
        "u_ShadowSize",
        "u_ShadowOffset",
        "u_ShadowOutside",
        "u_Opacity",
    )

    fun setup(
        mat4: ShaderMatrix,
        screenSize: Size,
        bounds: LayoutBounds,
        style: ShapeStyle,
        opacity: Float,
    ) {
        setTransform(mat4, screenSize)
        setUniform4f("u_Bounds", bounds.x, bounds.y, bounds.width, bounds.height)
        setUniform1f("u_Radius", style.radius)
        setUniformColor("u_FillColor", style.fillColor)
        setUniformColor("u_FillEndColor", style.fillEndColor ?: style.fillColor)
        val clip = style.clipBounds
        setUniform4f("u_ClipBounds", clip?.x ?: 0f, clip?.y ?: 0f, clip?.width ?: 0f, clip?.height ?: 0f)
        setUniform1f("u_ClipRadius", style.clipRadius)
        setUniform1f("u_BorderWidth", style.borderWidth)
        setUniformColor("u_BorderColor", style.borderColor)
        setUniformColor("u_ShadowColor", style.shadow.color)
        setUniform1f("u_ShadowSize", style.shadow.size)
        setUniform2f("u_ShadowOffset", style.shadow.offset.x, style.shadow.offset.y)
        setUniform1f("u_ShadowOutside", if (style.shadow.outside) 1f else 0f)
        setUniform1f("u_Opacity", opacity)
    }
}
