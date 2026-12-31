package dangomusicce.music

import com.google.gson.JsonObject
import dangomusicce.DangoLogger
import dangomusicce.lyrics.Lyrics
import dangomusicce.lyrics.LyricsProvider
import java.util.concurrent.ConcurrentHashMap

/**
 * Qishui Music through the local helper. Login, request signing, CENC decryption and MP3
 * transcoding all happen in the helper; this source only talks plain JSON to 127.0.0.1.
 */
object QishuiMusicSource : MusicSourceApi {
    override val source = MusicSource.QISHUI

    @Volatile var loggedIn: Boolean = false
        private set
    @Volatile var nickname: String = ""
        private set
    @Volatile var avatarUrl: String = ""
        private set

    private val refs = ConcurrentHashMap<Long, String>()
    private val profileLock = Any()
    @Volatile private var profileLoaded = false
    private val rawId = Regex("\\d{1,25}")

    override fun search(query: String): List<NeteaseTrack> {
        val keyword = query.trim()
        if (keyword.isEmpty()) return emptyList()
        val response = QishuiHelper.get("/search?q=${SourceHttp.enc(keyword)}&page=1", 90_000)
        return response.getAsJsonArray("tracks")?.mapNotNull { element ->
            if (element.isJsonObject) parseTrack(element.asJsonObject) else null
        } ?: emptyList()
    }

    override fun playlists(): List<NeteasePlaylist> {
        val response = try {
            QishuiHelper.get("/playlists", 90_000)
        } catch (e: SourceAccessException) {
            loggedIn = false
            throw e
        }
        loggedIn = true
        val playlists = response.getAsJsonArray("playlists")?.mapNotNull { element ->
            if (element.isJsonObject) parsePlaylist(element.asJsonObject) else null
        } ?: emptyList()
        refreshProfileOnce()
        return playlists
    }

    override fun playlistTracks(id: Long): List<NeteaseTrack> {
        val native = refs[id] ?: throw SourceAccessException("请重新打开汽水音乐歌单后再试。")
        val response = QishuiHelper.get("/playlist?id=${SourceHttp.enc(native)}", 180_000)
        return response.getAsJsonArray("tracks")?.mapNotNull { element ->
            if (element.isJsonObject) parseTrack(element.asJsonObject) else null
        } ?: emptyList()
    }

    override fun songUrl(track: NeteaseTrack): NeteaseApi.SongUrl? {
        if (track.source != source) return null
        val response = QishuiHelper.get("/play?id=${SourceHttp.enc(track.nativeId)}", 300_000)
        val url = response.text("url")
        if (url.isEmpty()) throw SourceAccessException("汽水音乐没有返回播放地址。")
        val trial = response.get("trialOnly")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
        return NeteaseApi.SongUrl(url, trial, expectedBytes = response.number("size"))
    }

    override fun lyrics(track: NeteaseTrack): Lyrics? {
        val response = try {
            QishuiHelper.get("/lyrics?id=${SourceHttp.enc(track.nativeId)}", 90_000)
        } catch (e: Exception) {
            DangoLogger.warn("Qishui lyrics unavailable: {}", e.toString())
            return null
        }
        val lines = LyricsProvider.parseLrc(response.text("lrc"))
        return if (lines.isEmpty()) null else Lyrics(lines, source.label)
    }

    private fun parseTrack(track: JsonObject): NeteaseTrack? {
        val id = track.text("id").trim()
        if (!rawId.matches(id)) return null
        val artists = track.getAsJsonArray("artists")?.mapNotNull { element ->
            if (!element.isJsonPrimitive) return@mapNotNull null
            cleanSourceText(element.asString).takeIf { it.isNotBlank() }
        } ?: emptyList()
        val result = NeteaseTrack(
            MusicSources.stableId(source, id),
            cleanSourceText(track.text("name")),
            artists,
            track.number("durationMs"),
            track.text("coverUrl"),
            source, id, id, track.text("albumId"),
        )
        result.albumName = cleanSourceText(track.text("albumName"))
        val artistIds = track.getAsJsonArray("artistIds")?.map { element ->
            if (element.isJsonPrimitive) element.asString else ""
        }
        if (artistIds != null && artistIds.size == artists.size) result.artistIds = artistIds
        return result
    }

    private fun parsePlaylist(playlist: JsonObject): NeteasePlaylist? {
        val raw = playlist.text("id").trim()
        if (!rawId.matches(raw)) return null
        val id = MusicSources.stableId(source, "playlist:$raw")
        refs[id] = raw
        val owned = playlist.get("owned")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
        return NeteasePlaylist(
            id,
            cleanSourceText(playlist.text("title")),
            playlist.number("trackCount").toInt(),
            playlist.text("coverUrl"),
            owned,
        )
    }

    private fun refreshProfileOnce() {
        if (profileLoaded) return
        synchronized(profileLock) {
            if (profileLoaded) return
            try {
                val me = QishuiHelper.get("/me", 60_000)
                nickname = me.text("nickname")
                avatarUrl = me.text("avatarUrl")
                profileLoaded = true
            } catch (e: Exception) {
                DangoLogger.warn("Qishui profile unavailable: {}", e.toString())
            }
        }
    }
}
