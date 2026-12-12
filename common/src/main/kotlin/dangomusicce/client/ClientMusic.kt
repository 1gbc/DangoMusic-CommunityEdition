package dangomusicce.client

import dangomusicce.DangoClient
import dangomusicce.DangoMusic
import dangomusicce.gfx.Gfx
import dangomusicce.module.impls.music.NeteaseMusicModule
import dangomusicce.music.MusicPlayer
import dangomusicce.music.NativeLogin
import dangomusicce.music.NearbyAudioPlayer
import dangomusicce.music.NeteaseLogin
import dangomusicce.network.NearbyClient
import dangomusicce.platform.Platform
import java.nio.file.Files
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Client lifecycle shared by every loader. Native events and screens stay in the adapters. */
object ClientMusic {
    private val controls = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(16),
        { command -> Thread(command, "DangoMusic-controls").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )

    fun start(platform: Platform, gfx: Gfx, send: (Int, String) -> Unit, initialVolume: Float? = null) {
        val dir = platform.configDir
        val firstRun = !Files.isRegularFile(dir.resolve("settings.json"))
        BilibiliRequests.loadRoom(dir.resolve("bilibili-room.txt"))
        DangoClient.start(platform, gfx)
        NearbyClient.init(send)
        if (firstRun && initialVolume != null) setVolume(initialVolume)
        // Resume belongs in NeteaseMusicModule.onEnable, after the first few ticks.
        Runtime.getRuntime().addShutdownHook(Thread({
            controls.shutdownNow()
            runCatching { NeteaseLogin.cancel() }
            runCatching { NativeLogin.cancel() }
            runCatching { NearbyAudioPlayer.stop() }
            runCatching { BilibiliRequests.shutdown() }
            runCatching { MusicPlayer.shutdown() }
        }, "DangoMusic-shutdown"))
    }

    fun control(action: () -> Unit) = controls.execute { action() }

    fun setVolume(value: Float) {
        DangoMusic.instance.moduleManager.get(NeteaseMusicModule::class.java).setVolume(value)
    }

    fun settingsExportSnapshot(): String {
        val instance = DangoMusic.instance
        instance.moduleManager.get(NeteaseMusicModule::class.java).syncPlayerKeys()
        return instance.configManager.exportSnapshot(instance.platform.exportPlayerKeyBindings())
    }
}
