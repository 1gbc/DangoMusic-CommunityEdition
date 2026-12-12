package dangomusicce.shader.impls.ui

import dangomusicce.shader.GlShader
import dangomusicce.shader.ShaderMatrix
import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.Size
import dangomusicce.ui.VectorIcon
import dangomusicce.utils.Color
import org.lwjgl.BufferUtils

class IconShader : GlShader("ui/shape.vert", "ui/icon.frag") {
    private val segments = BufferUtils.createFloatBuffer(VectorIcon.MAX_SEGMENTS * 4)

    override fun uniformsFields() = arrayOf(
        "u_Transform",
        "u_ScreenSize",
        "u_Bounds",
        "u_Color",
        "u_Opacity",
        "u_StrokeWidth",
        "u_Filled",
        "u_SegmentCount",
        "u_Segments[0]",
    )

    fun setup(transform: ShaderMatrix, screen: Size, bounds: LayoutBounds, icon: VectorIcon, color: Color, opacity: Float) {
        setTransform(transform, screen)
        setUniform4f("u_Bounds", bounds.x, bounds.y, bounds.width, bounds.height)
        setUniformColor("u_Color", color)
        setUniform1f("u_Opacity", opacity)
        setUniform1f("u_StrokeWidth", icon.strokeWidth)
        setUniform1i("u_Filled", if (icon.filled) 1 else 0)
        setUniform1i("u_SegmentCount", icon.segments.size / 4)

        segments.clear()
        segments.put(icon.segments)
        segments.flip()
        setUniform4fv("u_Segments[0]", segments)
    }
}
