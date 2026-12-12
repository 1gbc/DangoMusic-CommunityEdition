package dangomusicce

import com.mojang.blaze3d.vertex.PoseStack
import dangomusicce.platform.DanceRender
import dangomusicce.platform.Fixed
import dangomusicce.platform.GameMatrix
import dangomusicce.platform.GameNormal
import dangomusicce.platform.KeyMap
import dangomusicce.platform.Keys
import dangomusicce.platform.McCompat
import dangomusicce.platform.ModernText
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ModernRegressionTest {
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
    fun `dance restores the original pose and normal on the same stack entry`() {
        val stack = PoseStack()
        stack.scale(0.5f, 2f, 1f)
        val entry = stack.last()
        val pose = GameMatrix(entry.pose())
        val normal = GameNormal(entry.normal())

        DanceRender.squash(stack, 0.8f)
        assertNotEquals(pose, entry.pose())
        assertNotEquals(normal, entry.normal())
        McCompat.restore(entry, pose, normal)

        assertSame(entry, stack.last())
        assertEquals(pose, entry.pose())
        assertEquals(normal, entry.normal())
    }

    @Test
    fun `legacy persisted keyboard bindings round trip through GLFW`() {
        for (key in listOf(Keys.M, Keys.ESCAPE, Keys.RETURN, Keys.SPACE, Keys.TAB,
            Keys.LMENU, 184, 29, 157, 42, 54,
            Keys.UP, Keys.DOWN, Keys.LEFT, Keys.RIGHT)) {
            assertEquals(key, KeyMap.fromGlfw(KeyMap.toGlfw(key)))
        }
    }
}
