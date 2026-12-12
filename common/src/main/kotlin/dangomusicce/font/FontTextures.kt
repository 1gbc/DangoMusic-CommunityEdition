package dangomusicce.font

import java.nio.ByteBuffer

/** The client owns texture IDs and GL state. Buffers are direct and consumed before the call returns. */
interface FontTextures {
    fun createPage(size: Int): Int
    fun upload(page: Int, x: Int, y: Int, w: Int, h: Int, rgba: ByteBuffer)
    fun createAtlas(size: Int, coverage: ByteBuffer): Int
    fun delete(texture: Int)
    fun begin(page: Int, dirty: Boolean)
    fun quad(glyph: CjkFont.Glyph, x: Float, y: Float, width: Float, height: Float)
    fun end()
}
