package dangomusicce

import dangomusicce.gfx.WorldLyricCamera
import dangomusicce.network.MusicGroups
import dangomusicce.platform.KeyMap
import dangomusicce.platform.Keys
import dangomusicce.platform.MatrixCompat
import dangomusicce.platform.Fixed
import dangomusicce.platform.ModernText
import org.joml.Matrix4f
import org.joml.Vector4f
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

class PortRegressionTest {
    @Test
    fun `Mojang matrices preserve column order and perspective`() {
        val matrices = listOf(
            Matrix4f(),
            Matrix4f().translate(3f, -2f, 7f).rotateXYZ(0.4f, -0.7f, 1.3f).scale(0.5f, 2f, 1f),
            Matrix4f().perspective(1.1f, 16f / 9f, 0.05f, 512f),
        )
        for (matrix in matrices) {
            val game = MatrixCompat.toGame(matrix)
            val restored = MatrixCompat.fromGame(game)
            assertTrue(matrix.equals(restored, 0.00001f))
            val expected = matrix.transform(Vector4f(1f, 2f, -3f, 1f))
            val actual = com.mojang.math.Vector4f(1f, 2f, -3f, 1f)
            actual.transform(game)
            assertEquals(expected.x, actual.x(), 0.00001f)
            assertEquals(expected.y, actual.y(), 0.00001f)
            assertEquals(expected.z, actual.z(), 0.00001f)
            assertEquals(expected.w, actual.w(), 0.00001f)
        }
    }

    @Test
    fun `multi line placement stays in the frustum after matrix migration`() {
        for (aspect in listOf(9f / 16, 16f / 9, 21f / 9)) {
            for (pitch in listOf(-75f, 0f, 75f)) {
                val view = Matrix4f().rotateZ(0.2f).rotateX(Math.toRadians(pitch.toDouble()).toFloat())
                    .rotateY(2.3f).translate(0.25f, -1.4f, 4f)
                val projection = Matrix4f().perspective(1.2f, aspect, 0.05f, 512f)
                val camera = WorldLyricCamera(view, projection)
                val pose = camera.place(10f, 0.1f, 16f, -12f, 12f, Float.NaN, true, 0.08f, -0.03f)
                assertNotNull(pose)
                val vp = Matrix4f(projection).mul(view)
                for (x in listOf(-16f, 16f)) {
                    for (y in listOf(-12f, 12f)) {
                        val point = pose!!.point(x, y, 1f)
                        val clip = vp.transform(Vector4f(point, 1f))
                        assertTrue(clip.w > 0)
                        assertTrue(clip.x / clip.w in -0.941f..-0.049f)
                        assertTrue(clip.y / clip.w in -0.901f..0.901f)
                    }
                }
            }
        }
    }

    @Test
    fun `singular cameras fail without producing invalid geometry`() {
        val camera = WorldLyricCamera(Matrix4f().zero(), Matrix4f().perspective(1f, 1f, 0.1f, 100f))
        assertNull(camera.place(10f, 0.1f, 5f, -5f, 5f, Float.NaN, true))
    }

    @Test
    fun `gravity rain retains upstream physics and extrudes text in local depth`() {
        Class.forName("GravityRainCheck").getMethod("main", Array<String>::class.java)
            .invoke(null, emptyArray<String>())
        Fixed.reset()
        ModernText.push()
        ModernText.translateZ(0.25f)
        assertEquals(0.25f, Fixed.pose.m32(), 0.00001f)
        ModernText.pop()
        assertEquals(0f, Fixed.pose.m32(), 0.00001f)
    }

    @Test
    fun `legacy persisted keyboard bindings round trip through GLFW`() {
        for (key in listOf(Keys.M, Keys.ESCAPE, Keys.RETURN, Keys.SPACE, Keys.TAB,
            Keys.LMENU, 184, 29, 157, 42, 54,
            Keys.UP, Keys.DOWN, Keys.LEFT, Keys.RIGHT)) {
            assertEquals(key, KeyMap.fromGlfw(KeyMap.toGlfw(key)))
        }
    }

    @Test
    fun `room membership persists and does not leak into another save`(@TempDir directory: Path) {
        val first = directory.resolve("world-a/groups.json").toFile()
        val second = directory.resolve("world-b/groups.json").toFile()
        val owner = UUID.randomUUID()
        val listener = UUID.randomUUID()
        MusicGroups.attach(first)
        assertNull(MusicGroups.create(owner, "Owner", "测试房间", 8))
        assertNull(MusicGroups.join(listener, "Listener", "测试房间", 8))
        val room = MusicGroups.groupsOf(owner).single()
        MusicGroups.setActive(listener, room.id)
        MusicGroups.attach(first)
        assertEquals(room.id, MusicGroups.groupsOf(listener).single().id)
        assertEquals(room.id, MusicGroups.activeOf(listener))
        MusicGroups.attach(second)
        assertTrue(MusicGroups.all().isEmpty())
        assertTrue(MusicGroups.groupsOf(owner).isEmpty())
    }
}
