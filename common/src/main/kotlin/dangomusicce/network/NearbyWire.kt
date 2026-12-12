package dangomusicce.network

import com.google.gson.Gson
import dangomusicce.DangoLogger
import dangomusicce.multiplayer.NearbyProtocol

/** The JSON protocol and byte limit are identical across loader-specific envelopes. */
object NearbyWire {
    internal val gson = Gson()

    fun fits(json: String): Boolean {
        val bytes = json.toByteArray(Charsets.UTF_8).size
        if (bytes <= NearbyProtocol.MAX_PACKET_BYTES) return true
        DangoLogger.warn("DangoMusic packet dropped: {} bytes (limit {})", bytes, NearbyProtocol.MAX_PACKET_BYTES)
        return false
    }
}
