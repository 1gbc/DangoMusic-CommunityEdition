package dangomusicce.shader

import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL21
import org.lwjgl.opengl.GL30
import java.nio.ByteBuffer
import java.nio.IntBuffer

/** A private depth attachment. Never share writable depth or stencil storage with the game. */
internal class LyricDepth {
    companion object {
        /** Default and custom framebuffers have different attachment names in a core context. */
        fun hasDepth(recordGlowDepth: Boolean): Boolean {
            val target = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
            if (target == 0 && recordGlowDepth) return false
            val attachment = if (target == 0) GL11.GL_DEPTH else GL30.GL_DEPTH_ATTACHMENT
            return GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_DRAW_FRAMEBUFFER, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE,
            ) != GL11.GL_NONE
        }
    }

    private var texture = 0
    private var width = 0
    private var height = 0
    private var format = 0

    fun release() {
        if (texture != 0) GL11.glDeleteTextures(texture)
        texture = 0
    }

    /** The mask must already be bound for drawing. Depth blits require matching source and target formats. */
    fun copyFrom(scene: Int, viewport: IntBuffer, w: Int, h: Int): Boolean {
        val read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
        val scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, scene)
            val source = sourceFormat(scene) ?: return false
            if (texture == 0 || width != w || height != h || format != source) {
                allocate(w, h, source)
            }
            GL30.glFramebufferTexture2D(
                GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, texture, 0,
            )
            if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return false
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST)
            val x = viewport[0]
            val y = viewport[1]
            GL30.glBlitFramebuffer(x, y, x + viewport[2], y + viewport[3], 0, 0, w, h,
                GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST)
            return GL11.glGetError() == GL11.GL_NO_ERROR
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read)
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST)
        }
    }

    private fun sourceFormat(scene: Int): Int? {
        val depth = if (scene == 0) GL11.GL_DEPTH else GL30.GL_DEPTH_ATTACHMENT
        val stencil = if (scene == 0) GL11.GL_STENCIL else GL30.GL_STENCIL_ATTACHMENT
        fun get(attachment: Int, key: Int) = GL30.glGetFramebufferAttachmentParameteri(
            GL30.GL_READ_FRAMEBUFFER, attachment, key,
        )
        if (get(depth, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL11.GL_NONE) return null
        val packed = get(stencil, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) != GL11.GL_NONE
        return when (get(depth, GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE)) {
            16 -> GL14.GL_DEPTH_COMPONENT16
            24 -> if (packed) GL30.GL_DEPTH24_STENCIL8 else GL14.GL_DEPTH_COMPONENT24
            32 -> when {
                packed -> GL30.GL_DEPTH32F_STENCIL8
                get(depth, GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE) == GL11.GL_FLOAT -> GL30.GL_DEPTH_COMPONENT32F
                else -> GL14.GL_DEPTH_COMPONENT32
            }
            else -> null
        }
    }

    private fun allocate(w: Int, h: Int, internal: Int) {
        val previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        val unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING)
        try {
            if (texture == 0) texture = GL11.glGenTextures()
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE)
            val packed = internal == GL30.GL_DEPTH24_STENCIL8 || internal == GL30.GL_DEPTH32F_STENCIL8
            val type = when (internal) {
                GL30.GL_DEPTH24_STENCIL8 -> GL30.GL_UNSIGNED_INT_24_8
                GL30.GL_DEPTH32F_STENCIL8 -> GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
                else -> GL11.GL_FLOAT
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0)
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, w, h, 0,
                if (packed) GL30.GL_DEPTH_STENCIL else GL11.GL_DEPTH_COMPONENT, type, null as ByteBuffer?)
            width = w
            height = h
            format = internal
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous)
        }
    }

    /** The first blur level packs light-weighted inverse depth into its otherwise unused alpha. */
    fun downsample(program: Int, recordDepth: Boolean, draw: () -> Unit) {
        val record = GL20.glGetUniformLocation(program, "recordDepth")
        GL20.glUniform1i(record, if (recordDepth) 1 else 0)
        if (!recordDepth) return draw()
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "glyphDepth"), 1)
        GL13.glActiveTexture(GL13.GL_TEXTURE1)
        val oldTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture)
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
        try {
            draw()
        } finally {
            GL13.glActiveTexture(GL13.GL_TEXTURE1)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, oldTexture)
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            GL20.glUniform1i(record, 0)
        }
    }
}
