package dangomusicce.shader

import dangomusicce.ui.Size
import dangomusicce.utils.Color
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL20
import java.nio.FloatBuffer

/** Shared program lifecycle and uniforms. ShaderApi supplies the LWJGL-specific calls. */
abstract class GlShader(
    val vertPath: String,
    val fragPath: String,
) {
    private var programId: Int = 0
    private val uniforms = mutableMapOf<String, Int>()
    private var previous = 0
    private val matrix = BufferUtils.createFloatBuffer(16)

    fun linkProgram() {
        if (programId != 0) return

        programId = ShaderCompiler.link(vertPath, fragPath)
        uniformsFields().forEach {
            getUniformId(it)
        }
    }

    open fun uniformsFields(): Array<String> = emptyArray()

    fun getProgramID(): Int = programId

    fun bind() {
        previous = ShaderApi.beforeBind()
        GL20.glUseProgram(programId)
    }

    fun unbind() {
        ShaderApi.beforeUnbind()
        GL20.glUseProgram(previous)
    }

    private fun getUniformId(name: String): Int =
        uniforms.getOrPut(name) { GL20.glGetUniformLocation(programId, name) }

    protected fun setUniform2f(field: String, a: Float, b: Float) {
        GL20.glUniform2f(getUniformId(field), a, b)
    }

    protected fun setUniform4f(field: String, a: Float, b: Float, c: Float, d: Float) {
        GL20.glUniform4f(getUniformId(field), a, b, c, d)
    }

    protected fun setUniformColor(field: String, color: Color) {
        setUniform4f(field, color.r, color.g, color.b, color.a)
    }

    protected fun setUniform1f(field: String, a: Float) {
        GL20.glUniform1f(getUniformId(field), a)
    }

    protected fun setUniform1i(field: String, a: Int) {
        GL20.glUniform1i(getUniformId(field), a)
    }

    protected fun setUniform4fv(field: String, values: FloatBuffer) {
        val id = getUniformId(field)
        if (id >= 0) ShaderApi.uniform4(id, values)
    }

    protected fun setTransform(transform: ShaderMatrix, screen: Size) {
        matrix.clear()
        ShaderApi.transform(getUniformId("u_Transform"), transform, matrix)
        setUniform2f("u_ScreenSize", screen.width, screen.height)
    }
}
