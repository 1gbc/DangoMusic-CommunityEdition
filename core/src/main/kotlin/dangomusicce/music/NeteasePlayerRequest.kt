package dangomusicce.music

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** 仅封装网易云客户端请求协议；不处理或解密歌曲文件。 */
internal object NeteasePlayerRequest {
    private const val PATH = "/api/song/enhance/player/url/v1"
    // 2.10.13 can receive a successful lossless response even when Master is available (#48).
    // Use the same PC playback version for the HTTP cookie and the request header.
    private const val PLAYBACK_VERSION = "3.1.43"

    internal fun encode(json: String): String = encodePath(PATH, json)

    private fun encodePath(path: String, json: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(("nobody" + path + "use" + json + "md5forencrypt").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val plain = path + "-36cd479b6b5-" + json + "-36cd479b6b5-" + digest
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("e82ckenh8dichen8".toByteArray(Charsets.US_ASCII), "AES"))
        return cipher.doFinal(plain.toByteArray(Charsets.UTF_8)).joinToString("") { "%02X".format(it.toInt() and 255) }
    }
    /** [patienceMs] shortens both timeouts for a caller that already has something to play; 0 keeps the defaults. */
    fun post(body: JsonObject, session: String, patienceMs: Int = 0): JsonObject? =
        postPath(PATH, body, session, PLAYBACK_VERSION, patienceMs)

    fun cloudLyric(body: JsonObject, session: String): JsonObject? =
        postPath("/api/cloud/lyric/get", body, session, "2.10.13")

    private fun postPath(path: String, body: JsonObject, session: String, appVersion: String, patienceMs: Int = 0): JsonObject? {
        val conn = URL("https://interface.music.163.com/eapi" + path.removePrefix("/api")).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = if (patienceMs > 0) minOf(8000, patienceMs) else 8000
            conn.readTimeout = if (patienceMs > 0) minOf(15000, patienceMs) else 15000
            conn.instanceFollowRedirects = false; conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val client = "os=pc; appver=$appVersion"
            conn.setRequestProperty("Cookie", if (session.isEmpty()) client else "$session; $client")
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            conn.setRequestProperty("Referer", "https://music.163.com/")
            // EAPI 的会话还需放进加密请求头；只从现有本地登录读取，不创建或共享身份。
            val payload = JsonParser().parse(body.toString()).asJsonObject
            val header = JsonObject().apply {
                addProperty("os", "pc"); addProperty("appver", appVersion)
                addProperty("requestId", System.currentTimeMillis().toString() + "_" + java.util.concurrent.ThreadLocalRandom.current().nextInt(1000))
                for (part in session.split(';')) {
                    val key = part.substringBefore('=').trim()
                    if (key in setOf("MUSIC_U", "MUSIC_A", "__csrf")) addProperty(key, part.substringAfter('=', "").trim())
                }
            }
            payload.add("header", header)
            conn.outputStream.use { it.write(("params=" + URLEncoder.encode(encodePath(path, payload.toString()), "UTF-8")).toByteArray(Charsets.US_ASCII)) }
            if (conn.responseCode !in 200..299) return JsonObject().apply { addProperty("code", conn.responseCode) }
            val text = conn.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= 1024 * 1024) { "NetEase response too large" }
                    output.write(buffer, 0, count)
                }
                String(output.toByteArray(), Charsets.UTF_8)
            }
            return JsonParser().parse(text).takeIf { it.isJsonObject }?.asJsonObject
        } finally { conn.disconnect() }
    }
}
