package dangomusicce.font

import java.nio.ByteBuffer
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL30
import dangomusicce.platform.Gl
import dangomusicce.platform.Imm
import org.lwjgl.opengl.GL13

internal object ModernFontTextures : FontTextures {
    override fun createPage(size: Int): Int {
        val prevUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        Gl.activeTexture(GL13.GL_TEXTURE0)
        val prev = Gl.currentTexture()
        val id = try {
            val generated = Gl.genTexture()
            val zero = BufferUtils.createByteBuffer(size * size * 4)
            Gl.withDefaultUnpack {
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, zero)
            }
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 2)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D)
            generated
        } finally {
            Gl.bindTexture(prev)
            if (prevUnit != GL13.GL_TEXTURE0) Gl.activeTexture(prevUnit)
        }
        return id
    }

    override fun upload(page: Int, x: Int, y: Int, w: Int, h: Int, rgba: ByteBuffer) {
        val prevUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        Gl.activeTexture(GL13.GL_TEXTURE0)
        val prevTex = Gl.currentTexture()
        try {
            Gl.bindTexture(page)
            Gl.withDefaultUnpack {
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba)
            }
        } finally {
            Gl.bindTexture(prevTex)
            if (prevUnit != GL13.GL_TEXTURE0) Gl.activeTexture(prevUnit)
        }
    }

    override fun createAtlas(size: Int, coverage: ByteBuffer): Int {
        val prevUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        Gl.activeTexture(GL13.GL_TEXTURE0)
        val prev = Gl.currentTexture()
        try {
            val id = Gl.genTexture()
            Gl.withDefaultUnpack {
                GL11.glTexImage2D(
                    GL11.GL_TEXTURE_2D,
                    0,
                    GL11.GL_RED,
                    size,
                    size,
                    0,
                    GL11.GL_RED,
                    GL11.GL_UNSIGNED_BYTE,
                    coverage,
                )
            }
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
            return id
        } finally {
            Gl.bindTexture(prev)
            if (prevUnit != GL13.GL_TEXTURE0) Gl.activeTexture(prevUnit)
        }
    }

    override fun delete(texture: Int) = Gl.deleteTexture(texture)

    override fun begin(page: Int, dirty: Boolean) {
        Gl.bindTexture(page)
        if (dirty) GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D)
        Imm.begin()
    }

    override fun end() = Imm.endFixed()

    override fun quad(glyph: CjkFont.Glyph, x: Float, y: Float, width: Float, height: Float) {
        Imm.tex(glyph.u0, glyph.v0); Imm.vertex(x, y)
        Imm.tex(glyph.u0, glyph.v1); Imm.vertex(x, y + height)
        Imm.tex(glyph.u1, glyph.v1); Imm.vertex(x + width, y + height)
        Imm.tex(glyph.u1, glyph.v0); Imm.vertex(x + width, y)
    }
}
