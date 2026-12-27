package dangomusicce.music

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dangomusicce.DangoLogger
import dangomusicce.DangoMusic

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class NeteasePlaylist @JvmOverloads constructor(
    val id: Long,
    val name: String,
    val trackCount: Int,
    val coverUrl: String,
    /** 自己创建的（含"我喜欢的音乐"）还是收藏别人的 */
    val owned: Boolean,
    val likedPlaylist: Boolean = false,
    val description: String = "",
)

/**
 * 网易云音乐接口（内置播放器用）。
 *
 * 扫码登录后的 Cookie 保存在系统用户目录，只在请求 music.163.com 时带上。
 */
object NeteaseApi {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    private val cookieFile get() = DangoMusic.instance.accountsDir.resolve("netease_cookie.dat")
    private val cookieLoadLock = Any()
    private val warmingCookie = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var cachedCookie: String? = null
    @Volatile private var cookieLoaded = false
    @Volatile private var lastCookieFailNanos = 0L

    @Volatile var nickname: String = ""
        private set
    @Volatile var userId: Long = 0L
        private set
    @Volatile var avatarUrl: String = ""
        private set

    fun warmupSession() {
        if (cookieLoaded) return
        val failedAt = lastCookieFailNanos
        if (failedAt != 0L && System.nanoTime() - failedAt < 15_000_000_000L) return
        if (!warmingCookie.compareAndSet(false, true)) return
        Thread({
            try {
                loadCookieBlocking()
            } finally {
                warmingCookie.set(false)
            }
        }, "Dango-NeteaseSessionWarmup").apply { isDaemon = true }.start()
    }

    private fun loadCookieBlocking(): String = synchronized(cookieLoadLock) {
        if (cookieLoaded) return cachedCookie.orEmpty()
        try {
            val loaded = SessionFiles.read(cookieFile)?.let { String(it, StandardCharsets.UTF_8) } ?: ""
            cachedCookie = loaded
            cookieLoaded = true
            lastCookieFailNanos = 0L
            loaded
        } catch (e: Exception) {
            DangoLogger.warn("NetEase session unavailable: {}", e.javaClass.simpleName)
            lastCookieFailNanos = System.nanoTime()
            cachedCookie.orEmpty()
        }
    }

    private fun cookie(): String = if (cookieLoaded) cachedCookie.orEmpty() else loadCookieBlocking()

    val loggedIn: Boolean
        get() {
            if (!cookieLoaded) warmupSession()
            return cachedCookie?.contains("MUSIC_U=") == true
        }

    /** 扫码登录成功后保存 Cookie，并清掉缓存的账号信息 */
    fun saveCookie(cookie: String) {
        synchronized(cookieLoadLock) {
            if (cookie.isEmpty()) java.nio.file.Files.deleteIfExists(cookieFile)
            else SessionFiles.write(cookieFile, cookie.toByteArray(StandardCharsets.UTF_8))
            cachedCookie = cookie
            cookieLoaded = true
            lastCookieFailNanos = 0L
        }
        resetUser()
    }

    /** 退出登录：清空 Cookie */
    fun logout() {
        saveCookie("")
    }

    @Synchronized fun resetUser() {
        userId = 0L
        nickname = ""
        avatarUrl = ""
        liked = null
        likedAt = 0L
    }

    // ---------------------------------------------------------------- 账号

    /** 只用本模组保存的会话查询当前账号。 */
    fun resolveUser(): Long {
        if (userId != 0L) return userId
        if (loggedIn) {
            try {
                val o = getJson("https://music.163.com/api/nuser/account/get")
                val profile = o?.get("profile") as? JsonObject
                val account = o?.get("account") as? JsonObject
                val id = profile?.get("userId")?.asLong ?: account?.get("id")?.asLong ?: 0L
                if (id != 0L) {
                    userId = id
                    nickname = profile?.get("nickname")?.asString ?: ""
                    avatarUrl = profile?.str("avatarUrl") ?: ""
                    return id
                }
            } catch (e: Exception) {
                DangoLogger.warn("NetEase account lookup failed: {}", e.javaClass.simpleName)
            }
        }
        return userId
    }

    // ---------------------------------------------------------------- 歌单

