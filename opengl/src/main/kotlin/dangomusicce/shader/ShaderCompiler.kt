package dangomusicce.shader

import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL20

/** All shader programs use the same resource path, attribute bindings and error handling. */
internal object ShaderCompiler {
    fun link(vertex: String, fragment: String): Int {
        val vs = compile(vertex, GL20.GL_VERTEX_SHADER)
        try {
            val fs = compile(fragment, GL20.GL_FRAGMENT_SHADER)
            try {
                val program = GL20.glCreateProgram()
                try {
                    GL20.glAttachShader(program, vs)
                    GL20.glAttachShader(program, fs)
                    ShaderApi.bindAttributes(program)
                    GL20.glLinkProgram(program)
                    if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                        val log = GL20.glGetProgramInfoLog(program, 4096)
                        error("Shader program linking failed ($vertex, $fragment): $log")
                    }
                    return program
                } catch (failure: Throwable) {
                    GL20.glDeleteProgram(program)
                    throw failure
                }
            } finally {
                GL20.glDeleteShader(fs)
            }
        } finally {
            GL20.glDeleteShader(vs)
        }
    }

    private fun compile(path: String, type: Int): Int {
        val source = javaClass.getResourceAsStream("/assets/dangomusicce/shaders/$path")
            ?.use { it.readBytes() } ?: error("Shader resource is missing: $path")
        val shader = GL20.glCreateShader(type)
        try {
            ShaderApi.source(shader, source)
            GL20.glCompileShader(shader)
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
                val log = GL20.glGetShaderInfoLog(shader, 4096)
                error("Shader compilation failed ($path): $log")
            }
            return shader
        } catch (failure: Throwable) {
            GL20.glDeleteShader(shader)
            throw failure
        }
    }
}

/** These effects link lazily so unsupported framebuffers can fall back to plain lyrics. */
internal enum class LyricProgram(private val fragment: String) {
    CONTRAST("lyrics/contrast.frag"),
    DOWN("lyrics/down.frag"),
    UP("lyrics/up.frag"),
    COPY("quad.frag"),
    GLOW("lyrics/glow.frag"),
    GLASS("lyrics/glass_text.frag");

    fun link(): Int = ShaderCompiler.link("quad.vert", fragment)
}
