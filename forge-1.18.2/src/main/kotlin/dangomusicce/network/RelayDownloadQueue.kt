package dangomusicce.network

import java.util.UUID
import java.util.concurrent.Executor

/** Workers only download; the server thread consumes results and sends packets. */
internal class RelayDownloadQueue(
    private val executor: Executor = Executor { task ->
        Thread(task, "Dango-RelayFetch").apply { isDaemon = true }.start()
    },
) {
    data class Key(val player: UUID, val transfer: Int)
    data class Result(val key: Key, val trackKey: String, val cacheKey: String, val bytes: ByteArray?)
    private class Job(val key: Key, val trackKey: String, val cacheKey: String) {
        var complete = false
        var bytes: ByteArray? = null
    }

    private val jobs = LinkedHashMap<Key, Job>()
    private var running = 0

    @get:Synchronized
    val size: Int get() = jobs.size

    @Synchronized
    fun start(key: Key, trackKey: String, cacheKey: String, limit: Int, download: () -> ByteArray?): Boolean {
        if (jobs.containsKey(key) || jobs.size >= limit || running >= limit) return false
        val job = Job(key, trackKey, cacheKey)
        jobs[key] = job
        running++
        try {
            executor.execute {
                var bytes: ByteArray? = null
                try {
                    bytes = download()
                } catch (_: Exception) {
                    // A failed download is reported on the server thread.
                } finally {
                    synchronized(this) {
                        running--
                        // A canceled request or a previous world's task cannot publish a result.
                        if (jobs[key] === job) {
                            job.bytes = bytes?.takeIf { it.isNotEmpty() }
                            job.complete = true
                        }
                    }
                }
            }
        } catch (error: Exception) {
            jobs.remove(key)
            running--
            return false
        }
        return true
    }

    @Synchronized
    fun drain(): List<Result> {
        val completed = jobs.values.filter { it.complete }
        completed.forEach { jobs.remove(it.key) }
        return completed.map { Result(it.key, it.trackKey, it.cacheKey, it.bytes) }
    }

    @Synchronized
    fun cancel(key: Key) {
        jobs.remove(key)
    }

    @Synchronized
    fun cancelPlayer(player: UUID) {
        jobs.keys.removeIf { it.player == player }
    }

    @Synchronized
    fun clear() {
        jobs.clear()
        // Canceled workers still count until they finish, keeping concurrency bounded.
    }
}
