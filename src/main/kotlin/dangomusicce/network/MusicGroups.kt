package dangomusicce.network

import com.google.gson.GsonBuilder
import dangomusicce.DangoLogger
import dangomusicce.multiplayer.GroupView
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.UUID

data class MusicGroup(
    val id: String,
    val name: String,
    var host: UUID,
    val members: LinkedHashSet<UUID> = LinkedHashSet(),
    /** Last known display names, persisted so offline members/owners still have a name. */
    val names: MutableMap<UUID, String> = LinkedHashMap(),
)

data class GroupLeaveResult(
    val group: MusicGroup,
    val newHost: UUID?,
    val disbanded: Boolean,
)

/**
 * In-memory group membership with a small JSON store in the server config directory.
 * A player may be in several groups; the active one is a client preference.
 * Logging out never removes membership; only an explicit leave does.
 */
object MusicGroups {
    /** 整个服务器最多保留的听歌房数量；存档也只读回这么多，所以创建时就要卡住 */
    const val MAX_GROUPS = 128
    /** 一个玩家最多同时是多少个听歌房的成员（房主转让后原房主可以再建，靠这个限制无限建房） */
    const val MAX_MEMBERSHIPS = 16
    /** 连续改动时两次写盘之间至少隔这么久；安静时的第一次改动在下一 tick 就写 */
    private const val SAVE_INTERVAL_MS = 2_000L

    private val groups = LinkedHashMap<String, MusicGroup>()
    /** 每个玩家最后收听的房间（显式选择 / 加入 / 创建时记下，离开或取消收听时清掉）；重进服务器自动回到这里 */
    private val active = LinkedHashMap<UUID, String>()
    private var file: File? = null
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private var dirty = false
    private var lastSaveMs = 0L

    private data class StoredGroup(
        val id: String = "",
        val name: String = "",
        val host: String = "",
        val members: List<String>? = null,
        val names: Map<String, String>? = null,
    )

    private data class Snapshot(val groups: List<StoredGroup>? = null, val active: Map<String, String>? = null)

    @Synchronized
    fun attach(storeFile: File) {
        // 换存档前把上一份还没落盘的改动写回它自己的文件
        flush()
        // 没写成的话 write() 已经记了日志；标记不能带到下一个存档的文件上
        dirty = false
        groups.clear()
        active.clear()
        file = storeFile
        load()
    }

    /** 服务器每 tick 调一次：有改动、且离上次写盘够久了才写。 */
    @Synchronized
    fun flushIfDue(nowMs: Long = System.currentTimeMillis()) {
        if (!dirty) return
        // 时钟回拨时差值为负，按“到点了”处理，不然会一直不写
        val elapsed = nowMs - lastSaveMs
        if (elapsed in 0L until SAVE_INTERVAL_MS) return
        flush(nowMs)
    }

    /** 立即写盘（服务器关闭、换存档时）。写失败就留着标记，下一轮再试。 */
    @Synchronized
    fun flush(nowMs: Long = System.currentTimeMillis()) {
        if (!dirty) return
        lastSaveMs = nowMs
        dirty = !write()
    }

    @Synchronized
    fun groupsOf(player: UUID): List<MusicGroup> = groups.values.filter { player in it.members }

    @Synchronized
    fun groupOf(player: UUID): MusicGroup? = groupsOf(player).firstOrNull()

    @Synchronized
    fun groupById(id: String): MusicGroup? = if (id.isBlank()) null else groups[id]

    @Synchronized
    fun create(host: UUID, hostName: String, rawName: String, maxMembers: Int): String? {
        val name = clean(rawName) ?: return "听歌房名需要 1–24 个字符"
        // 每人只能拥有一个听歌房（以前建的多个保留，但不能再新建）
        groups.values.firstOrNull { it.host == host }?.let { return "你已经有听歌房「${it.name}」了，每人只能建一个" }
        if (groups.values.any { it.name.equals(name, ignoreCase = true) }) return "同名听歌房已存在"
        if (groups.size >= MAX_GROUPS) return "服务器上的听歌房已达上限（$MAX_GROUPS 个）"
        membershipLimit(host)?.let { return it }
        val group = MusicGroup(
            id = UUID.randomUUID().toString(),
            name = name,
            host = host,
        )
        group.members += host
        group.names[host] = hostName
        groups[group.id] = group
        active[host] = group.id
        persist()
        return null
    }

    @Synchronized
    fun join(player: UUID, playerName: String, rawName: String, maxMembers: Int): String? {
        val name = clean(rawName) ?: return "群组名不合法"
        val group = groups.values.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: return "找不到群组：$name"
        if (player in group.members) return "你已在该群组中"
        if (group.members.size >= maxMembers) return "群组已满（$maxMembers 人）"
        membershipLimit(player)?.let { return it }
        group.members += player
        group.names[player] = playerName
        active[player] = group.id
        persist()
        return null
    }

    /**
     * Leave one group. If the owner leaves, ownership is transferred to the next
     * remaining member; an empty group is deleted. A blank [ref] only works when
     * the player is in exactly one group.
     */
    @Synchronized
    fun leave(player: UUID, ref: String?): GroupLeaveResult? {
        val group = resolveGroup(player, ref) ?: return null
        group.members.remove(player)
        group.names.remove(player)
        if (active[player] == group.id) active.remove(player)
        var newHost: UUID? = null
        var disbanded = false
        if (group.host == player) {
            val next = group.members.firstOrNull()
            if (next == null) {
                groups.remove(group.id)
                active.values.removeIf { it == group.id }
                disbanded = true
            } else {
                group.host = next
                newHost = next
            }
        }
        persist()
        return GroupLeaveResult(group, newHost, disbanded)
    }

