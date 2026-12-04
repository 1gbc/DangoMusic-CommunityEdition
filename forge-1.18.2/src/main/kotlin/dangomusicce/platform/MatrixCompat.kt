package dangomusicce.platform

import org.joml.Matrix4f
import org.joml.Matrix4fc
import org.lwjgl.BufferUtils

/** Minecraft 1.18 uses Mojang matrices; CE's modern renderer uses JOML. */
object MatrixCompat {
    private val scratch = ThreadLocal.withInitial { BufferUtils.createFloatBuffer(16) }

    @JvmStatic
    fun fromGame(matrix: com.mojang.math.Matrix4f): Matrix4f {
        val buffer = scratch.get().clear()
        matrix.store(buffer)
        return Matrix4f(buffer)
    }

    @JvmStatic
    fun toGame(matrix: Matrix4fc): com.mojang.math.Matrix4f {
        val buffer = scratch.get().clear()
        matrix.get(buffer)
        return com.mojang.math.Matrix4f().apply { load(buffer) }
    }
}
