package dangomusicce

import dangomusicce.gfx.ContrastPass
import dangomusicce.gfx.Gfx
import dangomusicce.gfx.GlowPass
import dangomusicce.gfx.ViewAngles
import dangomusicce.gfx.WorldView
import dangomusicce.gfx.drawFloatingLyrics
import dangomusicce.lyrics.LyricObstacle
import dangomusicce.lyrics.WallClearQuery
import dangomusicce.lyrics.WallVec3
import dangomusicce.lyrics.clearerLyricSpot
import dangomusicce.module.impls.music.LyricsModule
import dangomusicce.platform.PlayerPose
import java.lang.reflect.Proxy
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FloatingLyricsTest {
    private val original = ViewAngles(20f, -6f)
    private fun pick(actors: List<LyricObstacle> = emptyList(), query: WallClearQuery) = clearerLyricSpot(
        original, PlayerPose(0.0, 0.0, 0.0, 0f, 0f), WallVec3(0.0, 0.0, -4.0),
        10.0, 1.2, -0.45, 0.8, 25.0, 70.0, actors, query,
    )

    @Test
    fun `new lyrics keep a free direction and do not move toward a solid wall`() {
        var calls = 0
        val free = pick { _, _, z, _, _, _ ->
            assertEquals(-4.0, z) // third person camera, not player eyes
            calls++
            1.0
        }
        assertEquals(original, free)
        assertEquals(5, calls)
        assertEquals(original, pick { _, _, _, _, _, _ -> 0.5 })
    }

    @Test
    fun `a new line can look over a low obstacle or use the opposite side`() {
        val lifted = pick { _, _, _, _, y, _ -> if (y > 1.5) 1.0 else 0.2 }
        assertEquals(original.yaw, lifted.yaw)
        assertTrue(lifted.pitch in -30f..-10f)
        val across = pick { _, _, _, x, _, _ -> if (x > 0) 1.0 else 0.2 }
        assertTrue(across.yaw in -25f..-1f)
        assertEquals(original.pitch, across.pitch)
    }

    @Test
    fun `a creature in the first spot changes placement without affecting a clear line`() {
        val cow = LyricObstacle(-2.4, -0.4, 3.0, -1.2, 1.25, 4.0)
        val behindCamera = LyricObstacle(-1.0, -0.5, -6.0, 1.0, 1.0, -5.0)
        assertNotEquals(original, pick(listOf(cow)) { _, _, _, _, _, _ -> 1.0 })
        assertEquals(original, pick(listOf(behindCamera)) { _, _, _, _, _, _ -> 1.0 })
    }

    @Test
    fun `occlusion is local and on by default and never falls back to an overlay`() {
        assertTrue(LyricsModule().worldOcclusion.get())
        val events = mutableListOf<String>()
        fun <T> stub(type: Class<T>, handler: (String, Array<out Any?>?) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                handler(method.name, args)
            })
        var supported = true
        var sceneDepth = true
        val world = stub(WorldView::class.java) { name, args ->
            when (name) {
                "beginDepthTested" -> { events += "depth:${args!![0]}"; sceneDepth }
                "begin" -> { events += "overlay"; null }
                "resync" -> null
                else -> error(name)
            }
        }
        val glow = stub(GlowPass::class.java) { name, args ->
            when (name) {
                "getAvailable" -> true
                "beginDepthTested" -> { events += "mask:${args!![0]}"; supported }
                "begin" -> { events += "mask"; true }
                "end" -> { events += "light"; null }
                else -> error(name)
            }
        }
        val contrast = stub(ContrastPass::class.java) { name, _ ->
            events += "contrast:$name"
            supported
        }
        val gfx = stub(Gfx::class.java) { name, _ -> when (name) {
            "getWorld" -> world
            "getGlow" -> glow
            "getContrast" -> contrast
            else -> error(name)
        } }
        fun draw(occlude: Boolean) {
            events.clear()
            gfx.drawFloatingLyrics(occlude, 12f, 1f, true) { events += if (it) "glow" else "text" }
        }
        draw(true)
        assertEquals(listOf("mask:true", "depth:true", "glow", "light", "contrast:beginDepthTested",
            "depth:false", "text", "contrast:end"), events)
        supported = false
        draw(true)
        assertEquals(listOf("mask:true", "contrast:beginDepthTested", "depth:false", "text"), events)
        sceneDepth = false
        draw(true)
        assertFalse("text" in events || "overlay" in events)
        draw(false)
        assertEquals(listOf("mask", "overlay", "glow", "light", "contrast:begin", "overlay", "text"), events)
    }
}
