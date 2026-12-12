package dangomusicce

import dangomusicce.gfx.LyricMatrix
import dangomusicce.gfx.WorldLyricCamera
import dangomusicce.music.FlacReader
import dangomusicce.music.NearbyAudioPlayer
import dangomusicce.network.MusicGroups
import java.nio.file.Path
import java.util.UUID
import org.joml.Matrix4f
import org.joml.Vector4f
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CommonRegressionTest {
    private fun snapshot(m: Matrix4f) = LyricMatrix(java.nio.FloatBuffer.wrap(m.get(FloatArray(16))))

    @Test
    fun `multi line placement stays in the frustum after matrix migration`() {
        for (aspect in listOf(9f / 16, 16f / 9, 21f / 9)) {
            for (pitch in listOf(-75f, 0f, 75f)) {
                val view = Matrix4f().rotateZ(0.2f).rotateX(Math.toRadians(pitch.toDouble()).toFloat())
                    .rotateY(2.3f).translate(0.25f, -1.4f, 4f)
                val projection = Matrix4f().perspective(1.2f, aspect, 0.05f, 512f)
                val camera = WorldLyricCamera(snapshot(view), snapshot(projection))
                val pose = camera.place(10f, 0.1f, 16f, -12f, 12f, Float.NaN, true, 0.08f, -0.03f)
                assertNotNull(pose)
                val vp = Matrix4f(projection).mul(view)
                for (x in listOf(-16f, 16f)) {
                    for (y in listOf(-12f, 12f)) {
                        val point = pose!!.point(x, y, 1f)
                        val clip = vp.transform(Vector4f(point.x, point.y, point.z, 1f))
                        assertTrue(clip.w > 0)
                        assertTrue(clip.x / clip.w in -0.941f..-0.049f)
                        assertTrue(clip.y / clip.w in -0.901f..0.901f)
                    }
                }
            }
        }
    }

    @Test
    fun `singular cameras fail without producing invalid geometry`() {
        val camera = WorldLyricCamera(snapshot(Matrix4f().zero()), snapshot(Matrix4f().perspective(1f, 1f, 0.1f, 100f)))
        assertNull(camera.place(10f, 0.1f, 5f, -5f, 5f, Float.NaN, true))
    }

    @Test
    fun `room membership persists and does not leak into another save`(@TempDir directory: Path) {
        val first = directory.resolve("world-a/groups.json").toFile()
        val second = directory.resolve("world-b/groups.json").toFile()
        val owner = UUID.randomUUID()
        val listener = UUID.randomUUID()
        MusicGroups.attach(first)
        assertNull(MusicGroups.create(owner, "Owner", "测试房间", 8))
        assertNull(MusicGroups.join(listener, "Listener", "测试房间", 8))
        val room = MusicGroups.groupsOf(owner).single()
        MusicGroups.setActive(listener, room.id)
        MusicGroups.attach(first)
        assertEquals(room.id, MusicGroups.groupsOf(listener).single().id)
        assertEquals(room.id, MusicGroups.activeOf(listener))
        MusicGroups.attach(second)
        assertTrue(MusicGroups.all().isEmpty())
        assertTrue(MusicGroups.groupsOf(owner).isEmpty())
    }

    @Test
    fun `FLAC reader handles ID3v2 prefix trailing tags and EOF MD5 mismatch while rejecting truncated audio`() {
        fun crc8(data: ByteArray, start: Int, end: Int): Int {
            var v = 0
            for (i in start until end) {
                v = v xor (data[i].toInt() and 0xFF)
                repeat(8) { v = if ((v and 0x80) != 0) ((v shl 1) xor 0x07) and 0xFF else (v shl 1) and 0xFF }
            }
            return v
        }
        fun crc16(data: ByteArray, start: Int, end: Int): Int {
            var v = 0
            for (i in start until end) {
                v = v xor ((data[i].toInt() and 0xFF) shl 8)
                repeat(8) { v = if ((v and 0x8000) != 0) ((v shl 1) xor 0x8005) and 0xFFFF else (v shl 1) and 0xFFFF }
            }
            return v
        }
        fun buildTaggedFlac(declaredSamples: Long, appendTag: Boolean): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            // 14-byte ID3v2 header (10 bytes + 4-byte payload)
            out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 4, 1, 2, 3, 4))
            // fLaC signature + final STREAMINFO metadata block (34 bytes)
            out.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0x80.toByte(), 0, 0, 34))
            val info = ByteArray(34)
            info[0] = 0; info[1] = 16; info[2] = 0; info[3] = 16 // min/max block = 16
            // rate=44100 (20b), channels-1=0 (3b), depth-1=15 (5b), total=declaredSamples (36b)
            val packed = (44100L shl 44) or (0L shl 41) or (15L shl 36) or declaredSamples
            for (i in 0..7) info[10 + i] = ((packed ushr (56 - i * 8)) and 0xFF).toByte()
            for (i in 18..33) info[i] = 0x5A.toByte() // deliberate non-zero mismatched MD5
            out.write(info)
            // Frame: fixed 44100Hz mono 16-bit 16-sample CONSTANT subframe (= 42)
            val frame = ByteArray(11)
            frame[0] = 0xFF.toByte(); frame[1] = 0xF8.toByte()
            frame[2] = 0x69.toByte() // sizeCode=6 (8-bit size-1), rateCode=9 (44100Hz)
            frame[3] = 0x08.toByte() // mono, 16-bit
            frame[4] = 0x00 // sample/frame number 0
            frame[5] = 15   // blocksize - 1
            frame[6] = crc8(frame, 0, 6).toByte()
            frame[7] = 0x00 // padding=0, CONSTANT, no wasted bits
            frame[8] = 0x00; frame[9] = 42 // sample = 42
            val fCrc = crc16(frame, 0, 10)
            out.write(frame, 0, 10)
            out.write((fCrc ushr 8) and 0xFF)
            out.write(fCrc and 0xFF)
            if (appendTag) {
                val id3v1 = ByteArray(128)
                id3v1[0] = 'T'.code.toByte(); id3v1[1] = 'A'.code.toByte(); id3v1[2] = 'G'.code.toByte()
                out.write(id3v1)
            }
            return out.toByteArray()
        }

        val tagged = buildTaggedFlac(16L, appendTag = true)
        val probeCls = Class.forName("dangomusicce.music.Mp3Probe")
        val probeInst = probeCls.getField("INSTANCE").get(null)
        val kind = probeCls.getMethod("kind", ByteArray::class.java).invoke(probeInst, tagged)
        assertEquals("flac", kind)
        FlacReader(tagged).use { reader ->
            val block = reader.readFrame()
            assertNotNull(block)
            assertEquals(16, block!!.samples.size)
            assertEquals(42.toShort(), block.samples[0])
            assertNull(reader.readFrame())
        }

        val truncated = buildTaggedFlac(32L, appendTag = false)
        FlacReader(truncated).use { reader ->
            assertNotNull(reader.readFrame())
            assertThrows(IllegalArgumentException::class.java) { reader.readFrame() }
        }
    }

    @Test
    fun `nearby audio player cancels pending relays on stop`() {
        var cancelCalls = 0
        NearbyAudioPlayer.relay = object : NearbyAudioPlayer.Relay {
            override fun request(trackKey: String, url: String?, timeoutMs: Long): ByteArray? = null
            override fun cancelAll() { cancelCalls++ }
        }
        try {
            NearbyAudioPlayer.stop()
            assertTrue(cancelCalls >= 1)
        } finally {
            NearbyAudioPlayer.relay = null
        }
    }
}
