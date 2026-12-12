package dangomusicce.shader.impls.ui

import dangomusicce.shader.GlShader
import dangomusicce.shader.ShaderMatrix
import dangomusicce.ui.GlassStyle
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.Size

class GlassShader : GlShader(
    "ui/glass.vert",
    "ui/glass.frag",
) {
    override fun uniformsFields(): Array<String> = arrayOf(
        "u_Transform",
        "u_ScreenSize",
        "u_Bounds",
        "u_Radius",
        "u_Soft",
        "u_Frost",
        "u_FrostMix",
        "u_Tint",
        "u_MaxLuma",
        "u_Saturation",
        "u_Refraction",
        "u_Bevel",
        "u_Dispersion",
        "u_Highlight",
        "u_EdgeWidth",
        "u_Opacity",
    )

    fun setup(
        mat4: ShaderMatrix,
        screenSize: Size,
        bounds: LayoutBounds,
        style: GlassStyle,
        opacity: Float,
    ) {
        setTransform(mat4, screenSize)
        setUniform4f("u_Bounds", bounds.x, bounds.y, bounds.width, bounds.height)
        setUniform1f("u_Radius", style.radius)
        setUniform1i("u_Soft", 0)
        setUniform1i("u_Frost", 1)
        setUniform1f("u_FrostMix", style.frost)
        setUniformColor("u_Tint", style.tint)
        setUniform1f("u_MaxLuma", style.maxLuma)
        setUniform1f("u_Saturation", style.saturation)
        setUniform1f("u_Refraction", style.refraction)
        setUniform1f("u_Bevel", style.bevel)
        setUniform1f("u_Dispersion", style.dispersion)
        setUniform1f("u_Highlight", style.highlight)
        setUniform1f("u_EdgeWidth", style.edgeWidth)
        setUniform1f("u_Opacity", opacity)
    }
}