    fun userPlaylists(): List<NeteasePlaylist> {
        val uid = resolveUser()
        if (uid == 0L) return emptyList()
        val o = getJson("https://music.163.com/api/user/playlist/?uid=$uid&limit=1000&offset=0") ?: return emptyList()
        val arr = o.getAsJsonArray("playlist") ?: return emptyList()
        return arr.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val p = el.asJsonObject
            val creator = p.get("creator") as? JsonObject
            NeteasePlaylist(
                id = p.get("id")?.asLong ?: return@mapNotNull null,
                name = p.get("name")?.asString ?: "",
                trackCount = p.get("trackCount")?.asInt ?: 0,
                coverUrl = p.get("coverImgUrl")?.asString ?: "",
                owned = creator?.get("userId")?.asLong == uid,
                likedPlaylist = p.int("specialType") == 5,
            )
        }
    }

    /** 歌单里的全部歌曲：详情接口给出全部 ID，前一部分直接带歌曲信息，剩下的分批补齐 */
    fun playlistTracks(playlistId: Long): List<NeteaseTrack> {
        // 详情只要前 200 首的完整信息：回包小、来得快，界面能马上先显示；剩下的按 ID 分批补
        val o = getJson("https://music.163.com/api/v6/playlist/detail?id=$playlistId&n=200&s=0") ?: return emptyList()
        val pl = o.get("playlist") as? JsonObject ?: return emptyList()
        val known = LinkedHashMap<Long, NeteaseTrack>()
        pl.getAsJsonArray("tracks")?.forEach { el ->
            if (el.isJsonObject) NeteaseTrack.parse(el.asJsonObject)?.let { known[it.id] = it }
        }
        val ids = pl.getAsJsonArray("trackIds")?.mapNotNull { el ->
            if (el.isJsonObject) el.asJsonObject.get("id")?.asLong else null
        } ?: known.keys.toList()

        val missing = ids.filter { it !in known }
        TrackLoadProgress.report(ids.size - missing.size, ids.size)
        // 先把开头已经齐了的那段交给界面（到第一首还没拿到的为止），后面每补一批就再交一次
        var ready = 0
        fun publishReady() {
            if (!TrackLoadProgress.wantsPartial) return
            while (ready < ids.size && ids[ready] in known) ready++
            if (ready < ids.size) TrackLoadProgress.partial(ids.subList(0, ready).map { known.getValue(it) })
        }
        publishReady()
        for (batch in missing.chunked(200)) {
            try {
                val res = getJson("https://music.163.com/api/song/detail?ids=" + enc(batch.joinToString(",", "[", "]")))
                res?.getAsJsonArray("songs")?.forEach { el ->
                    if (el.isJsonObject) NeteaseTrack.parse(el.asJsonObject)?.let { known[it.id] = it }
                }
            } catch (_: Exception) {
            }
            TrackLoadProgress.report(ids.count { it in known }, ids.size)
            publishReady()
        }
        return ids.mapNotNull { known[it] }
    }

    fun lyrics(track: NeteaseTrack): dangomusicce.lyrics.Lyrics? = NeteaseLyrics(
        cloud = { id ->
            if (!loggedIn) null else {
                val uid = resolveUser()
                if (uid <= 0) null else NeteasePlayerRequest.cloudLyric(JsonObject().apply {
                    addProperty("userId", uid); addProperty("songId", id)
                    addProperty("lv", -1); addProperty("kv", -1)
                    addProperty("tv", -1); addProperty("rv", -1)
                    addProperty("yv", -1); addProperty("yrv", -1)
                }, cookie())
            }
        },
        catalog = { dangomusicce.lyrics.LyricsProvider.neteaseLyricById(it) },
        lookup = { current -> cloudDetails(listOf(current.cloudId.takeIf { it > 0 } ?: current.id)).firstOrNull {
            it.id == current.id || it.cloudId == (current.cloudId.takeIf { value -> value > 0 } ?: current.id)
        } },
    ).resolve(track)

    const val CLOUD_ID = -163_003L

    /** 云盘分页保留上传标记；边加载边交给现有歌单界面。 */
    fun cloudTracks(): List<NeteaseTrack> {
        if (!loggedIn) throw SourceAccessException("Log in to NetEase to read your cloud drive.")
        val songs = LinkedHashMap<Long, NeteaseTrack>()
        var offset = 0
        repeat(400) {
            val root = account("https://music.163.com/weapi/v1/cloud/get", JsonObject().apply { addProperty("limit", 200); addProperty("offset", offset) })
                ?: throw SourceAccessException("Unable to load the NetEase cloud drive. Please retry or log in again.")
            val rows = root.array("data")
            var added = 0
            for (row in rows) if (row.isJsonObject) NeteaseTrack.parse(row.asJsonObject)?.let {
                it.cloud = true
                if (songs.put(it.id, it) == null) added++
            }
            TrackLoadProgress.report(songs.size, root.number("count").toInt())
            val more = root.get("hasMore")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: (rows.size() == 200)
            if (!more || rows.size() == 0) return songs.values.toList()
            if (added == 0) throw SourceAccessException("The NetEase cloud drive repeated a page. Please retry.")
            TrackLoadProgress.partial(songs.values.toList())
            offset += rows.size()
        }
        throw SourceAccessException("The NetEase cloud drive returned too many pages.")
    }

    fun cloudDetails(ids: List<Long>): List<NeteaseTrack> {
        if (!loggedIn || ids.isEmpty()) return emptyList()
        val results = ArrayList<NeteaseTrack>()
        for (batch in ids.chunked(200)) {
            val root = account("https://music.163.com/weapi/v1/cloud/get/byids", JsonObject().apply {
                add("songIds", com.google.gson.JsonArray().apply { batch.forEach { add(com.google.gson.JsonPrimitive(it.toString())) } })
            }) ?: throw SourceAccessException("Unable to load the NetEase cloud drive. Please retry or log in again.")
            results += tracksOf(root.getAsJsonArray("data")).onEach { it.cloud = true }
        }
        return results
    }

    /** 首页推荐歌单（不需要登录） */
    fun recommendPlaylists(): List<NeteasePlaylist> {
        val o = getJson("https://music.163.com/api/personalized/playlist?limit=30") ?: return emptyList()
        val arr = o.getAsJsonArray("result") ?: return emptyList()
        return arr.mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            NeteasePlaylist(
                id = p.get("id")?.asLong ?: return@mapNotNull null,
                name = p.str("name"),
                trackCount = p.get("trackCount")?.asInt ?: 0,
                coverUrl = p.str("picUrl"),
                owned = false,
            )
        }
    }

    /** 排行榜（飙升榜、新歌榜、热歌榜……） */
    fun toplists(): List<NeteasePlaylist> {
        val o = getJson("https://music.163.com/api/toplist") ?: return emptyList()
        val arr = o.getAsJsonArray("list") ?: return emptyList()
        return arr.mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            NeteasePlaylist(
                id = p.get("id")?.asLong ?: return@mapNotNull null,
                name = p.str("name"),
                trackCount = p.get("trackCount")?.asInt ?: 0,
                coverUrl = p.str("coverImgUrl"),
                owned = false,
            )
        }
    }

    // ---------------------------------------------------------------- 每日推荐 / 私人 FM / 红心（都要登录）

    /** 首页上"每日推荐""私人 FM"两张卡片用的歌单 ID（负数，不会和真的歌单撞） */
    const val DAILY_ID = -163_001L
    const val FM_ID = -163_002L

    /** 带登录信息的 weapi 请求；返回整个回包（code 不是 200 时为 null） */
    private fun account(url: String, body: JsonObject, acceptedCodes: Set<Int> = setOf(200)): JsonObject? {
        if (!loggedIn) return null
        body.addProperty("csrf_token", csrf())
        val res = NeteaseLogin.weapi(url, body.toString(), cookieHeader()) ?: return null
        val root = JsonParser().parse(res.first)
        val o = if (root.isJsonObject) root.asJsonObject else return null
        if (o.get("code")?.takeIf { it.isJsonPrimitive }?.asInt !in acceptedCodes) {
            DangoLogger.warn("NetEase {} failed: code {}", url.substringAfter("/weapi/").substringBefore('?'), codeOf(o))
            return null
        }
        return o
    }

    private fun csrf() = cookie().split(';').map { it.trim() }.firstOrNull { it.startsWith("__csrf=") }?.substringAfter('=').orEmpty()

    private fun tracksOf(arr: com.google.gson.JsonArray?): List<NeteaseTrack> =
        arr?.mapNotNull { if (it.isJsonObject) NeteaseTrack.parse(it.asJsonObject) else null } ?: emptyList()

    /** 每日推荐的 30 首（每天早上 6 点换） */
    fun dailySongs(): List<NeteaseTrack> {
        val o = account("https://music.163.com/weapi/v3/discovery/recommend/songs", JsonObject()) ?: return emptyList()
        return tracksOf((o.get("data") as? JsonObject)?.getAsJsonArray("dailySongs"))
    }

    /** 私人 FM：每次给几首，放完再要 */
    fun personalFm(): List<NeteaseTrack> {
        val o = account("https://music.163.com/weapi/v1/radio/get", JsonObject()) ?: return emptyList()
        return tracksOf(o.getAsJsonArray("data"))
    }

    /** null 表示请求失败，空列表表示「我喜欢的音乐」里没有可用种子。 */
    fun heartMix(playlist: NeteasePlaylist, current: NeteaseTrack?): List<NeteaseTrack>? {
        if (!playlist.owned || !playlist.likedPlaylist) return null
        if (playlist.trackCount == 0) return emptyList()
        val detail = getJson("https://music.163.com/api/v6/playlist/detail?id=${playlist.id}&n=1&s=0")
        val liked = detail?.get("playlist") as? JsonObject ?: return null
        val currentLiked = current?.takeIf { track ->
            track.source == MusicSource.NETEASE && !track.cloud &&
                liked.getAsJsonArray("trackIds")?.any {
                    (it as? JsonObject)?.get("id")?.asLong == track.id
                } == true
        }
        val first = tracksOf(liked.getAsJsonArray("tracks")).firstOrNull()
        val seed = currentLiked ?: first ?: return emptyList()
        val result = account("https://music.163.com/weapi/playmode/intelligence/list", JsonObject().apply {
            addProperty("songId", seed.id)
            addProperty("playlistId", playlist.id)
            addProperty("startMusicId", seed.id)
            addProperty("type", "fromPlayOne")
            addProperty("count", 1)
        }) ?: return null
        val recommendations = parseHeartRecommendations(result, seed.id)
        // The seed drives recommendations. Start with a recommendation other than the playlist's first track.
        val start = recommendations.indexOfFirst { it.id != first?.id }
        return if (start < 0) null else recommendations.drop(start) + recommendations.take(start)
    }

    internal fun parseHeartRecommendations(response: JsonObject, seedId: Long): List<NeteaseTrack> {
        val entries = response.get("data") as? com.google.gson.JsonArray ?: return emptyList()
        val seen = hashSetOf(seedId)
        return entries.mapNotNull { entry ->
            val song = (entry as? JsonObject)?.get("songInfo") as? JsonObject ?: return@mapNotNull null
            val track = runCatching { NeteaseTrack.parse(song) }.getOrNull() ?: return@mapNotNull null
            track.takeIf { it.id > 0 && seen.add(it.id) }
        }
    }

    /** 首页的两张卡片（没登录时没有） */
    fun personalCards(): List<NeteasePlaylist> {
        if (!loggedIn) return emptyList()
        val daily = dailySongs()
        val cards = ArrayList<NeteasePlaylist>()
        if (daily.isNotEmpty()) cards += NeteasePlaylist(DAILY_ID, "每日推荐", daily.size, daily.first().coverUrl, false)
        cards += NeteasePlaylist(FM_ID, "私人 FM", 0, daily.getOrNull(1)?.coverUrl ?: daily.firstOrNull()?.coverUrl.orEmpty(), false)
        return cards
    }

    @Volatile private var liked: Set<Long>? = null
    @Volatile private var likedAt = 0L

    private val likedLock = Any()
    private val loadingLiked = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 这首歌是不是红心（按缓存的列表，过期了在后台重新拉） */
    fun isLiked(id: Long): Boolean = liked?.contains(id) ?: false

    /** 拉一次红心列表（10 分钟内不重复拉） */
    fun loadLiked() {
        val now = System.currentTimeMillis()
        if (now - likedAt < 10 * 60_000L && liked != null) return
        if (!loadingLiked.compareAndSet(false, true)) return
        try {
            val uid = resolveUser()
            if (uid == 0L) return
            val o = account("https://music.163.com/weapi/song/like/get", JsonObject().apply { addProperty("uid", uid.toString()) }) ?: return
            val fetched = o.getAsJsonArray("ids")?.mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asString?.toLongOrNull() }?.toHashSet() ?: emptySet()
            synchronized(likedLock) {
                liked = fetched
                likedAt = System.currentTimeMillis()
            }
        } finally {
            loadingLiked.set(false)
        }
    }

    /** 加 / 取消红心；成功返回 true */
    fun setLiked(id: Long, like: Boolean): Boolean {
        val o = account("https://music.163.com/weapi/radio/like?alg=itembased&trackId=$id&time=3",
            JsonObject().apply { addProperty("trackId", id.toString()); addProperty("like", like) }) ?: return false
        if (o.get("code")?.asInt != 200) return false
        synchronized(likedLock) {
            val now = HashSet(liked ?: emptySet())
            if (like) now.add(id) else now.remove(id)
            liked = now
        }
        return true
    }

    fun addToPlaylist(playlist: NeteasePlaylist, track: NeteaseTrack): PlaylistAddResult {
        if (!loggedIn || !playlist.owned || playlist.id <= 0 || track.source != MusicSource.NETEASE)
            throw SourceAccessException("This playlist cannot be edited")
        val detail = getJson("https://music.163.com/api/v6/playlist/detail?id=${playlist.id}&n=1&s=0")
            ?.getAsJsonObject("playlist") ?: throw SourceAccessException("Could not check playlist contents")
        val ids = detail.getAsJsonArray("trackIds") ?: throw SourceAccessException("Could not check playlist contents")
        if (ids.any { it.asJsonObject.get("id")?.asLong == track.id }) return PlaylistAddResult.DUPLICATE
        if (playlist.likedPlaylist) {
            if (!setLiked(track.id, true)) throw SourceAccessException("Could not add to playlist. Please retry.")
        } else {
            val result = account("https://music.163.com/weapi/playlist/manipulate/tracks", JsonObject().apply {
                addProperty("op", "add")
                addProperty("pid", playlist.id.toString())
                addProperty("trackIds", "[${track.id}]")
                addProperty("imme", "true")
            }, setOf(200, 502)) ?: throw SourceAccessException("Could not add to playlist. Please retry.")
            if (result.get("code")?.asInt == 502) return PlaylistAddResult.DUPLICATE
        }
        return PlaylistAddResult.ADDED
    }

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { !it.isJsonNull }?.asString ?: ""

    // ---------------------------------------------------------------- 搜索

    /** 上一次搜索失败的原因（界面上显示）；成功或只是没结果时为空 */
    @Volatile var lastSearchError: String = ""
        private set

    /** 带登录信息的 cookie 头（weapi 请求用） */
    private fun cookieHeader(): String {
        val c = cookie()
        return if (c.isEmpty()) "os=pc; appver=2.10.13" else "$c; os=pc; appver=2.10.13"
    }

    private fun songsOf(o: JsonObject?): List<NeteaseTrack>? {
        val result = o?.get("result") as? JsonObject ?: return null
        val arr = result.getAsJsonArray("songs") ?: return emptyList()
        return arr.mapNotNull { el -> if (el.isJsonObject) NeteaseTrack.parse(el.asJsonObject) else null }
    }

    private fun codeOf(o: JsonObject?): String =
        o?.get("code")?.takeIf { !it.isJsonNull }?.asString ?: "no response"

    /**
     * 搜歌。网易云经常限制某个接口，所以依次试：
     *   1. cloudsearch（直接带封面、时长）
     *   2. weapi 加密版 cloudsearch（和网页版一样的请求方式，最不容易被拦）
     *   3. 老的网页搜索 + 详情接口补全
     */
    fun search(keyword: String, limit: Int = 50): List<NeteaseTrack> {
        if (keyword.isBlank()) return emptyList()
        val q = keyword.trim()
        val errors = mutableListOf<String>()

        // 1. cloudsearch
        try {
            val o = getJson("https://music.163.com/api/cloudsearch/pc?s=" + enc(q) + "&type=1&offset=0&limit=$limit")
            val songs = songsOf(o)
            if (!songs.isNullOrEmpty()) return done(songs)
            if (songs == null) errors += "cloudsearch " + codeOf(o)
        } catch (e: Exception) {
            errors += "cloudsearch " + e.javaClass.simpleName
        }

        // 2. weapi cloudsearch
        try {
            val body = JsonObject().apply {
                addProperty("s", q)
                addProperty("type", "1")
                addProperty("limit", limit.toString())
                addProperty("offset", "0")
                addProperty("total", "true")
                addProperty("csrf_token", "")
            }.toString()
            val res = NeteaseLogin.weapi("https://music.163.com/weapi/cloudsearch/get/web", body, cookieHeader())
            val root = res?.first?.let { JsonParser().parse(it) }
            val o = if (root != null && root.isJsonObject) root.asJsonObject else null
            val songs = songsOf(o)
            if (!songs.isNullOrEmpty()) return done(songs)
            if (songs == null) errors += "weapi " + codeOf(o)
        } catch (e: Exception) {
            errors += "weapi " + e.javaClass.simpleName
        }

        // 3. 老接口：先搜 ID，再用详情补全封面、时长
        try {
            val o = getJson("https://music.163.com/api/search/get/web?s=" + enc(q) + "&type=1&offset=0&limit=$limit")
            val basic = songsOf(o)
            if (basic == null) {
                errors += "web " + codeOf(o)
            } else if (basic.isNotEmpty()) {
                val detailed = HashMap<Long, NeteaseTrack>()
                try {
                    val res = getJson("https://music.163.com/api/song/detail?ids=" + enc(basic.joinToString(",", "[", "]") { it.id.toString() }))
                    res?.getAsJsonArray("songs")?.forEach { el ->
                        if (el.isJsonObject) NeteaseTrack.parse(el.asJsonObject)?.let { detailed[it.id] = it }
                    }
                } catch (_: Exception) {
                }
                return done(basic.map { t -> detailed[t.id]?.takeIf { it.coverUrl.isNotEmpty() } ?: t })
            }
        } catch (e: Exception) {
            errors += "web " + e.javaClass.simpleName
        }

        // 三个接口都没拿到结果：都正常返回只是没歌 → 没有结果；否则显示失败原因
        lastSearchError = errors.joinToString(", ")
        if (errors.isNotEmpty()) DangoLogger.warn("NetEase search failed: {}", lastSearchError)
        return emptyList()
    }

    private fun done(songs: List<NeteaseTrack>): List<NeteaseTrack> {
        lastSearchError = ""
        return songs
    }

    // ---------------------------------------------------------------- 播放地址

    /**
     * @param gainDb  音源给的响度增益（分贝，0 = 没给），用来把不同歌调到差不多响
     * @param peak    音源给的峰值（线性，0 = 没给），增益不能把它推过 1，不然会破音
     * @param replaced 原来那首放不了，换成了平台推荐的另一个版本
     */
    class SongUrl @JvmOverloads constructor(
        val url: String, val trialOnly: Boolean, val gainDb: Float = 0f, val peak: Float = 0f,
        val replaced: Boolean = false, val neteaseStream: NeteaseStream? = null,
        val expectedBytes: Long = 0L,
    ) {
        internal fun withStream(stream: NeteaseStream?) = SongUrl(url, trialOnly, gainDb, peak, replaced, stream, expectedBytes)
    }

    /**
     * 播放地址。登录后能拿到账号有权限的完整音频；拿不到时退回网易云外链（只对免费歌曲有效）。
     * 先请求所选音质，仅使用播放器支持的音频格式。
     */
    internal fun trackById(id: Long): NeteaseTrack? {
        if (id <= 0L) return null
        val response = getJson("https://music.163.com/api/song/detail?ids=" + enc("[$id]"))
            ?: throw IOException("NetEase song detail request failed")
        if (response.int("code") != 200) throw IOException("NetEase song detail request failed")
        return tracksOf(response.getAsJsonArray("songs")).firstOrNull { it.id == id }
    }

    fun songUrl(id: Long): SongUrl? = songUrl(NeteaseTrack(id, "", emptyList(), 0, ""))

    fun songUrl(track: NeteaseTrack): SongUrl? = songUrl(track, MusicPlayer.neteaseQuality)

    internal fun songUrl(track: NeteaseTrack, quality: NeteaseQuality, active: () -> Boolean = { true }): SongUrl? =
        songUrl(track, quality, active, exact = false)

    private fun songUrl(track: NeteaseTrack, quality: NeteaseQuality, active: () -> Boolean, exact: Boolean): SongUrl? {
        if (track.cloud) {
            // 同一云盘条目可能同时给上传标识和曲库标识；不能按歌名猜测另一个版本。
            var info = track
            if (track.cloudId == 0L || track.cloudId == track.id) {
                try {
                    info = cloudDetails(listOf(track.cloudId.takeIf { it > 0 } ?: track.id))
                        .firstOrNull { it.id == track.id || it.cloudId == track.id || (track.cloudId > 0 && it.cloudId == track.cloudId) } ?: track
                } catch (_: Exception) { DangoLogger.warn("NetEase cloud detail lookup failed") }
            }
            val upload = info.cloudId.takeIf { it > 0 } ?: info.id
            val aliases = listOf(info.id, upload).distinct()
            var preview: SongUrl? = null
            var unsupported: SourceAccessException? = null
            for (id in listOf(upload, info.id).distinct()) {
                val result = try { playerUrl(id, quality, active, aliases) } catch (e: SourceAccessException) {
                    if (e.message != "NetEase returned an audio format that this player does not support yet.") throw e
                    unsupported = e
                    null
                } ?: continue
                if (!result.trialOnly) return result
                if (preview == null) preview = result
            }
            if (preview != null) return preview
            unsupported?.let { throw it }
        } else playerUrl(track.id, quality, active)?.let { return it }
        if (!active()) return null
        if (exact) return null
        // 私人上传没有公共曲库替代项；换成另一首会让用户误以为自己的上传播放成功。
        if (track.cloud) throw SourceAccessException("No playable cloud audio was returned. Check this upload in the official NetEase client.")
        alternativeVersion(track.id)?.let { alt ->
            playerUrl(alt, quality, active)?.let { found ->
                return SongUrl(found.url, found.trialOnly, found.gainDb, found.peak, replaced = true,
                    neteaseStream = found.neteaseStream, expectedBytes = found.expectedBytes)
            }
        }
        return SongUrl("https://music.163.com/song/media/outer/url?id=${track.id}.mp3", false)
    }

    private fun playerUrl(id: Long, quality: NeteaseQuality, active: () -> Boolean, aliases: List<Long> = emptyList()): SongUrl? = NeteasePlayback({ stage, body ->
        if (!active()) throw java.util.concurrent.CancellationException()
        if (stage == "v1") NeteasePlayerRequest.post(body, cookie())
        else getJson("https://music.163.com/api/song/enhance/player/url?ids=" + enc("[$id]") + "&br=" + body.number("br"))
    }, loggedIn).resolve(id, aliases, quality)

    /**
     * Whether NetEase now offers more than the [cached] tier. A cached file is waiting to play, so all requests
     * together get a few seconds and a slow service counts as no answer.
     */
    private fun betterTier(id: Long, quality: NeteaseQuality, cached: NeteaseQuality?, active: () -> Boolean): NeteasePlayback.Found {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIER_CHECK_MS)
        return NeteasePlayback({ _, body ->
            if (!active()) throw java.util.concurrent.CancellationException()
            val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (left < 200L) throw java.net.SocketTimeoutException()
            // Connecting and reading each get half of what is left.
            NeteasePlayerRequest.post(body, cookie(), (left / 2L).toInt())
        }, loggedIn).better(id, emptyList(), quality, cached)
    }

    private const val TIER_CHECK_MS = 3000L

    /** 变灰的歌（privileges.st < 0）里网易云推荐的替代版本 id；没有就是 null */
    private fun alternativeVersion(id: Long): Long? = try {
        val o = getJson("https://music.163.com/api/v3/song/detail?c=" + enc("[{\"id\":$id}]"))
        val st = (o?.getAsJsonArray("privileges")?.firstOrNull() as? JsonObject)?.get("st")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
        val rcmd = (o?.getAsJsonArray("songs")?.firstOrNull() as? JsonObject)?.get("noCopyrightRcmd")
        val alt = if (rcmd != null && rcmd.isJsonObject) rcmd.asJsonObject.get("songId")?.takeIf { it.isJsonPrimitive }?.asString?.toLongOrNull() else null
        alt?.takeIf { st < 0 && it > 0 && it != id }
    } catch (e: Exception) {
        DangoLogger.warn("NetEase alternative version lookup failed: {}", e.javaClass.simpleName)
        null
    }

    // ---------------------------------------------------------------- 歌手 / 专辑

    /** 专辑当成歌单打开：ID 换成很小的负数，不会和真的歌单、上面那几个特殊 ID 撞 */
    private const val ALBUM_BASE = -1_000_000_000_000L

    fun albumPlaylistId(albumId: Long): Long = ALBUM_BASE - albumId

    fun albumIdOf(playlistId: Long): Long? =
        if (playlistId <= ALBUM_BASE && playlistId > ALBUM_BASE * 2) ALBUM_BASE - playlistId else null

    private fun JsonObject.int(key: String): Int =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { try { it.asInt } catch (_: Exception) { 0 } } ?: 0

    /** 歌手信息和热门歌曲（不用登录） */
    fun artist(id: Long): SourceArtist? {
        val o = getJson("https://music.163.com/api/v1/artist/$id") ?: return null
        val a = o.get("artist") as? JsonObject ?: return null
        val alias = ArrayList<String>()
        (a.get("alias") as? com.google.gson.JsonArray)?.forEach { if (it.isJsonPrimitive) it.asString.takeIf { s -> s.isNotBlank() }?.let(alias::add) }
        a.str("trans").takeIf { it.isNotBlank() && it !in alias }?.let(alias::add)
        return SourceArtist(
            source = MusicSource.NETEASE,
            id = id.toString(),
            name = a.str("name"),
            picUrl = a.str("picUrl").ifEmpty { a.str("img1v1Url") },
            alias = alias,
            brief = a.str("briefDesc").trim(),
            songCount = a.int("musicSize"),
            albumCount = a.int("albumSize"),
            hotSongs = tracksOf(o.getAsJsonArray("hotSongs")),
        )
    }

    /** 歌手的专辑（新的在前），当成歌单列出来；最多拿 300 张 */
    fun artistAlbums(id: Long): List<NeteasePlaylist> {
        val out = ArrayList<NeteasePlaylist>()
        var offset = 0
        while (offset < 300) {
            val o = getJson("https://music.163.com/api/artist/albums/$id?limit=100&offset=$offset") ?: break
            val arr = o.getAsJsonArray("hotAlbums") ?: break
            for (el in arr) {
                if (!el.isJsonObject) continue
                val al = el.asJsonObject
                val albumId = al.str("id").toLongOrNull() ?: continue
                out += NeteasePlaylist(albumPlaylistId(albumId), al.str("name"), al.int("size"), al.str("picUrl"), false)
            }
            if (arr.size() == 0 || o.get("more")?.takeIf { it.isJsonPrimitive }?.asBoolean != true) break
            offset += arr.size()
        }
        return out
    }

    /** 专辑里的歌（歌曲自己没带封面的用专辑封面） */
    fun albumTracks(albumId: Long): List<NeteaseTrack> {
        val o = getJson("https://music.163.com/api/v1/album/$albumId") ?: return emptyList()
        val cover = (o.get("album") as? JsonObject)?.str("picUrl").orEmpty()
        return tracksOf(o.getAsJsonArray("songs")).onEach { if (it.coverUrl.isEmpty()) it.coverUrl = cover }
    }

    /** 按名字找歌手 ID（歌曲里没带歌手 ID 时用）：名字完全一样的优先，没有就取第一个；找不到返回 0 */
    fun findArtist(name: String): Long {
        if (name.isBlank()) return 0L
        val o = getJson("https://music.163.com/api/cloudsearch/pc?s=" + enc(name.trim()) + "&type=100&offset=0&limit=10") ?: return 0L
        val list = (o.get("result") as? JsonObject)?.getAsJsonArray("artists") ?: return 0L
        val found = list.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
        val exact = found.firstOrNull { it.str("name").equals(name.trim(), ignoreCase = true) } ?: found.firstOrNull()
        return exact?.str("id")?.toLongOrNull() ?: 0L
    }

    // ---------------------------------------------------------------- HTTP

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    data class SongComment(val id: Long, val nickname: String, val avatar: String, val content: String, val time: Long)
    data class CommentPage(val comments: List<SongComment>, val total: Long, val more: Boolean, val nextOffset: Int)

    fun songComments(id: Long, offset: Int): CommentPage {
        require(id > 0L && offset >= 0)
        val response = getJson("https://music.163.com/api/v1/resource/comments/R_SO_4_$id?limit=20&offset=$offset")
            ?: throw SourceAccessException("Could not load comments")
        val rows = response.get("comments")?.takeIf { it.isJsonArray }?.asJsonArray
        if (response.number("code") != 200L || rows == null) throw SourceAccessException("Could not load comments")
        val comments = rows.mapNotNull {
            val row = it.takeIf { item -> item.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val user = row.obj("user")
            val avatar = user?.text("avatarUrl").orEmpty()
            val host = runCatching { java.net.URI(avatar).host }.getOrNull().orEmpty().lowercase(java.util.Locale.ROOT)
            SongComment(row.number("commentId"), user?.text("nickname").orEmpty(),
                avatar.takeIf { host.endsWith(".126.net") || host.endsWith(".163.com") }.orEmpty(),
                row.text("content"), row.number("time"))
        }
        return CommentPage(comments, response.number("total").coerceAtLeast(0L),
            rows.size() > 0 && response.get("more")?.asBoolean == true, offset + rows.size())
    }

    private fun getJson(url: String): JsonObject? {
        val bytes = request(url, accept = "application/json") ?: return null
        val root = JsonParser().parse(String(bytes, StandardCharsets.UTF_8))
        return if (root.isJsonObject) root.asJsonObject else null
    }

    /** 下载（跟随重定向，包括 http↔https）；只对 music.163.com 带 cookie */
    fun request(url: String, accept: String = "*/*", maxBytes: Int = 64 * 1024 * 1024): ByteArray? =
        retryOnReset { requestOnce(url, accept, maxBytes) }

    /**
     * 不带任何账号信息的下载，封面这类公开图片用。
     *
     * 封面地址可能来自别的玩家（附近 / 房间里分享的曲目），所以不管地址落在哪个主机、
     * 中途跳转到哪里，都不附带 cookie —— 否则对方可以让本机带着登录态去请求任意网易云接口。
     */
    fun requestPublic(url: String, accept: String = "*/*", maxBytes: Int = 16 * 1024 * 1024): ByteArray? =
        retryOnReset { requestOnce(url, accept, maxBytes, credentials = false) }

    private inline fun retryOnReset(attempt: () -> ByteArray?): ByteArray? = try {
        attempt()
    } catch (e: java.net.SocketException) {
        // 网易云偶尔直接把连接断掉（Connection reset）：等一下再试一次，大多就好了
        if (!(e.message ?: "").contains("reset", ignoreCase = true)) throw e
        DangoLogger.warn("NetEase connection reset, retrying once")
        Thread.sleep(400)
        attempt()
    }

    private fun audioCacheKey(track: NeteaseTrack, quality: NeteaseQuality, spare: Boolean = false): String? {
        if (track.cloud || track.id <= 0) return null
        val session = cookie().split(';').firstOrNull { it.trimStart().startsWith("MUSIC_U=") }?.trim().orEmpty()
        return NeteaseDiskCache.key(track.id, quality, session, spare)
    }

    internal fun downloadTrack(
        track: NeteaseTrack, quality: NeteaseQuality, active: () -> Boolean,
        timeoutSeconds: Long = 75L, exact: Boolean = false, progress: (Int) -> Unit,
    ): Pair<SongUrl, ByteArray>? {
        val source = object : NeteaseAudioFetch.Source {
            override fun resolve(tier: NeteaseQuality) = songUrl(track, tier, active, exact)
            override fun better(tier: NeteaseQuality, cached: NeteaseQuality?) = betterTier(track.id, tier, cached, active)
            override fun download(url: SongUrl): ByteArray? {
                progress(0)
                return requestAudio(url.url, active, timeoutSeconds, url.expectedBytes, progress)
            }
        }
        return NeteaseAudioFetch(source).fetch(
            track.id, audioCacheKey(track, quality), audioCacheKey(track, quality, spare = true), quality, exact, active,
        )
    }

    internal fun cacheRequestedAudio(track: NeteaseTrack, quality: NeteaseQuality, active: () -> Boolean): Boolean {
        val key = audioCacheKey(track, quality) ?: return false
        val downloaded = downloadTrack(track, quality, active, exact = true) {} ?: return false
        fun ready(slot: String): Boolean {
            val entry = NeteaseDiskCache.peek(slot) ?: return false
            return entry.bytes == downloaded.second.size && entry.bytes <= AudioLimits.trackBytes &&
                entry.stream.quality == downloaded.first.neteaseStream?.quality
        }
        return ready(key) || audioCacheKey(track, quality, spare = true)?.let(::ready) == true
    }

    internal fun requestAudio(url: String, active: () -> Boolean, progress: (Int) -> Unit): ByteArray? =
        requestAudio(url, active, 75L, progress)

    /** [timeoutSeconds]：整首下载的总时限（预取不赶时间，可以给得更长）；超过 64 MiB 的文件按 [AudioPace] 延长 */
    internal fun requestAudio(url: String, active: () -> Boolean, timeoutSeconds: Long, progress: (Int) -> Unit): ByteArray? =
        requestAudio(url, active, timeoutSeconds, 0L, progress)

    private fun requestAudio(url: String, active: () -> Boolean, timeoutSeconds: Long, expectedBytes: Long, progress: (Int) -> Unit): ByteArray? {
        val transfer = AudioTransfer(active, progress, timeoutSeconds, expectedBytes)
        return try {
            try {
                requestOnce(url, "*/*", AudioLimits.trackBytes, transfer)
            } catch (error: java.io.IOException) {
                if (!transfer.canResume()) throw error
                transfer.check()
                DangoLogger.info("Resuming NetEase audio at byte {}", transfer.buffer.size())
                requestOnce(url, "*/*", AudioLimits.trackBytes, transfer)
            }
        } catch (error: SSLException) {
            throw SourceAccessException("网易云音源连接发生 TLS 错误，请稍后重试。")
        } catch (error: java.net.SocketTimeoutException) {
            throw SourceAccessException("网易云音源下载超时，请重试。")
        } catch (error: java.io.IOException) {
            throw SourceAccessException("网易云音源传输中断，请重试。")
        }
    }

    /** With a known length the array it was given is the result, so a finished track is never held twice. */
    private class TrackBuffer(size: Int) : ByteArrayOutputStream(size) {
        val capacity get() = buf.size
        fun bytes(): ByteArray = if (count == buf.size) buf else toByteArray()

        // Unknown-length responses can grow, but ByteArrayOutputStream's doubling must not exceed the cap.
        fun append(bytes: ByteArray, length: Int, limit: Int) {
            if (count + length > buf.size && buf.size > limit / 2) buf = buf.copyOf(limit)
            write(bytes, 0, length)
        }
    }

    private class AudioTransfer(
        val active: () -> Boolean, val progress: (Int) -> Unit, timeoutSeconds: Long, val expectedBytes: Long,
    ) {
        private val pace = AudioPace(TimeUnit.SECONDS.toNanos(timeoutSeconds), System.nanoTime())
        private var lastPercent = -1
        var buffer = TrackBuffer(64 * 1024)
            private set
        private var limit = 0
        private var total = -1L
        private var validator: String? = null

        fun canResume() = total > 0 && buffer.size() in 1 until total

        fun prepare(connection: HttpURLConnection) {
            if (buffer.size() == 0) return
            connection.setRequestProperty("Range", "bytes=${buffer.size()}-")
            validator?.let { connection.setRequestProperty("If-Range", it) }
        }

        fun begin(connection: HttpURLConnection, code: Int, maxBytes: Int) {
            limit = maxBytes
            if (code == 206) {
                val range = CONTENT_RANGE.matchEntire(connection.getHeaderField("Content-Range").orEmpty())
                val start = range?.groupValues?.get(1)?.toLongOrNull()
                val end = range?.groupValues?.get(2)?.toLongOrNull()
                val length = range?.groupValues?.get(3)?.toLongOrNull()
                if (start != buffer.size().toLong() || length != total || end != total - 1L) {
                    throw SourceAccessException("网易云音源返回的续传范围不一致，请重试。")
                }
            } else {
                lastPercent = -1
                val announced = connection.contentLengthLong
                total = if (announced > 0L) announced else expectedBytes.takeIf { it > 0L } ?: -1L
                if (total > limit) throw AudioSizeFailure(total, limit.toLong())
                validator = connection.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") }
                    ?: connection.getHeaderField("Last-Modified")
                pace.expect(if (total > 0L) total else limit.toLong(), System.nanoTime())
                val size = if (total > 0) total.toInt() else 64 * 1024
                if (buffer.capacity == size) buffer.reset() else {
                    // Let go of the old buffer first, so the two are never alive together.
                    buffer = TrackBuffer(0)
                    buffer = try { TrackBuffer(size) } catch (_: OutOfMemoryError) {
                        throw SourceAccessException("Not enough game memory to load this audio.")
                    }
                }
            }
        }

        fun check() {
            if (!active()) throw CancellationException()
            if (pace.expired(System.nanoTime(), buffer.size().toLong())) throw java.net.SocketTimeoutException()
        }

        fun append(bytes: ByteArray, length: Int) {
            val received = buffer.size().toLong() + length
            if (received > limit) throw AudioSizeFailure(received, limit.toLong())
            if (total > 0 && received > total) throw SourceAccessException("网易云音源长度与声明不符，请重试。")
            buffer.append(bytes, length, limit)
            if (total <= 0) return
            val percent = (100L * buffer.size() / total).toInt().coerceIn(0, 100)
            if (percent == lastPercent) return
            lastPercent = percent
            progress(percent)
        }

        fun finish() {
            if (total > 0 && buffer.size().toLong() != total) throw java.io.EOFException()
        }

        companion object {
            private val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)")
        }
    }

    private fun requestOnce(
        url: String, accept: String, maxBytes: Int, audio: AudioTransfer? = null, credentials: Boolean = true,
    ): ByteArray? {
        var current = url
        repeat(6) {
            audio?.check()
            val endpoint = URL(current)
            if (endpoint.protocol != "https" && endpoint.protocol != "http") return null
            val conn = endpoint.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 8000
                conn.readTimeout = if (audio == null) 15000 else 8000
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Accept", accept)
                audio?.prepare(conn)
                if (credentials && endpoint.protocol == "https" && endpoint.host.equals("music.163.com", ignoreCase = true)
                    && endpoint.userInfo == null && (endpoint.port == -1 || endpoint.port == 443)
                ) {
                    conn.setRequestProperty("Referer", "https://music.163.com/")
                    val c = cookie()
                    conn.setRequestProperty("Cookie", if (c.isEmpty()) "os=pc; appver=2.10.13" else "$c; os=pc; appver=2.10.13")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    current = URL(endpoint, loc).toString()
                    return@repeat
                }
                if (code !in 200..299) {
                    if (audio != null) {
                        val message = when (code) {
                            401, 403, 404, 410 -> "网易云未提供可播放的音源（HTTP $code）。"
                            else -> "网易云音源服务器返回 HTTP $code，请稍后重试。"
                        }
                        throw AudioHttpFailure(code, endpoint.host, message)
                    }
                    return null
                }
                audio?.begin(conn, code, maxBytes)
                conn.inputStream.use { input ->
                    val out = if (audio == null) ByteArrayOutputStream() else null
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        audio?.check()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (audio != null) audio.append(buf, n)
                        else {
                            if (out!!.size().toLong() + n > maxBytes) return null
                            out.write(buf, 0, n)
                        }
                    }
                    audio?.finish()
                    return audio?.buffer?.bytes() ?: out!!.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
        }
        return null
    }
}
