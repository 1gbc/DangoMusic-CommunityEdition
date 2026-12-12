package dangomusicce.network

import net.minecraftforge.common.config.Configuration
import java.io.File

object ServerConfig {
    lateinit var policy: ServerPolicy
        private set
    private lateinit var config: Configuration

    fun load(file: File) {
        file.parentFile?.mkdirs()
        config = Configuration(file)
        reload()
    }

    fun reload() {
        config.load()
        policy = ConfiguredServerPolicy(object : ServerSettings {
            override fun flag(key: String, default: Boolean, help: String): () -> Boolean {
                val value = config.getBoolean(key, "general", default, help)
                return { value }
            }

            override fun integer(key: String, default: Int, min: Int, max: Int, help: String): () -> Int {
                val value = config.getInt(key, "general", default, min, max, help)
                return { value }
            }
        })
        if (config.hasChanged()) config.save()
    }
}
