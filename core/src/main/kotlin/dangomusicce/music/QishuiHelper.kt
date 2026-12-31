package dangomusicce.music

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dangomusicce.DangoLogger
import dangomusicce.DangoMusic

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Owns the local Node helper that talks to Qishui.
 *
 * The helper is deliberately a separate process: the official Windows client's native signing module
 * (bdms.node) only loads in Node/Electron. The random token keeps other local pages out of the
 * loopback server. The helper never listens on a non-loopback interface.
 */
internal object QishuiHelper {
    private const val SCRIPT_RESOURCE = "/assets/dangomusicce/qishui-helper/qishui-helper.js"
    private const val READY_PREFIX = "QISHUI_HELPER_READY "
    private val lock = Any()
    private val monitor = Object()
    private val token = UUID.randomUUID().toString().replace("-", "")
    @Volatile private var port = 0
    @Volatile private var process: Process? = null

    fun get(path: String, timeoutMs: Int = 60_000): JsonObject {
        val basePort = ensureStarted()
        val separator = if (path.indexOf('?') >= 0) "&" else "?"
        val url = URL("http://127.0.0.1:$basePort$path${separator}token=$token")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = timeoutMs
        conn.useCaches = false
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            val input = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = input?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching {
                    JsonParser().parse(text).asJsonObject.text("error")
                }.getOrDefault("")
                throw SourceAccessException(message.ifEmpty { "汽水音乐服务未能响应（HTTP $code）。" })
            }
            return JsonParser().parse(text).asJsonObject
        } catch (e: SourceAccessException) {
            throw e
        } catch (e: Exception) {
            DangoLogger.warn("Qishui helper request failed: {}", e.toString())
            throw SourceAccessException("连接汽水音乐辅助程序失败，请重试。")
        } finally {
            conn.disconnect()
        }
    }

    private fun ensureStarted(): Int {
        val current = process
        if (current != null && current.isAlive && port > 0) return port
        synchronized(lock) {
            val again = process
            if (again != null && again.isAlive && port > 0) return port
            port = 0
            val script = helperScript()
            val command = listOf(findNode(), script.absolutePath)
            val builder = ProcessBuilder(command)
            builder.directory(script.parentFile)
            builder.redirectErrorStream(false)
            val env = builder.environment()
            env["QISHUI_HELPER_TOKEN"] = token
            env["QISHUI_CACHE_DIR"] = DangoMusic.instance.clientDir.resolve("qishui-helper/cache").toAbsolutePath().toString()
            env["QISHUI_ACCOUNTS_DIR"] = DangoMusic.instance.accountsDir.toAbsolutePath().toString()
            val started = try {
                builder.start()
            } catch (e: Exception) {
                DangoLogger.warn("Qishui helper could not start: {}", e.toString())
                throw SourceAccessException("无法启动汽水音乐辅助程序。请确认已安装 Node.js 14 或更新版本。")
            }
            process = started
            startReader(started)
            startErrorReader(started)
            val deadline = System.nanoTime() + 20_000_000_000L
            synchronized(monitor) {
                while (port == 0 && started.isAlive && System.nanoTime() < deadline) {
                    try {
                        monitor.wait(100L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
            if (port > 0) {
                Runtime.getRuntime().addShutdownHook(Thread { stop() })
                return port
            }
            started.destroyForcibly()
            process = null
            throw SourceAccessException("汽水音乐辅助程序未能启动。请确认已安装 Node.js 14+ 和官方汽水音乐 Windows 客户端。")
        }
    }

    private fun stop() {
        try { process?.destroy() } catch (_: Exception) { /* shutting down */ }
    }

    private fun startReader(proc: Process) {
        Thread({
            try {
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val trimmed = line.trim()
                        if (trimmed.startsWith(READY_PREFIX)) {
                            val value = trimmed.substring(READY_PREFIX.length).trim().toIntOrNull() ?: 0
                            if (value > 0) {
                                synchronized(monitor) {
                                    port = value
                                    monitor.notifyAll()
                                }
                            }
                        } else if (trimmed.isNotEmpty()) {
                            DangoLogger.info("Qishui helper: {}", trimmed)
                        }
                    }
                }
            } catch (_: Exception) { /* process ended */ }
        }, "DangoMusic-Qishui-stdout").apply { isDaemon = true }.start()
    }

    private fun startErrorReader(proc: Process) {
        Thread({
            try {
                proc.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) DangoLogger.warn("Qishui helper: {}", line.trim())
                }
            } catch (_: Exception) { /* process ended */ }
        }, "DangoMusic-Qishui-stderr").apply { isDaemon = true }.start()
    }

    private fun helperScript(): File {
        val override = System.getenv("QISHUI_HELPER_SCRIPT").orEmpty()
        if (override.isNotBlank()) {
            val file = File(override)
            if (file.isFile) return file
        }
        val directory = DangoMusic.instance.clientDir.resolve("qishui-helper").toFile()
        directory.mkdirs()
        val destination = File(directory, "qishui-helper.js")
        val resource = QishuiHelper::class.java.getResourceAsStream(SCRIPT_RESOURCE)
            ?: throw SourceAccessException("安装包缺少汽水音乐辅助程序。")
        val bytes = resource.use { it.readBytes() }
        val upToDate = destination.isFile && destination.length() == bytes.size.toLong() &&
            runCatching { destination.readBytes().contentEquals(bytes) }.getOrDefault(false)
        if (!upToDate) {
            val temporary = File(directory, "qishui-helper.js.tmp")
            temporary.writeBytes(bytes)
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (e: Exception) {
                temporary.delete()
                DangoLogger.warn("Qishui helper script could not be installed: {}", e.toString())
                throw SourceAccessException("无法准备汽水音乐辅助程序，请检查游戏配置目录的写入权限。")
            }
        }
        if (!destination.isFile) throw SourceAccessException("安装包缺少汽水音乐辅助程序。")
        return destination
    }

    private fun findNode(): String {
        val explicit = System.getenv("QISHUI_NODE").orEmpty()
        if (explicit.isNotBlank() && File(explicit).isFile) return explicit
        val programFiles = System.getenv("ProgramFiles").orEmpty()
        val localAppData = System.getenv("LOCALAPPDATA").orEmpty()
        val candidates = listOf(
            if (programFiles.isBlank()) "" else "$programFiles\\nodejs\\node.exe",
            if (localAppData.isBlank()) "" else "$localAppData\\Programs\\nodejs\\node.exe",
            "C:\\Program Files\\nodejs\\node.exe",
            "C:\\Program Files (x86)\\nodejs\\node.exe",
        )
        for (candidate in candidates) {
            if (candidate.isNotBlank() && File(candidate).isFile) return candidate
        }
        return "node"
    }
}
