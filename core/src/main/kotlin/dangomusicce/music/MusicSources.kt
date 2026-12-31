package dangomusicce.music

import dangomusicce.lyrics.Lyrics
import dangomusicce.lyrics.LyricsProvider
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Persistent provider names; never use a process-local counter as a song identifier. */
enum class MusicSource(val key: String, val label: String) {
    NETEASE("netease", "NetEase"), QQ("qq", "QQ Music"), APPLE("apple", "Apple Music"),
    QISHUI("qishui", "汽水音乐");

    val configId: Int get() = when (this) {
        APPLE -> 3
        QISHUI -> 4
        else -> ordinal
    }
    companion object {
        val selectable = listOf(NETEASE, QISHUI, APPLE)

        fun fromConfig(id: Int) = selectable.firstOrNull { it.configId == id } ?: NETEASE
    }
}

/** Only locally-authored public messages belong here; never include a token or request URL. */
open class SourceAccessException(message: String) : IllegalStateException(message)

enum class PlaylistAddResult { ADDED, DUPLICATE }

interface MusicSourceApi {
    val source: MusicSource
    val libraryWarning: String get() = ""
    fun search(query: String): List<NeteaseTrack>
    fun songUrl(track: NeteaseTrack): NeteaseApi.SongUrl?

    /**
     * Resolve a URL at a reduced quality for sharing with nearby players.
     * 0 = 128k, 1 = 192k, 2 = 320k. Sources without quality selection use [songUrl].
     */
    fun sharingUrl(track: NeteaseTrack, quality: Int): NeteaseApi.SongUrl? = songUrl(track)

    fun lyrics(track: NeteaseTrack): Lyrics?
    fun playlists(): List<NeteasePlaylist> = emptyList()
    fun recommend(): List<NeteasePlaylist> = emptyList()
    fun charts(): List<NeteasePlaylist> = emptyList()
    fun addToPlaylist(playlist: NeteasePlaylist, track: NeteaseTrack): PlaylistAddResult =
        throw SourceAccessException("This playlist cannot be edited")
    fun playlistTracks(id: Long): List<NeteaseTrack> = emptyList()

    /** 有没有歌手页 */
    val hasArtists: Boolean get() = false
    /** 歌手信息和热门歌曲；[id] 是音源自己的歌手 ID */
    fun artist(id: String): SourceArtist? = null
    /** 歌手的专辑，当成歌单列出来（点开走 [playlistTracks]） */
    fun artistAlbums(id: String): List<NeteasePlaylist> = emptyList()
    /** 按名字找歌手 ID，找不到返回 "" */
    fun findArtist(name: String): String = ""
}

object MusicSources {
    @Volatile var selected = MusicSource.NETEASE
    private val netease = object : MusicSourceApi {
        override val source = MusicSource.NETEASE
        override fun search(query: String) = NeteaseApi.search(query)
        override fun songUrl(track: NeteaseTrack) = NeteaseApi.songUrl(track)
        override fun sharingUrl(track: NeteaseTrack, quality: Int): NeteaseApi.SongUrl? {
            val q = when (quality.coerceIn(0, 2)) {
                0 -> NeteaseQuality.STANDARD
                1 -> NeteaseQuality.HIGHER
                else -> NeteaseQuality.EXHIGH
            }
            return NeteaseApi.songUrl(track, q)
        }
        override fun lyrics(track: NeteaseTrack) = NeteaseApi.lyrics(track)
        override fun playlists(): List<NeteasePlaylist> {
            val lists = NeteaseApi.userPlaylists()
            return if (NeteaseApi.loggedIn) lists + NeteasePlaylist(NeteaseApi.CLOUD_ID, dangomusicce.i18n.I18n.text("Cloud drive"), 0, "", false) else lists
        }
        override fun recommend(): List<NeteasePlaylist> {
            // 登录了就在最前面放"每日推荐""私人 FM"（拿不到不影响下面的推荐歌单）
            val personal = try { NeteaseApi.personalCards() } catch (e: Exception) {
                dangomusicce.DangoLogger.warn("NetEase daily recommend failed: {}", e.toString())
                emptyList()
            }
            return personal + NeteaseApi.recommendPlaylists()
        }
        override fun addToPlaylist(playlist: NeteasePlaylist, track: NeteaseTrack) = NeteaseApi.addToPlaylist(playlist, track)
        override fun charts() = NeteaseApi.toplists()
        override fun playlistTracks(id: Long) = when (id) {
            NeteaseApi.DAILY_ID -> NeteaseApi.dailySongs()
            NeteaseApi.FM_ID -> NeteaseApi.personalFm()
            NeteaseApi.CLOUD_ID -> NeteaseApi.cloudTracks()
            // 歌手页里点开的专辑
            else -> NeteaseApi.albumIdOf(id)?.let { NeteaseApi.albumTracks(it) } ?: NeteaseApi.playlistTracks(id)
        }
        override val hasArtists get() = true
        override fun artist(id: String) = id.toLongOrNull()?.let { NeteaseApi.artist(it) }
        override fun artistAlbums(id: String) = id.toLongOrNull()?.let { NeteaseApi.artistAlbums(it) } ?: emptyList()
        override fun findArtist(name: String) = NeteaseApi.findArtist(name).takeIf { it > 0 }?.toString().orEmpty()
    }

    fun api(source: MusicSource = selected): MusicSourceApi = when (source) {
        MusicSource.NETEASE -> netease
        MusicSource.QQ -> QqMusicSource
        MusicSource.APPLE -> AppleMusicSource
        MusicSource.QISHUI -> QishuiMusicSource
    }

    /** Compatibility ID for existing numeric UI fields. Identity is always [NeteaseTrack.key]. */
    fun stableId(source: MusicSource, nativeId: String): Long {
        val digest = MessageDigest.getInstance("SHA-256").digest("${source.key}:$nativeId".toByteArray(Charsets.UTF_8))
        return ByteBuffer.wrap(digest).long or Long.MIN_VALUE
    }
}
