package dangomusicce.shader

import org.lwjgl.opengl.GL20
import java.nio.ByteBuffer
import java.nio.FloatBuffer

typealias ShaderMatrix = org.lwjgl.util.vector.Matrix4f

/** LWJGL 2 uses the fixed pipeline's built-in attributes and matrix buffers. */
internal object ShaderApi {
    fun bindAttributes(@Suppress("UNUSED_PARAMETER") program: Int) {}
    fun beforeBind() = 0
    fun beforeUnbind() {}

    fun source(shader: Int, data: ByteArray) {
        val buffer = ByteBuffer.allocateDirect(data.size)
        buffer.put(data)
        buffer.flip()
        GL20.glShaderSource(shader, buffer)
    }

    fun transform(location: Int, transform: ShaderMatrix, buffer: FloatBuffer) {
        transform.store(buffer)
        buffer.flip()
        GL20.glUniformMatrix4(location, false, buffer)
    }

    fun uniform4(location: Int, values: FloatBuffer) = GL20.glUniform4(location, values)
}
