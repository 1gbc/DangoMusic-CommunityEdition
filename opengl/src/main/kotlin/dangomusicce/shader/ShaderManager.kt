package dangomusicce.shader

import dangomusicce.DangoLogger
import dangomusicce.event.EventManager
import dangomusicce.events.ShadersLinkedEvent
import dangomusicce.service.Registry
import dangomusicce.service.Service
import dangomusicce.shader.impls.QuadShader
import dangomusicce.shader.impls.ui.FontShader
import dangomusicce.shader.impls.ui.GlassBlurShader
import dangomusicce.shader.impls.ui.GlassShader
import dangomusicce.shader.impls.ui.IconShader
import dangomusicce.shader.impls.ui.ImageShader
import dangomusicce.shader.impls.ui.ShapeShader

class ShaderManager(
    private val eventManager: EventManager,
) : Service, Registry<GlShader> {
    companion object {
        @JvmStatic
        fun defaultPrograms(): List<GlShader> = listOf(
            QuadShader(), ShapeShader(), IconShader(), FontShader(), ImageShader(), GlassShader(), GlassBlurShader(),
        )
    }

    private val store = defaultPrograms().toMutableList()

    override fun register(item: GlShader) {
        store.add(item)
    }

    override fun unregister(item: GlShader) {
        store.remove(item)
    }

    inline fun <reified T : GlShader> get(): T = get(T::class.java)

    fun <T : GlShader> get(clazz: Class<T>): T {
        val shader = store.firstOrNull { clazz.isInstance(it) }
            ?: throw IllegalStateException("Shader not registered: ${clazz.name}")
        return clazz.cast(shader)
    }

    override fun load() {
        for (shader in store) {
            shader.linkProgram()
            DangoLogger.info("Shader linked: ${shader.javaClass.name}")
        }
        eventManager.callEvent(ShadersLinkedEvent)
    }

    override fun unload() {}
}
