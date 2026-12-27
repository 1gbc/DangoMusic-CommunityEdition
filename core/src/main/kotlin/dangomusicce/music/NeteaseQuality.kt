package dangomusicce.music

import dangomusicce.i18n.I18n

/** The order is used for fallback and persisted in the client configuration. */
enum class NeteaseQuality(val id: String, val label: String) {
    STANDARD("standard", "Standard"),
    HIGHER("higher", "Higher"),
    EXHIGH("exhigh", "High quality"),
    LOSSLESS("lossless", "Lossless"),
    HIRES("hires", "Hi-Res"),
    MASTER("jymaster", "Master"),
    ;

    internal val legacyBitrate get() = when (this) {
        STANDARD -> 128_000
        HIGHER -> 192_000
        else -> 320_000
    }
}

/** Why a stream is below the requested tier. Limited to what the client can observe itself. */
enum class NeteaseFallback {
    /** The file is larger than this session may hold in memory. */
    TOO_LARGE,
    /** The requested tier did not yield usable audio. */
    NOT_OFFERED,
    /** NetEase answered this request directly with a complete, lower-tier stream. */
    LOWER_TIER,
    /** A playable response was missing a recognized quality label. */
    UNKNOWN_TIER,
    /** A request for the tier, or the download of its file, failed. */
    NETWORK,
    /** The tier came in a container this player cannot decode. */
    FORMAT,
}

/**
 * [requested] and [fallback] are set together, and only when the stream is not the tier that was asked for.
 * [skippedBytes] and [limitBytes] belong to [NeteaseFallback.TOO_LARGE].
 */
data class NeteaseStream @JvmOverloads constructor(
    val quality: NeteaseQuality?, val bitrate: Long, val format: String,
    val requested: NeteaseQuality? = null, val fallback: NeteaseFallback? = null,
    val skippedBytes: Long = 0L, val limitBytes: Long = 0L,
)

/** One sentence for the quality menu on why the requested tier is not the one playing, or null when it is. */
fun NeteaseStream.fallbackNotice(): String? {
    val tier = I18n.text((requested ?: return null).label)
    return when (fallback ?: return null) {
        NeteaseFallback.TOO_LARGE -> {
            val mib = 1024L * 1024L
            // Round apart, so a file just over the limit never reads as "128 MB, limit 128 MB".
            val size = (skippedBytes + mib - 1) / mib
            val limit = limitBytes / mib
            // At the ceiling more memory would not help, so the heap is not blamed there.
            if (limitBytes < AudioLimits.CEILING) I18n.format("%s is %d MB; the game's memory allows %d MB", tier, size, limit)
            else I18n.format("%s is %d MB; this player loads at most %d MB", tier, size, limit)
        }
        NeteaseFallback.NOT_OFFERED -> I18n.format("NetEase did not offer %s for this account or track", tier)
        NeteaseFallback.LOWER_TIER -> I18n.format("NetEase returned a lower tier when asked for %s", tier)
        NeteaseFallback.UNKNOWN_TIER -> I18n.format("NetEase returned no recognizable tier for %s", tier)
        NeteaseFallback.NETWORK -> I18n.format("Network or service error while requesting %s", tier)
        NeteaseFallback.FORMAT -> I18n.format("%s came in an audio format this player cannot play", tier)
    }
}
