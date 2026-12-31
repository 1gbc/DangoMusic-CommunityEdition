package dangomusicce

import dangomusicce.music.MusicSource
import dangomusicce.music.MusicSources
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QishuiSourceConfigTest {
    @Test
    fun `qishui keeps existing numeric source selections stable`() {
        assertEquals(0, MusicSource.NETEASE.configId)
        assertEquals(1, MusicSource.QQ.configId)
        assertEquals(3, MusicSource.APPLE.configId)
        assertEquals(4, MusicSource.QISHUI.configId)
        assertEquals(MusicSource.APPLE, MusicSource.fromConfig(3))
        assertEquals(MusicSource.QISHUI, MusicSource.fromConfig(4))
        assertEquals(MusicSource.NETEASE, MusicSource.fromConfig(99))
        assertTrue(MusicSource.QISHUI in MusicSource.selectable)
    }

    @Test
    fun `qishui ids are stable and distinct from other sources`() {
        assertEquals(
            MusicSources.stableId(MusicSource.QISHUI, "7079108541549643812"),
            MusicSources.stableId(MusicSource.QISHUI, "7079108541549643812"),
        )
        assertNotEquals(
            MusicSources.stableId(MusicSource.QISHUI, "7079108541549643812"),
            MusicSources.stableId(MusicSource.NETEASE, "7079108541549643812"),
        )
    }
}
