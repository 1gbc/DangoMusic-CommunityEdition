package dangomusicce.shader

import dangomusicce.platform.Imm
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL20
import java.nio.FloatBuffer

typealias ShaderMatrix = org.joml.Matrix4f

/** Finish queued vertices before changing programs and restore Minecraft's current program. */
internal object ShaderApi {
    fun bindAttributes(program: Int) {
        GL20.glBindAttribLocation(program, Imm.ATTR_POS, "a_Pos")
        GL20.glBindAttribLocation(program, Imm.ATTR_UV, "a_UV")
    }

    fun beforeBind(): Int {
        Imm.flush()
        return GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
    }

    fun beforeUnbind() = Imm.flush()

    fun source(shader: Int, data: ByteArray) = GL20.glShaderSource(shader, String(data, Charsets.UTF_8))

    fun transform(location: Int, transform: ShaderMatrix, buffer: FloatBuffer) {
        transform.get(buffer)
        GL20.glUniformMatrix4fv(location, false, buffer)
    }

    fun uniform4(location: Int, values: FloatBuffer) = GL20.glUniform4fv(location, values)
}
