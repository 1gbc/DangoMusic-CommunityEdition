package dangomusicce.network

import dangomusicce.multiplayer.NearbyProtocol
import dangomusicce.multiplayer.RelayChunk
import java.io.ByteArrayOutputStream
import java.util.Base64

/** A transfer must be contiguous and keep its declared size until completion. */
internal class RelayAssembly {
    private val out = ByteArrayOutputStream()
    private var total = -1

    fun append(chunk: RelayChunk): ByteArray? {
        require(chunk.total in 1..NearbyProtocol.MAX_RELAY_BYTES) { "Invalid relay size" }
        require(total == -1 || total == chunk.total) { "Relay size changed" }
        require(chunk.index == out.size()) { "Unexpected relay offset" }
        val bytes = Base64.getDecoder().decode(requireNotNull(chunk.data as String?) { "Missing relay data" })
        require(bytes.isNotEmpty() && bytes.size <= NearbyProtocol.RELAY_CHUNK_BYTES) { "Invalid relay chunk size" }
        require(bytes.size <= chunk.total - out.size()) { "Relay exceeds declared size" }
        total = chunk.total
        out.write(bytes)
        return if (out.size() == total) out.toByteArray() else null
    }
}
