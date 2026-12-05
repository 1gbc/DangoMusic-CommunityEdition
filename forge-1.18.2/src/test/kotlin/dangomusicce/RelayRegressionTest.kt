package dangomusicce

import dangomusicce.multiplayer.NearbyProtocol
import dangomusicce.multiplayer.RelayChunk
import dangomusicce.network.RelayAssembly
import dangomusicce.network.RelayDownloadQueue
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.ArrayDeque
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

class RelayRegressionTest {
    private fun chunk(offset: Int, total: Int, bytes: ByteArray) =
        RelayChunk(1, offset, total, Base64.getEncoder().encodeToString(bytes))

    @Test
    fun `contiguous relay chunks reconstruct exact audio bytes`() {
        val audio = ByteArray(NearbyProtocol.RELAY_CHUNK_BYTES * 2 + 137) { (it % 251).toByte() }
        val assembly = RelayAssembly()
        var result: ByteArray? = null
        for (offset in audio.indices step NearbyProtocol.RELAY_CHUNK_BYTES) {
            result = assembly.append(chunk(offset, audio.size,
                audio.copyOfRange(offset, minOf(offset + NearbyProtocol.RELAY_CHUNK_BYTES, audio.size))))
            if (offset + NearbyProtocol.RELAY_CHUNK_BYTES < audio.size) assertNull(result)
        }
        assertArrayEquals(audio, result)
    }

    @Test
    fun `missing repeated or reordered chunks cannot produce corrupt audio`() {
        for (offset in listOf(-1, 1, 3, Int.MAX_VALUE)) {
            val assembly = RelayAssembly()
            assertNull(assembly.append(chunk(0, 4, byteArrayOf(1, 2))))
            assertThrows(IllegalArgumentException::class.java) {
                assembly.append(chunk(offset, 4, byteArrayOf(3, 4)))
            }
        }
        val repeated = RelayAssembly()
        assertNull(repeated.append(chunk(0, 4, byteArrayOf(1, 2))))
        assertThrows(IllegalArgumentException::class.java) {
            repeated.append(chunk(0, 4, byteArrayOf(1, 2)))
        }
    }

    @Test
    fun `invalid sizes and changed totals are rejected before completion`() {
        for (total in listOf(-1, 0, NearbyProtocol.MAX_RELAY_BYTES + 1, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) {
                RelayAssembly().append(chunk(0, total, byteArrayOf(1)))
            }
        }
        val changed = RelayAssembly()
        assertNull(changed.append(chunk(0, 4, byteArrayOf(1, 2))))
        assertThrows(IllegalArgumentException::class.java) { changed.append(chunk(2, 3, byteArrayOf(3))) }
        assertThrows(IllegalArgumentException::class.java) {
            RelayAssembly().append(chunk(0, 1, byteArrayOf(1, 2)))
        }
    }

    @Test
    fun `empty oversized malformed and missing chunk data are rejected`() {
        for (data in listOf("", "%%%", Base64.getEncoder().encodeToString(ByteArray(NearbyProtocol.RELAY_CHUNK_BYTES + 1)))) {
            assertThrows(IllegalArgumentException::class.java) {
                RelayAssembly().append(RelayChunk(1, 0, 8192, data))
            }
        }
        val fromJson = com.google.gson.Gson().fromJson(
            """{"transferId":1,"index":0,"total":1,"data":null}""", RelayChunk::class.java)
        assertThrows(IllegalArgumentException::class.java) { RelayAssembly().append(fromJson) }
    }

    private class WorkerHarness {
        val tasks = ArrayDeque<Runnable>()
        val queue = RelayDownloadQueue(Executor { tasks.add(it) })
        fun finish() = tasks.removeFirst().run()
    }

    private fun key(id: Int = 1, player: UUID = UUID.randomUUID()) = RelayDownloadQueue.Key(player, id)

    @Test
    fun `canceled download cannot publish after a transfer id is reused`() {
        val worker = WorkerHarness()
        val key = key()
        assertTrue(worker.queue.start(key, "old", "old-url", 2) { byteArrayOf(1) })
        worker.queue.cancel(key)
        assertTrue(worker.queue.start(key, "new", "new-url", 2) { byteArrayOf(2) })
        worker.finish()
        assertTrue(worker.queue.drain().isEmpty())
        worker.finish()
        val result = worker.queue.drain().single()
        assertEquals("new", result.trackKey)
        assertArrayEquals(byteArrayOf(2), result.bytes)
    }

    @Test
    fun `world reset drops both finished and in flight downloads`() {
        val worker = WorkerHarness()
        assertTrue(worker.queue.start(key(), "finished", "url-a", 2) { byteArrayOf(1) })
        assertTrue(worker.queue.start(key(), "pending", "url-b", 2) { byteArrayOf(2) })
        worker.finish()
        worker.queue.clear()
        worker.finish()
        assertEquals(0, worker.queue.size)
        assertTrue(worker.queue.drain().isEmpty())
    }

    @Test
    fun `logout cancels only the leaving listeners downloads`() {
        val worker = WorkerHarness()
        val leaving = UUID.randomUUID()
        val remaining = key()
        assertTrue(worker.queue.start(key(player = leaving), "a", "a", 2) { byteArrayOf(1) })
        assertTrue(worker.queue.start(remaining, "b", "b", 2) { byteArrayOf(2) })
        worker.queue.cancelPlayer(leaving)
        worker.finish()
        worker.finish()
        assertEquals(remaining, worker.queue.drain().single().key)
    }

    @Test
    fun `canceled workers and undelivered results remain inside concurrency limits`() {
        val worker = WorkerHarness()
        val canceled = key()
        assertTrue(worker.queue.start(canceled, "a", "a", 1) { byteArrayOf(1) })
        worker.queue.clear()
        assertFalse(worker.queue.start(key(), "b", "b", 1) { byteArrayOf(2) })
        worker.finish()
        val current = key()
        assertTrue(worker.queue.start(current, "c", "c", 1) { byteArrayOf(3) })
        assertFalse(worker.queue.start(current, "duplicate", "c", 1) { byteArrayOf(4) })
        worker.finish()
        assertFalse(worker.queue.start(key(), "d", "d", 1) { byteArrayOf(5) })
        assertArrayEquals(byteArrayOf(3), worker.queue.drain().single().bytes)
        assertTrue(worker.queue.start(key(), "e", "e", 1) { byteArrayOf(6) })
        worker.finish()
    }

    @Test
    fun `download and executor failures release their slots`() {
        val worker = WorkerHarness()
        assertTrue(worker.queue.start(key(), "a", "a", 1) { throw IllegalStateException("test") })
        worker.finish()
        assertNull(worker.queue.drain().single().bytes)
        assertTrue(worker.queue.start(key(), "b", "b", 1) { byteArrayOf() })
        worker.finish()
        assertNull(worker.queue.drain().single().bytes)
        val rejected = RelayDownloadQueue(Executor { throw RejectedExecutionException("test") })
        repeat(2) {
            assertFalse(rejected.start(key(), "rejected", "", 1) { byteArrayOf(1) })
            assertEquals(0, rejected.size)
        }
    }
}
