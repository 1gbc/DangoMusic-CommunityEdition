package dangomusicce.musicui

import dangomusicce.ui.LayoutBounds
import dangomusicce.ui.RenderContext
import dangomusicce.ui.ShadowStyle
import dangomusicce.ui.Theme
import dangomusicce.ui.Vec2
import dangomusicce.utils.Color

/** 播放栏、设置页和侧栏共用的弹窗材质。 */
internal object PopupLook {
    const val ROW_RADIUS = 6f
    private val glass = Theme.GLASS_SIDEBAR.copy(
        radius = 8f,
        bevel = 8f,
        refraction = 6f,
        shadow = ShadowStyle(Color(0f, 0f, 0f, 0.14f), 12f, Vec2(0f, -3f)),
    )

    fun panel(ctx: RenderContext, b: LayoutBounds) {
        ctx.drawGlass(b, glass.copy(radius = kotlin.math.min(glass.radius, b.height / 2f)))
    }

    val selected: Color get() = Color(1f, 1f, 1f, 0.16f)
    val hover: Color get() = Theme.CARD_HOVER
    val divider: Color get() = Color(1f, 1f, 1f, 0.08f)
}
