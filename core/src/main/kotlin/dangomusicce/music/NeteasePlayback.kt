package dangomusicce.music

import com.google.gson.JsonObject
import dangomusicce.DangoLogger
import java.net.URI
import java.net.SocketTimeoutException

/** 新版按音质级别取歌；旧码率接口只作兼容，试听不能抢在完整音频前面返回。 */
internal class NeteasePlayback @JvmOverloads constructor(
    private val request: (String, JsonObject) -> JsonObject?, private val signedIn: Boolean = true,
    private val maxBytes: Long = AudioLimits.trackBytes.toLong(),
) {
    /**
     * What a walk down the tiers ended with. [url] already says why it is below the requested tier; [reason],
     * [skippedBytes] and [limitBytes] say it when no tier could be used. [unreachable] means a request failed
     * on the way, so a lower result does not show that nothing better exists.
     */
    class Found(
        val url: NeteaseApi.SongUrl?, val reason: NeteaseFallback?, val skippedBytes: Long, val limitBytes: Long,
        val unreachable: Boolean, val unsupported: Boolean,
    )

    @JvmOverloads fun resolve(id: Long, aliases: List<Long> = emptyList(), quality: NeteaseQuality = NeteaseQuality.LOSSLESS): NeteaseApi.SongUrl? {
        val found = descend(id, aliases, quality, null)
        if (found.url == null && found.unsupported) throw SourceAccessException("NetEase returned an audio format that this player does not support yet.")
        return found.url
    }

    /**
     * Asks only for the tiers above [cached], to learn whether a cached lower tier can be replaced. When the
     * cached tier is unknown, only [quality] itself counts as better.
     */
    fun better(id: Long, aliases: List<Long>, quality: NeteaseQuality, cached: NeteaseQuality?): Found =
        descend(id, aliases, quality, cached?.ordinal ?: (quality.ordinal - 1))

    /** [above] limits the walk to tiers over that ordinal and leaves out the legacy endpoint. */
    private fun descend(id: Long, aliases: List<Long>, quality: NeteaseQuality, above: Int?): Found {
        val accepted = (aliases + id).filter { it > 0 }.toSet()
        var unsupported = false
        var unreachable = false
        var preview: NeteaseApi.SongUrl? = null
        // The first obstacle is the one that kept the requested tier itself from playing.
        var reason: NeteaseFallback? = null
        var skipped = 0L
        fun note(why: NeteaseFallback, bytes: Long = 0L) {
            if (reason != null) return
            reason = why
            skipped = bytes
        }
        val tiers = NeteaseQuality.values().take(quality.ordinal + 1).asReversed()
        val attempts = if (above == null) tiers + listOf(null) else tiers.filter { it.ordinal > above }
        for (tier in attempts) {
            val level = tier?.id ?: "legacy"
            val body = JsonObject().apply {
                addProperty("ids", "[$id]")
                if (tier == null) addProperty("br", quality.legacyBitrate)
                else {
                    addProperty("level", level)
                    addProperty("encodeType", if (tier >= NeteaseQuality.LOSSLESS) "flac" else "mp3")
                }
            }
            val root = try { request(if (tier == null) "legacy" else "v1", body) }
                catch (_: SocketTimeoutException) {
                    note(NeteaseFallback.NETWORK)
                    unreachable = true
                    if (tier == null) break else continue
                }
                catch (_: java.io.IOException) {
                    DangoLogger.warn("NetEase playback stage={} transport failed", level)
                    note(NeteaseFallback.NETWORK)
                    unreachable = true
                    continue
                }
            if (root == null) {
                DangoLogger.warn("NetEase playback stage={} no response", level)
                note(NeteaseFallback.NETWORK)
                unreachable = true
                continue
            }
            val code = root.number("code")
            DangoLogger.info("NetEase playback stage={} code={}", level, code)
            refused(code)
            if (code != 200L) {
                note(NeteaseFallback.NETWORK)
                unreachable = true
                continue
            }
            val rows = root.array("data")
            val row = rows.firstOrNull { it.isJsonObject && it.asJsonObject.number("id") in accepted }?.asJsonObject
            if (row == null) {
                DangoLogger.warn("NetEase playback stage={} rows={} match=false", level, rows.size())
                note(NeteaseFallback.NOT_OFFERED)
                continue
            }
            val format = row.text("type").lowercase(java.util.Locale.ROOT)
            val label = if (format.isEmpty()) "unspecified" else if (format in setOf("mp3", "ogg", "vorbis", "flac", "aac", "m4a", "opus", "wav")) format else "other"
            DangoLogger.info("NetEase playback stage={} itemCode={} hasUrl={} format={} preview={}", level, row.number("code"), row.text("url").isNotEmpty(), label, row.get("freeTrialInfo")?.isJsonObject == true)
            val foreign = row.text("url").isNotEmpty() && format.isNotEmpty() && format !in setOf("mp3", "ogg", "vorbis", "flac")
            if (foreign) unsupported = true
            refused(row.number("code"))
            val size = row.number("size")
            if (size > maxBytes) {
                DangoLogger.info("NetEase playback stage={} skipped: size={} limit={}", level, size, maxBytes)
                note(NeteaseFallback.TOO_LARGE, size)
                continue
            }
            val result = parse(row)
            if (result == null) {
                note(if (foreign) NeteaseFallback.FORMAT else NeteaseFallback.NOT_OFFERED)
                continue
            }
            if (!result.trialOnly) {
                val full = labelled(result, quality, reason, skipped)
                val stream = full.neteaseStream
                return Found(full, stream?.fallback, stream?.skippedBytes ?: 0L, stream?.limitBytes ?: 0L, unreachable, unsupported)
            }
            note(NeteaseFallback.NOT_OFFERED)
            if (preview == null) preview = result
        }
        val limit = if (reason == NeteaseFallback.TOO_LARGE) maxBytes else 0L
        return Found(preview?.let { labelled(it, quality, reason, skipped) }, reason, skipped, limit, unreachable, unsupported)
    }

    private fun labelled(url: NeteaseApi.SongUrl, requested: NeteaseQuality, reason: NeteaseFallback?, skipped: Long): NeteaseApi.SongUrl {
        val stream = url.neteaseStream ?: return url
        if (stream.quality?.let { it >= requested } == true) return url
        // Asked for one tier and given another: the service chose that, unless something got in the way before.
        val why = reason ?: NeteaseFallback.NOT_OFFERED
        val large = why == NeteaseFallback.TOO_LARGE
        return url.withStream(stream.copy(requested = requested, fallback = why,
            skippedBytes = if (large) skipped else 0L, limitBytes = if (large) maxBytes else 0L))
    }

    private fun refused(code: Long) {
        when (code) {
            301L -> if (signedIn) throw SourceAccessException("NetEase login has expired. Please log in again.")
            -462L, 405L, 429L -> throw SourceAccessException("NetEase rejected the playback request. Please retry later.")
        }
    }

    internal fun parse(row: JsonObject): NeteaseApi.SongUrl? {
        val url = row.text("url")
        val uri = try { URI(url) } catch (_: Exception) { return null }
        if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrEmpty() || uri.userInfo != null) return null
        val type = row.text("type").lowercase(java.util.Locale.ROOT)
        if (type.isNotEmpty() && type !in setOf("mp3", "ogg", "vorbis", "flac")) return null
        val trial = row.get("freeTrialInfo")?.isJsonObject == true
        fun number(key: String) = row.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
        val level = row.text("level")
        val stream = NeteaseStream(NeteaseQuality.values().firstOrNull { it.id == level }, row.number("br"), type)
        DangoLogger.info("NetEase playback result={} quality={} bitrate={} format={}", if (trial) "preview" else "full",
            stream.quality?.id ?: "unknown", stream.bitrate, type.ifEmpty { "unknown" })
        return NeteaseApi.SongUrl(url, trial, number("gain"), number("peak"), neteaseStream = stream)
    }
}
