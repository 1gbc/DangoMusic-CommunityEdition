package dangomusicce

import dangomusicce.platform.MatrixCompat
import org.joml.Matrix4f
import org.joml.Vector4f
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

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
}
