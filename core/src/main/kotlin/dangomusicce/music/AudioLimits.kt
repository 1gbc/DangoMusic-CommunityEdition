package dangomusicce.music

/**
 * A track is downloaded into memory and decoded from there, so the largest file the player accepts follows the
 * heap the game was started with.
 */
internal object AudioLimits {
    /** The fixed limit from before it followed the heap. Small heaps keep it. */
    const val FLOOR = 64L * 1024 * 1024

    /** [FlacReader] counts its position in bits with an int, which ends just under 256 MiB. */
    const val CEILING = 255L * 1024 * 1024

    /**
     * Three whole tracks can be alive at once: the one playing or loading, the preloaded next one, and a song
     * request being cached. At 1/32 of the heap each they stay under a tenth of it together, which is the share
     * the fixed limit already takes of a 2 GiB heap. Nothing else holds a second copy of a track.
     */
    private const val HEAP_SHARE = 32L

    /**
     * Android launchers report a heap the device may not be able to back, and the system ends the game without
     * an error when it cannot, so the limit stays at the floor there.
     */
    @JvmStatic
    @JvmOverloads
    fun trackBytes(maxHeap: Long, android: Boolean = false): Long =
        if (android) FLOOR else (maxHeap / HEAP_SHARE).coerceIn(FLOOR, CEILING)

    /** The limit of this session, in bytes. */
    val trackBytes: Int by lazy { trackBytes(Runtime.getRuntime().maxMemory(), AndroidRuntime.detected).toInt() }
}

/**
 * How long a download may take. A file up to [AudioLimits.FLOOR] keeps the fixed allowance it always had. A larger
 * one gets more time at the pace that allowance asks of a file at the floor, and once the fixed part is over it has
 * to keep moving, so a transfer that has all but stopped does not wait for the far end of a long allowance.
 */
internal class AudioPace(private val baseNanos: Long, private val startNanos: Long) {
    private var allowance = baseNanos
    private var windowStart = startNanos
    private var windowBytes = 0L

    /** Call when the length is known, and again if the transfer starts over from its first byte. */
    fun expect(totalBytes: Long, nowNanos: Long) {
        val extra = (totalBytes - AudioLimits.FLOOR).coerceAtLeast(0L)
        allowance = baseNanos + extra * 1000L / BYTES_PER_SECOND * (SECOND / 1000L)
        windowStart = nowNanos
        windowBytes = 0L
    }

    /** True once the transfer is out of time or has stalled. */
    fun expired(nowNanos: Long, receivedBytes: Long): Boolean {
        val elapsed = nowNanos - startNanos
        if (elapsed >= allowance) return true
        if (nowNanos - windowStart < WINDOW_NANOS) return false
        val stalled = elapsed > baseNanos && receivedBytes - windowBytes < STALL_BYTES
        windowStart = nowNanos
        windowBytes = receivedBytes
        return stalled
    }

    companion object {
        private const val SECOND = 1_000_000_000L
        /** The old limit in the old allowance: 64 MiB in 75 seconds. */
        const val BYTES_PER_SECOND = AudioLimits.FLOOR / 75L
        const val WINDOW_NANOS = 20L * SECOND
        /** A sixteenth of the pace, over one window. Slower than this is not going to finish. */
        const val STALL_BYTES = BYTES_PER_SECOND / 16L * 20L
    }
}
