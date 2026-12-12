package dangomusicce.network

import dangomusicce.multiplayer.*
import dangomusicce.multiplayer.NearbyProtocol.C2S
import dangomusicce.multiplayer.NearbyProtocol.S2C
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

/** Exercise the same JSON that goes through all three transports, without a game or an account. */
class NearbyServerTest {
    private class Policy : ServerPolicy {
        override var enabled = true
        override var radius = 32
        override var maxHosts = 4
        override var maxGroup = 8
        override var allowLyrics = true
        override var relayEnabled = false
        override val relayMaxListeners = 2
        override val relayMaxMb = 16
        override val relayChunksPerTick = 2
        override val relayAllowLocal = false
    }

    private class Packet(val player: UUID, val kind: Int, val json: String)
    private val packets = mutableListOf<Packet>()
    private val feedback = mutableMapOf<UUID, String>()
    private val policy = Policy()
    private val host = NearbyPlayer(UUID.randomUUID(), "Host", 0, 0.0, 65.0, 0.0)
    private val guest = NearbyPlayer(UUID.randomUUID(), "Guest", 0, 3.0, 65.0, 4.0)
    private val players = mutableListOf(guest, host)
    private val track = SharedTrack(nativeId = "42", id = 42, name = "Track", durationMs = 120000)
    private var time = 1_000_000L
    private val adapter = object : NearbyServerBridge {
        override val policy get() = this@NearbyServerTest.policy
        override fun nowMillis() = time
        override fun players() = players
        override fun send(player: UUID, type: Int, json: String) {
            assertTrue(json.toByteArray().size <= NearbyProtocol.MAX_PACKET_BYTES)
            packets.add(Packet(player, type, json))
        }
        override fun message(player: UUID, text: String) { feedback[player] = text }
    }

    @TempDir lateinit var directory: Path

    @BeforeEach fun start() {
        NearbyServer.start(adapter, directory.resolve("groups.json").toFile())
        players.forEach { send(it, C2S.HELLO, Hello()) }
    }

    @AfterEach fun stop() = NearbyServer.reset()

    private fun send(player: NearbyPlayer, type: Int, body: Any) {
        NearbyServer.handle(player, type, NearbyWire.gson.toJson(body))
    }

    private fun broadcast() {
        time += 500
        repeat(10) { NearbyServer.tick() }
    }

    private inline fun <reified T> last(type: Int, player: NearbyPlayer = guest): T {
        val packet = packets.last { it.player == player.uuid && it.kind == type }
        return NearbyWire.gson.fromJson(packet.json, T::class.java)
    }

    private fun update() = last<NearbyUpdate>(S2C.NEARBY)
    private fun share(playing: Boolean = false) {
        send(host, C2S.PREFS, Prefs(shareMusic = true, shareLyrics = true))
        send(host, C2S.NOW_PLAYING, NowPlayingState(track, 1234, playing))
    }

    @Test fun `disabled servers still announce policy and can enable without reconnecting`() {
        policy.enabled = false
        NearbyServer.broadcastWelcome()
        assertFalse(last<Welcome>(S2C.WELCOME).enabled)
        share()
        broadcast()
        assertFalse(packets.any { it.kind == S2C.NEARBY })
        policy.enabled = true
        NearbyServer.broadcastWelcome()
        assertTrue(last<Welcome>(S2C.WELCOME).features!!.contains("rooms"))
        share(playing = true)
        broadcast()
        assertEquals(1734L, update().hosts.single().positionMs)
    }

    @Test fun `every listener sees the same current positions and exact dimension keys`() {
        policy.radius = 5
        share()
        broadcast()
        assertEquals(host.uuid.toString(), update().hosts.single().uuid)
        players[1] = NearbyPlayer(host.uuid, host.name, 0, 100.0, 65.0, 0.0)
        broadcast()
        assertTrue(update().hosts.isEmpty())
        players[1] = NearbyPlayer(host.uuid, host.name, 0, 0.0, 65.0, 0.0, "other:world")
        broadcast()
        assertTrue(update().hosts.isEmpty())
        players[1] = host
        broadcast()
        assertEquals(1234L, update().hosts.single().positionMs)
        val count = packets.size
        broadcast()
        assertEquals(count, packets.size, "an unchanged paused track should not broadcast again")
    }