    @Synchronized
    fun updateName(player: UUID, playerName: String) {
        var changed = false
        for (group in groups.values) {
            if (player in group.members && group.names[player] != playerName) {
                group.names[player] = playerName
                changed = true
            }
        }
        if (changed && file != null) persist()
    }

    @Synchronized
    fun view(group: MusicGroup?, nameOf: (UUID) -> String, idle: Boolean, speaker: UUID? = null): GroupView? {
        group ?: return null
        return GroupView(
            id = group.id,
            name = group.name,
            host = nameOf(group.host),
            hostUuid = group.host.toString(),
            speaker = speaker?.let(nameOf).orEmpty(),
            speakerUuid = speaker?.toString().orEmpty(),
            members = group.members.map(nameOf),
            idle = idle,
        )
    }

    @Synchronized
    fun all(): List<MusicGroup> = groups.values.toList()

    /** 玩家显式选择收听某个房间（[groupId] 为空 = 取消收听）；只记成员所在的房间 */
    @Synchronized
    fun setActive(player: UUID, groupId: String) {
        val changed = if (groupId.isBlank()) active.remove(player) != null
        else {
            val group = groups[groupId] ?: return
            if (player !in group.members || active[player] == groupId) return
            active[player] = groupId
            true
        }
        if (changed) persist()
    }

    /** 重进服务器时建议自动回到的房间（仍是成员才算） */
    @Synchronized
    fun activeOf(player: UUID): String? = active[player]?.takeIf { id -> groups[id]?.members?.contains(player) == true }

    private fun membershipLimit(player: UUID): String? =
        if (groups.values.count { player in it.members } >= MAX_MEMBERSHIPS) {
            "你加入的听歌房已达上限（$MAX_MEMBERSHIPS 个），请先退出一个"
        } else {
            null
        }

    private fun resolveGroup(player: UUID, ref: String?): MusicGroup? {
        val owned = groups.values.filter { player in it.members }
        if (ref.isNullOrBlank()) return owned.singleOrNull()
        return owned.firstOrNull {
            it.id == ref || it.name.equals(ref.trim(), ignoreCase = true)
        }
    }

    // ---------------------------------------------------------------- persistence

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        try {
            val snapshot = gson.fromJson(f.readText(StandardCharsets.UTF_8), Snapshot::class.java) ?: return
            groups.clear()
            val storedGroups = snapshot.groups.orEmpty()
            if (storedGroups.size > MAX_GROUPS) {
                DangoLogger.warn("DangoMusic groups file has {} rooms; only the first {} are kept", storedGroups.size, MAX_GROUPS)
            }
            for (stored in storedGroups.take(MAX_GROUPS)) {
                val id = stored.id.trim()
                val name = clean(stored.name) ?: continue
                if (id.isEmpty() || groups.containsKey(id)) continue
                if (groups.values.any { it.name.equals(name, ignoreCase = true) }) continue
                val host = runCatching { UUID.fromString(stored.host) }.getOrNull() ?: continue
                val members = LinkedHashSet<UUID>()
                for (value in stored.members.orEmpty()) {
                    runCatching { UUID.fromString(value) }.getOrNull()?.let { members += it }
                }
                members += host
                val names = LinkedHashMap<UUID, String>()
                for ((key, value) in stored.names.orEmpty()) {
                    val uuid = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
                    if (uuid in members) names[uuid] = value.take(64)
                }
                names.putIfAbsent(host, host.toString().take(8))
                for (member in members) names.putIfAbsent(member, member.toString().take(8))
                groups[id] = MusicGroup(id, name, host, members, names)
            }
            active.clear()
            for ((key, value) in snapshot.active.orEmpty()) {
                val uuid = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
                if (groups[value]?.members?.contains(uuid) == true) active[uuid] = value
            }
            DangoLogger.info("DangoMusic groups loaded: {}", groups.size)
        } catch (e: Exception) {
            DangoLogger.warn("DangoMusic groups load failed: {}", e.toString())
        }
    }

    /**
     * 改动只打标记，真正写盘交给 [flushIfDue] / [flush]。
     * 以前每个操作都在服务器线程上整份重写文件，被刷操作时会拖住 tick。
     */
    private fun persist() {
        if (file != null) dirty = true
    }

    private fun write(): Boolean {
        val f = file ?: return true
        return try {
            f.parentFile?.mkdirs()
            val snapshot = Snapshot(groups.values.map { group ->
                StoredGroup(
                    id = group.id,
                    name = group.name,
                    host = group.host.toString(),
                    members = group.members.map(UUID::toString),
                    names = group.names.mapKeys { it.key.toString() },
                )
            }, active.mapKeys { it.key.toString() })
            val tmp = File(f.parentFile, f.name + ".tmp")
            Files.write(tmp.toPath(), gson.toJson(snapshot).toByteArray(StandardCharsets.UTF_8))
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (e: Exception) {
            DangoLogger.warn("DangoMusic groups save failed: {}", e.toString())
            false
        }
    }

    private fun clean(raw: String): String? {
        val name = raw.trim()
        if (name.length !in 1..24) return null
        if (name.any { it.isISOControl() }) return null
        return name
    }
}
