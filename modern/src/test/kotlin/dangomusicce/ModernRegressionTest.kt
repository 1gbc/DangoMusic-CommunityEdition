package dangomusicce

import dangomusicce.platform.Fixed
import dangomusicce.platform.KeyMap
import dangomusicce.platform.Keys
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
    fun `legacy persisted keyboard bindings round trip through GLFW`() {
        for (key in listOf(Keys.M, Keys.ESCAPE, Keys.RETURN, Keys.SPACE, Keys.TAB,
            Keys.LMENU, 184, 29, 157, 42, 54,
            Keys.UP, Keys.DOWN, Keys.LEFT, Keys.RIGHT)) {
            assertEquals(key, KeyMap.fromGlfw(KeyMap.toGlfw(key)))
        }
    }
}
