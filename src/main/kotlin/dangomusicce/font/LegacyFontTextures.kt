package dangomusicce.font

import java.nio.ByteBuffer
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL30
import org.lwjgl.opengl.EXTFramebufferObject
import org.lwjgl.opengl.GLContext

internal object LegacyFontTextures : FontTextures {
    private val canMipmap: Boolean by lazy {
        val caps = GLContext.getCapabilities()
        caps.OpenGL30 || caps.GL_EXT_framebuffer_object
    }

    private fun genMipmap() {
        if (GLContext.getCapabilities().OpenGL30) GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D)
        else EXTFramebufferObject.glGenerateMipmapEXT(GL11.GL_TEXTURE_2D)
    }

    override fun createPage(size: Int): Int {
        val prev = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        val id = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id)
        // 白色 RGB + 字形透明度：不管当前的纹理环境是什么模式，颜色都由顶点颜色决定，不会变黑
        val zero = BufferUtils.createByteBuffer(size * size * 4)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size, size, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, zero)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
        if (canMipmap) {
            // 缩小显示时用多级纹理，字不会发虚闪烁；只到第 2 级，避免相邻字形串色
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 2)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR)
            genMipmap()
        } else {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR)
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prev)
        return id
    }

    override fun upload(page: Int, x: Int, y: Int, w: Int, h: Int, rgba: ByteBuffer) {
        val prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        val prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT)
        val prevRow = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH)
        try {
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1)
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, page)
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba)
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex)
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign)
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRow)
        }
    }

    override fun createAtlas(size: Int, coverage: ByteBuffer): Int {
        val previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        val id = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id)
        GL11.glTexImage2D(
            GL11.GL_TEXTURE_2D,
            0,
            GL11.GL_RED,
            size,
            size,
            0,
            GL11.GL_RED,
            GL11.GL_UNSIGNED_BYTE,
            coverage
        )
        // 图集是 64px，UI 常以 11~16px 绘制，用 mipmap 避免缩小时的锯齿和闪烁
        if (canMipmap) genMipmap()
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
            if (canMipmap) GL11.GL_LINEAR_MIPMAP_LINEAR else GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous)
        return id
    }

    override fun delete(texture: Int) = GL11.glDeleteTextures(texture)

    override fun begin(page: Int, dirty: Boolean) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, page)
        if (dirty && canMipmap) genMipmap()
        GL11.glBegin(GL11.GL_QUADS)
    }

    override fun end() = GL11.glEnd()

    override fun quad(glyph: CjkFont.Glyph, x: Float, y: Float, width: Float, height: Float) {
        GL11.glTexCoord2f(glyph.u0, glyph.v0); GL11.glVertex2f(x, y)
        GL11.glTexCoord2f(glyph.u0, glyph.v1); GL11.glVertex2f(x, y + height)
        GL11.glTexCoord2f(glyph.u1, glyph.v1); GL11.glVertex2f(x + width, y + height)
        GL11.glTexCoord2f(glyph.u1, glyph.v0); GL11.glVertex2f(x + width, y)
    }
}
