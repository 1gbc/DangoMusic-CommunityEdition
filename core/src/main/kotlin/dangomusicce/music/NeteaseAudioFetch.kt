package dangomusicce.music

import dangomusicce.DangoLogger
import java.util.concurrent.CancellationException

/** A media server answered the download with an HTTP error. */
internal class AudioHttpFailure(val code: Int, val host: String, message: String) : SourceAccessException(message)

/** The media server, or the bytes actually read, exceeded the size allowed for this track. */
internal class AudioSizeFailure(val bytes: Long, val limit: Long) : SourceAccessException("网易云音源超过下载大小限制。")

/**
 * One track's audio: from the disk cache when that can serve the request, from NetEase otherwise.
 *
 * A cached file below the requested tier is usually still the best there is, because the account or the track
 * goes no higher. It is kept, and NetEase is only asked whether something better exists now. The audio is
 * downloaded again only when it does, and the cached file plays whenever that question cannot be answered.
 */
internal class NeteaseAudioFetch @JvmOverloads constructor(
    private val source: Source,
    private val limit: Int = AudioLimits.trackBytes,
    private val rechecks: Rechecks = Rechecks.shared,
) {
    interface Source {
        /** The best stream at or below [tier], walking all the way down. */
        fun resolve(tier: NeteaseQuality): NeteaseApi.SongUrl?

        /** Only the tiers above [cached], answered quickly or not at all. */
        fun better(tier: NeteaseQuality, cached: NeteaseQuality?): NeteasePlayback.Found

        fun download(url: NeteaseApi.SongUrl): ByteArray?
    }

    class Why @JvmOverloads constructor(val reason: NeteaseFallback, val skippedBytes: Long = 0L, val limitBytes: Long = 0L)

    /** Recent answers, so that replaying a cached track does not ask NetEase every time. */
    class Rechecks @JvmOverloads constructor(private val clock: () -> Long = System::currentTimeMillis) {
        private class Answer(val why: Why, val until: Long)

        private val answers = object : LinkedHashMap<String, Answer>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Answer>?) = size > 512
        }
        private var pausedUntil = 0L

        @Synchronized fun recent(slot: String): Why? = answers[slot]?.takeIf { clock() < it.until }?.why

        @Synchronized fun settle(slot: String, why: Why, millis: Long) {
            answers[slot] = Answer(why, clock() + millis)
        }

        /** While paused no track is checked: the service did not answer the last time it was asked. */
        @Synchronized fun paused(): Boolean = clock() < pausedUntil

        @Synchronized fun pause() {
            pausedUntil = clock() + PAUSE_MS
        }

        companion object {
            val shared = Rechecks()
        }
    }

    private class Verdict(val url: NeteaseApi.SongUrl?, val why: Why)

    /**
     * [key] is where the request is cached. [spareKey] takes its place while the entry there is too large for
     * this session, so a file written with more memory is neither lost nor downloaded again.
     */
    fun fetch(
        track: Long, key: String?, spareKey: String?, quality: NeteaseQuality, exact: Boolean, active: () -> Boolean,
    ): Pair<NeteaseApi.SongUrl, ByteArray>? {
        val generation = NeteaseDiskCache.generation
        if (!active()) throw CancellationException()
        val main = key?.let { NeteaseDiskCache.peek(it) }
        val spare = if (main == null || main.bytes > limit) spareKey?.let { NeteaseDiskCache.peek(it) } else null
        // LRU eviction can remove the oversized main file while the smaller copy is still in use.
        val useSpare = spareKey != null && (main != null && main.bytes > limit || spare != null && spare.bytes <= limit)
        val slot = if (useSpare) spareKey else key
        val entry = (if (useSpare) spare else main)?.takeIf { it.bytes <= limit }
        if (slot != null && entry != null) {
            val cached = entry.stream.quality
            if (cached != null && cached >= quality) {
                read(slot, active)?.let { hit ->
                    DangoLogger.info("NetEase disk cache hit: track={} quality={}", track, quality.id)
                    return hit
                }
            } else {
                val verdict = recheck(track, slot, quality, cached)
                var why = verdict.why
                if (verdict.url != null) {
                    try {
                        replace(track, slot, verdict.url, generation, active)?.let { return it }
                        why = Why(NeteaseFallback.NETWORK)
                    } catch (error: AudioSizeFailure) {
                        why = Why(NeteaseFallback.TOO_LARGE, error.bytes, error.limit)
                    }
                    rechecks.settle(slot, why, RETRY_MS)
                }
                read(slot, active)?.let { hit ->
                    DangoLogger.info("NetEase disk cache hit: track={} quality={} cached={}", track, quality.id, cached?.id ?: "unknown")
                    val stream = hit.first.neteaseStream ?: return hit
                    return hit.first.withStream(stream.copy(requested = quality, fallback = why.reason,
                        skippedBytes = why.skippedBytes, limitBytes = why.limitBytes)) to hit.second
                }
            }
        }
        var tier = quality
        var refreshed = false
        var failure: SourceAccessException? = null
        var obstacle: Why? = null
        while (active()) {
            val url = source.resolve(tier) ?: break
            if (exact && (url.trialOnly || url.replaced)) return null
            try {
                val audio = source.download(url) ?: return null
                if (!active()) throw CancellationException()
                val result = obstacle?.let { stepped(url, quality, it) } ?: url
                if (slot != null) store(slot, result, audio, generation)
                return result to audio
            } catch (error: AudioSizeFailure) {
                DangoLogger.info("NetEase download too large: track={} stage={} size={} limit={}", track, tier.id, error.bytes, error.limit)
                failure = error
                if (obstacle == null) obstacle = Why(NeteaseFallback.TOO_LARGE, error.bytes, error.limit)
            } catch (error: AudioHttpFailure) {
                DangoLogger.warn(
                    "NetEase audio download failed: track={} requested={} returned={} route={} host={} HTTP {}",
                    track, tier.id, url.neteaseStream?.quality?.id ?: "unknown",
                    if (url.neteaseStream == null) "outer" else "api", error.host, error.code,
                )
                if (error.code != 403) throw error
                failure = error
                if (!refreshed) {
                    refreshed = true
                    continue
                }
                if (obstacle == null) obstacle = Why(NeteaseFallback.NETWORK)
            }
            val stream = url.neteaseStream ?: break
            if (tier == quality && stream.fallback != null) obstacle = Why(stream.fallback, stream.skippedBytes, stream.limitBytes)
            val effective = minOf(tier.ordinal, stream.quality?.ordinal ?: tier.ordinal)
            if (effective == 0) break
            tier = NeteaseQuality.values()[effective - 1]
        }
        if (!active()) throw CancellationException()
        failure?.let { throw it }
        return null
    }

    private fun read(slot: String, active: () -> Boolean): Pair<NeteaseApi.SongUrl, ByteArray>? {
        val hit = runCatching { NeteaseDiskCache.read(slot, limit) }.getOrNull() ?: return null
        if (!active()) throw CancellationException()
        return hit
    }

    private fun recheck(track: Long, slot: String, quality: NeteaseQuality, cached: NeteaseQuality?): Verdict {
        rechecks.recent(slot)?.let { return Verdict(null, it) }
        val unanswered = Why(NeteaseFallback.NETWORK)
        if (rechecks.paused()) return Verdict(null, unanswered)
        val found = try {
            source.better(quality, cached)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DangoLogger.info("NetEase cached track={} kept: tier check failed ({})", track, e.javaClass.simpleName)
            rechecks.pause()
            return Verdict(null, unanswered)
        }
        val url = found.url?.takeIf { !it.trialOnly && !it.replaced }
        val tier = url?.neteaseStream?.quality
        if (url != null && tier != null && (if (cached == null) tier == quality else tier > cached)) {
            DangoLogger.info("NetEase cached track={} is {}; {} is offered now", track, cached?.id ?: "unknown", tier.id)
            return Verdict(url, unanswered)
        }
        if (found.unreachable) {
            rechecks.pause()
            return Verdict(null, unanswered)
        }
        val why = Why(found.reason ?: NeteaseFallback.NOT_OFFERED, found.skippedBytes, found.limitBytes)
        rechecks.settle(slot, why, SETTLED_MS)
        return Verdict(null, why)
    }

    /** The cached file stays playable if the better one cannot be fetched. */
    private fun replace(
        track: Long, slot: String, url: NeteaseApi.SongUrl, generation: Long, active: () -> Boolean,
    ): Pair<NeteaseApi.SongUrl, ByteArray>? {
        return try {
            val audio = source.download(url)
            if (!active()) throw CancellationException()
            if (audio == null) return null
            store(slot, url, audio, generation)
            url to audio
        } catch (e: CancellationException) {
            throw e
        } catch (e: AudioSizeFailure) {
            throw e
        } catch (e: Exception) {
            DangoLogger.warn("NetEase cached track={} kept: the better tier did not download ({})", track, e.javaClass.simpleName)
            null
        }
    }

    private fun stepped(url: NeteaseApi.SongUrl, quality: NeteaseQuality, why: Why): NeteaseApi.SongUrl {
        val stream = url.neteaseStream ?: return url
        if (stream.quality?.let { it >= quality } == true) return url
        return url.withStream(stream.copy(requested = quality, fallback = why.reason,
            skippedBytes = why.skippedBytes, limitBytes = why.limitBytes))
    }

    private fun store(slot: String, url: NeteaseApi.SongUrl, audio: ByteArray, generation: Long) {
        try {
            NeteaseDiskCache.write(slot, url, audio, generation)
        } catch (e: java.io.IOException) {
            DangoLogger.warn("NetEase disk cache write failed: {}", e.javaClass.simpleName)
        } catch (e: SecurityException) {
            DangoLogger.warn("NetEase disk cache write denied")
        }
        val stream = url.neteaseStream ?: return
        val reason = stream.fallback ?: return
        // NetEase has just said what it offers, so the next play need not ask. A network failure may be gone by then.
        if (reason != NeteaseFallback.NETWORK) rechecks.settle(slot, Why(reason, stream.skippedBytes, stream.limitBytes), SETTLED_MS)
    }

    companion object {
        /** How long an answer from NetEase stands before a cached lower tier is checked again. */
        const val SETTLED_MS = 30L * 60_000L
        /** How long to leave a better tier alone after it failed to download. */
        const val RETRY_MS = 10L * 60_000L
        /** How long all checks rest after the service failed to answer one. */
        const val PAUSE_MS = 2L * 60_000L
    }
}
