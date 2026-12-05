package dangomusicce.music


/** 与正式播放共用解码器探测，不能仅凭 URL 后缀或服务器成功状态判断格式。 */
internal object Mp3Probe {
    fun decodable(bytes: ByteArray): Boolean {
        return try { AudioDecoder.open(bytes).use { it.read()?.length?.let { length -> length > 0 } == true } } catch (_: Exception) { false }
    }

    internal fun skipId3v2(bytes: ByteArray): Int {
        if (bytes.size < 10 || bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) {
            return 0
        }
        val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
            ((bytes[7].toInt() and 0x7F) shl 14) or
            ((bytes[8].toInt() and 0x7F) shl 7) or
            (bytes[9].toInt() and 0x7F)
        val footer = if ((bytes[5].toInt() and 0x10) != 0) 10 else 0
        val offset = 10 + tagSize + footer
        return if (offset in 10 until bytes.size) offset else 0
    }

    fun kind(bytes: ByteArray): String {
        fun tag(offset: Int, text: String) = bytes.size >= offset + text.length && text.indices.all { bytes[offset + it].toInt() and 255 == text[it].toInt() }
        val flacOffset = skipId3v2(bytes)
        return when {
            tag(flacOffset, "fLaC") -> "flac"
            tag(0, "fLaC") -> "flac"
            tag(0, "OggS") -> {
                // 第一个 Ogg 页的段表之后才是识别包，不能只凭 OggS 推断编码。
                val packet = if (bytes.size > 26) 27 + (bytes[26].toInt() and 255) else bytes.size
                when {
                    tag(packet, "\u0001vorbis") -> "ogg-vorbis"
                    tag(packet, "OpusHead") -> "ogg-opus"
                    else -> "ogg"
                }
            }
            tag(4, "ftyp") -> "mp4"
            tag(0, "RIFF") -> "riff"
            tag(0, "ID3") -> "id3"
            bytes.firstOrNull()?.toInt()?.and(255) == 255 -> "mpeg-like"
            else -> "unknown"
        }
    }
}
