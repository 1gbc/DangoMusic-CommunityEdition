package dangomusicce.font

import dangomusicce.service.Service

class FontManager(textures: FontTextures) : Service {
    val cjk = CjkFont(textures)
    private val fonts = listOf(
        "Inter-Regular-cut.ttf",
        "Inter-Medium-cut.ttf",
        "Inter-SemiBold-cut.ttf",
        "InterDisplay-Bold-cut.ttf",
    ).associateWith { UiFont(it, 64f, textures) }

    override fun load() = fonts.values.forEach { it.load() }

    override fun unload() {
        fonts.values.forEach { it.unload() }
        cjk.clearAtlas()
    }

    fun get(path: String) = fonts[path] ?: fonts.values.first()
}
