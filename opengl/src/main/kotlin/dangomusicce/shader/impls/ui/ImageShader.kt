package dangomusicce.shader.impls.ui

import dangomusicce.shader.GlShader
import dangomusicce.shader.ShaderMatrix
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.Size

class ImageShader : GlShader(
    "ui/image.vert",
    "ui/image.frag",
) {
    override fun uniformsFields(): Array<String> = arrayOf(
        "u_Transform",
        "u_ScreenSize",
        "u_Texture",
        "u_Opacity",
        "u_Bounds",
        "u_Radius",
        "u_FlowPhase",
        "u_CaptionShade",
        "u_OccluderCount",
        "u_OccluderRadiusRatio",
        "u_Brightness",
        "u_Placeholder",
        "u_HorizontalBlur",
    ) + Array(12) { "u_Occluders[$it]" }

    fun setup(
        mat4: ShaderMatrix,
        screenSize: Size,
        opacity: Float,
        bounds: LayoutBounds,
        radius: Float,
        phase: Float,
        captionShade: Float,
        occluders: List<LayoutBounds> = emptyList(),
        brightness: Float = 1f,
        placeholder: Boolean = false,
        horizontalBlur: Float = 0f,
    ) {
        val occluderCount = minOf(12, occluders.size)
        setUniform1i("u_OccluderCount", occluderCount)
        setUniform1f("u_HorizontalBlur", horizontalBlur)
        setUniform1f("u_OccluderRadiusRatio", radius / bounds.width.coerceAtLeast(1f))
        setUniform1f("u_Brightness", brightness)
        setUniform1f("u_Placeholder", if (placeholder) 1f else 0f)
        for (index in 0 until occluderCount) {
            val box = occluders[index]
            setUniform4f("u_Occluders[$index]", box.x, box.y, box.width, box.height)
        }
        setTransform(mat4, screenSize)
        setUniform1i("u_Texture", 0)
        setUniform1f("u_Opacity", opacity)
        setUniform4f("u_Bounds", bounds.x, bounds.y, bounds.width, bounds.height)
        setUniform1f("u_Radius", radius)
        setUniform1f("u_FlowPhase", phase)
        setUniform1f("u_CaptionShade", captionShade)
    }
}