    @Test fun `rooms support invitations listening across dimensions leaving and save isolation`() {
        players[0] = NearbyPlayer(guest.uuid, guest.name, -1, 1000.0, 65.0, 0.0)
        assertNull(NearbyServer.groupCreate(host, "测试房间"))
        val group = MusicGroups.groupsOf(host.uuid).single()
        send(host, C2S.GROUP_ACTION, GroupAction("invite", target = guest.name))
        broadcast()
        assertEquals(group.id, update().groupUi!!.invites.single().groupId)
        send(guest, C2S.GROUP_ACTION, GroupAction("accept", group.id))
        assertTrue(feedback[guest.uuid]!!.contains("测试房间"))
        send(host, C2S.NOW_PLAYING, NowPlayingState(track, 250, true))
        broadcast()
        assertTrue(update().hosts.single().inGroup)
        assertEquals(host.uuid.toString(), update().group!!.speakerUuid)
        send(guest, C2S.GROUP_ACTION, GroupAction("select", group.id))
        NearbyServer.onLogout(guest.uuid)
        NearbyServer.reset()
        start()
        broadcast()
        assertEquals(group.id, update().groupUi!!.resumeGroup)
        assertNotNull(NearbyServer.groupLeave(guest, group.id))
        assertTrue(MusicGroups.groupsOf(guest.uuid).isEmpty())
        NearbyServer.start(adapter, directory.resolve("other/groups.json").toFile())
        assertTrue(MusicGroups.all().isEmpty())
        assertNotNull(NearbyServer.groupCreate(host, "No handshake"))
    }

    @Test fun `lyrics are bounded sent once and dropped on track change or logout`() {
        share()
        send(host, C2S.LYRICS, LyricsData(track.key, listOf(SharedLyricLine(-10, "歌".repeat(500)))))
        broadcast()
        val line = last<LyricsData>(S2C.LYRICS).lines.single()
        assertEquals(0L, line.timeMs)
        assertEquals(NearbyProtocol.MAX_LYRIC_CHARS, line.text.length)
        broadcast()
        assertEquals(1, packets.count { it.kind == S2C.LYRICS })
        send(host, C2S.NOW_PLAYING, NowPlayingState(track.copy(nativeId = "43")))
        broadcast()
        assertEquals("43", update().hosts.single().track!!.nativeId)
        assertEquals(1, packets.count { it.kind == S2C.LYRICS })
        players.remove(host)
        NearbyServer.onLogout(host.uuid)
        broadcast()
        assertTrue(update().hosts.isEmpty())
    }

    @Test fun `server rejects unavailable relay without downloading and ignores malformed tracks`() {
        share()
        send(guest, C2S.RELAY_REQUEST, RelayRequest(12, track.key))
        assertEquals(12, last<RelayError>(S2C.RELAY_ERROR).transferId)
        broadcast()
        send(host, C2S.NOW_PLAYING, NowPlayingState(track.copy(source = "unknown")))
        broadcast()
        assertTrue(update().hosts.isEmpty())
        policy.relayEnabled = true
        send(guest, C2S.RELAY_REQUEST, RelayRequest(13, track.key))
        assertEquals(13, last<RelayError>(S2C.RELAY_ERROR).transferId)
        assertFalse(packets.any { it.kind == S2C.RELAY_DATA })
    }

    @Test fun `incompatible or absent servers do not enable nearby playback`() {
        val sent = mutableListOf<Int>()
        NearbyClient.init { type, _ -> sent.add(type) }
        NearbyClient.onConnected()
        try {
            repeat(250) { NearbyClient.tick() }
            assertEquals(List(5) { C2S.HELLO }, sent)
            NearbyClient.handle(S2C.WELCOME, NearbyWire.gson.toJson(Welcome(protocol = -1)))
            NearbyClient.tick()
            assertFalse(NearbyClient.isAvailable())
            NearbyClient.onDisconnected()
            NearbyClient.onConnected()
            repeat(40) { NearbyClient.tick() }
            assertEquals(6, sent.size)
        } finally {
            NearbyClient.onDisconnected()
            dangomusicce.music.NearbyAudioPlayer.relay = null
        }
    }

