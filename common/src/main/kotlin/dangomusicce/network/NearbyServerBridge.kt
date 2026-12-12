package dangomusicce.network

import java.util.UUID

/**
 * A server-thread snapshot. Keep the full dimension key for comparisons. The legacy
 * integer identifier is only the representation used by the existing wire protocol.
 */
class NearbyPlayer(
    val uuid: UUID,
    val name: String,
    val dimension: Int,
    val x: Double,
    val y: Double,
    val z: Double,
    val worldKey: String = dimension.toString(),
) {
    internal fun distanceSquared(other: NearbyPlayer): Double {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }
}

/** Read current values from the loader so a policy reload takes effect without restarting. */
interface ServerPolicy {
    val enabled: Boolean
    val radius: Int
    val maxHosts: Int
    val maxGroup: Int
    val allowLyrics: Boolean
    val relayEnabled: Boolean
    val relayMaxListeners: Int
    val relayMaxMb: Int
    val relayChunksPerTick: Int
    val relayAllowLocal: Boolean
}

interface NearbyServerBridge {
    val policy: ServerPolicy
    fun nowMillis(): Long = System.currentTimeMillis()
    fun players(): List<NearbyPlayer>
    fun send(player: UUID, type: Int, json: String)
    fun message(player: UUID, text: String)
}
