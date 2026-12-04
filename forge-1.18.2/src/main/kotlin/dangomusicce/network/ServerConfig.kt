package dangomusicce.network

import net.minecraftforge.common.ForgeConfigSpec

object ServerConfig {
    private val builder = ForgeConfigSpec.Builder()
    private val enabledValue = builder.define("enabled", true)
    private val radiusValue = builder.defineInRange("radiusBlocks", 32, 4, 128)
    private val maxHostsValue = builder.defineInRange("maxHostsPerListener", 4, 1, 8)
    private val maxGroupValue = builder.defineInRange("maxGroupSize", 8, 2, 16)
    private val allowLyricsValue = builder.define("allowLyrics", true)
    private val relayValue = builder.comment("Optional L3 audio relay; disabled by default.").define("relayEnabled", false)
    private val relayListenersValue = builder.defineInRange("relayMaxListeners", 2, 1, 8)
    private val relayMbValue = builder.defineInRange("relayMaxMb", 16, 1, 64)
    private val relayChunksValue = builder.defineInRange("relayChunksPerTick", 2, 1, 16)
    private val relayLocalValue = builder.define("relayAllowLocal", false)
    @JvmField val SPEC = builder.build()

    val enabled get() = enabledValue.get()
    val radius get() = radiusValue.get()
    val maxHosts get() = maxHostsValue.get()
    val maxGroup get() = maxGroupValue.get()
    val allowLyrics get() = allowLyricsValue.get()
    val relayEnabled get() = relayValue.get()
    val relayMaxListeners get() = relayListenersValue.get()
    val relayMaxMb get() = relayMbValue.get()
    val relayChunksPerTick get() = relayChunksValue.get()
    val relayAllowLocal get() = relayLocalValue.get()
}