    @Test fun groupCommandsUseSharedRoomStateAndHandleMissingNames() {
        assertTrue(NearbyServer.groupCommand(host, "create", null).contains("<name>"))
        assertTrue(NearbyServer.groupCommand(host, "create", "Quiet Room").startsWith("已创建"))
        assertTrue(NearbyServer.groupCommand(guest, "JOIN", "Quiet Room").startsWith("已加入"))
        val info = NearbyServer.groupCommand(host, "info", null)
        assertTrue(info.contains("Host") && info.contains("Guest"))
        assertTrue(NearbyServer.groupCommand(guest, "leave", "").contains("已离开"))
        assertFalse(NearbyServer.groupCommand(host, "info", "Quiet Room").contains("Guest"))
        assertEquals(NearbyServer.COMMAND_USAGE, NearbyServer.groupCommand(host, "bad", null))
    }

    @Test fun allLoadersReceiveTheSameLimitsAndLazyReaders() {
        var loaded = false
        var radiusBlocks = 32
        val keys = mutableSetOf<String>()
        val policy = ConfiguredServerPolicy(object : ServerSettings {
            override fun flag(key: String, default: Boolean, help: String): () -> Boolean {
                assertTrue(keys.add(key))
                return { check(loaded); default }
            }

            override fun integer(key: String, default: Int, min: Int, max: Int, help: String): () -> Int {
                assertTrue(keys.add(key))
                assertTrue(default in min..max)
                return { check(loaded); if (key == "radiusBlocks") radiusBlocks else default }
            }
        })
        loaded = true
        assertEquals(10, keys.size)
        assertTrue(policy.enabled && policy.allowLyrics)
        assertFalse(policy.relayEnabled || policy.relayAllowLocal)
        assertEquals(32, policy.radius)
        radiusBlocks = 74
        assertEquals(74, policy.radius)
        assertEquals(8, policy.maxGroup)
    }

    @Test fun clientAndServerNegotiateRoomsAcrossReconnectAndPolicyChanges() {
        val client = NearbyClient
        val hello = mutableListOf<Hello>()
        val link = object : NearbyServerBridge by adapter {
            override fun send(player: UUID, type: Int, json: String) {
                adapter.send(player, type, json)
                if (player == guest.uuid) client.handle(type, json)
            }
        }
        val groups = directory.resolve("groups.json").toFile()
        NearbyServer.start(link, groups)
        client.init { type, json ->
            if (type == C2S.HELLO) hello += NearbyWire.gson.fromJson(json, Hello::class.java)
            NearbyServer.handle(guest, type, json)
        }
        fun connect() {
            client.onConnected()
            assertFalse(client.isAvailable())
            repeat(41) { client.tick() }
            assertTrue(client.isAvailable())
            assertEquals(dangomusicce.BuildInfo.VERSION, hello.last().version)
            assertEquals(NearbyProtocol.VERSION, hello.last().protocol)
        }
        try {
            connect()
            client.groupAction("create", "Listening")
            broadcast()
            client.tick()
            val id = client.groupUi()!!.groupsJoined.single().id
            assertEquals(id, client.selectedGroupId())

            client.onDisconnected()
            assertNull(client.groupUi())
            NearbyServer.onLogout(guest.uuid)
            NearbyServer.start(link, groups)
            connect()
            broadcast()
            client.tick()
            assertEquals(id, client.groupUi()!!.groupsJoined.single().id)
            assertEquals(2, hello.size)

            policy.enabled = false
            NearbyServer.broadcastWelcome()
            client.tick()
            assertFalse(client.isAvailable())
            assertNull(client.groupUi())
            policy.enabled = true
            policy.radius = 11
            NearbyServer.broadcastWelcome()
            client.tick()
            assertEquals(11, client.radius())

            client.groupAction("leave", id)
            broadcast()
            client.tick()
            assertTrue(client.groupUi()!!.groupsJoined.isEmpty())
            assertEquals("", client.selectedGroupId())
        } finally {
            client.onDisconnected()
        }
    }

    @Test fun missingOrIncompatibleServerStopsAtHandshake() {
        val messages = mutableListOf<Int>()
        val client = NearbyClient
        client.init { type, _ -> messages.add(type) }
        client.onConnected()
        try {
            repeat(400) { client.tick() }
            assertEquals(List(5) { C2S.HELLO }, messages)
            client.handle(S2C.WELCOME, NearbyWire.gson.toJson(Welcome(protocol = NearbyProtocol.VERSION + 1)))
            client.tick()
            client.groupAction("join", "Room")
            assertFalse(client.isAvailable())
            assertEquals(5, messages.size)
            assertNull(client.groupUi())
        } finally {
            client.onDisconnected()
        }
    }
}
