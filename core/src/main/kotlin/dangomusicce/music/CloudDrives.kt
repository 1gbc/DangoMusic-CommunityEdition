package dangomusicce.music

import dangomusicce.i18n.I18n

/** Fixed navigation entries; never confused with provider playlist IDs. */
object CloudDrives {
    const val QQ_ID = -163004L
    fun id(source: MusicSource): Long = when (source) {
        MusicSource.NETEASE -> NeteaseApi.CLOUD_ID
        MusicSource.QQ -> QQ_ID
        MusicSource.APPLE, MusicSource.QISHUI -> Long.MIN_VALUE
    }
    fun entry(source: MusicSource): NeteasePlaylist? {
        if (source == MusicSource.APPLE || source == MusicSource.QISHUI) return null
        val loggedIn = if (source == MusicSource.NETEASE) NeteaseApi.loggedIn else NativeAccounts.get(source) != null
        return if (loggedIn) NeteasePlaylist(id(source), I18n.text("Cloud drive"), 0, "", false) else null
    }
    fun note(source: MusicSource): String = when (source) {
        MusicSource.QQ -> "Only uploads matched to QQ Music's catalog are shown. Original unmatched files are not supported."
        else -> ""
    }
    fun privateTrack(track: NeteaseTrack): Boolean = track.cloud
}
