package dangomusicce.network

import kotlin.reflect.KProperty

/** The format, file location and reload mechanism belong to the loader. */
interface ServerSettings {
    fun flag(key: String, default: Boolean, help: String): () -> Boolean
    fun integer(key: String, default: Int, min: Int, max: Int, help: String): () -> Int
}

/** One schema for legacy Forge configuration, Forge TOML and NeoForge TOML.
 * Keep getters lazy: modern specs can only be read after the loader has loaded the config.
 */
class ConfiguredServerPolicy(source: ServerSettings) : ServerPolicy {
    private operator fun <T> (() -> T).getValue(owner: ConfiguredServerPolicy, property: KProperty<*>): T = invoke()

    override val enabled by source.flag("enabled", true,
        "Enable the optional server-side nearby/group component.")
    override val radius by source.integer("radiusBlocks", 32, 4, 128,
        "Maximum distance (blocks) for nearby sharing.")
    override val maxHosts by source.integer("maxHostsPerListener", 4, 1, 8,
        "Maximum simultaneous nearby hosts per listener.")
    override val maxGroup by source.integer("maxGroupSize", 8, 2, 16,
        "Maximum members in one music group.")
    override val allowLyrics by source.flag("allowLyrics", true,
        "Allow hosts to share line-level lyrics.")
    override val relayEnabled by source.flag("relayEnabled", false,
        "Allow the L3 server relay fallback. Off by default.")
    override val relayMaxListeners by source.integer("relayMaxListeners", 2, 1, 8,
        "Maximum concurrent L3 relay listeners.")
    override val relayMaxMb by source.integer("relayMaxMb", 16, 1, 64,
        "Maximum size of one relayed track (MB).")
    override val relayChunksPerTick by source.integer("relayChunksPerTick", 2, 1, 16,
        "4 KiB chunks sent per server tick per relay.")
    override val relayAllowLocal by source.flag("relayAllowLocal", false,
        "Test only: allow 127.0.0.1 relay URLs.")
}
