package dangomusicce.lyrics

import dangomusicce.gfx.ViewAngles
import dangomusicce.platform.PlayerPose
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Approximate a living model by its horizontal footprint and height for a cheap placement hint. */
class LyricObstacle(
    minX: Double, private val minY: Double, minZ: Double,
    maxX: Double, private val maxY: Double, maxZ: Double,
) {
    private val x = (minX + maxX) * 0.5
    private val z = (minZ + maxZ) * 0.5
    private val radius = max(maxX - minX, maxZ - minZ) * 0.5

    internal fun overlaps(
        eye: WallVec3, cx: Double, cy: Double, cz: Double, halfWidth: Double, top: Double, bottom: Double,
    ): Boolean {
        // Intersect the expanding bundle of camera rays with the model's horizontal position.
        val dx = cx - eye.x
        val dz = cz - eye.z
        val extent = dx * dx + dz * dz
        if (extent < 1e-6) return false
        val t = ((x - eye.x) * dx + (z - eye.z) * dz) / extent
        if (t <= 0.0) return false
        val sideX = x - eye.x - t * dx
        val sideZ = z - eye.z - t * dz
        val margin = radius + halfWidth * t
        if (sideX * sideX + sideZ * sideZ > margin * margin) return false
        val y = eye.y + (cy - eye.y) * t
        return y - bottom * t <= maxY && y - top * t >= minY
    }
}

/**
 * Pick a clearer direction once, before a free line or stanza appears. Keep the same distance,
 * screen size and viewing cone. A passing mob must never make an existing line jump.
 */
internal fun clearerLyricSpot(
    preferred: ViewAngles, player: PlayerPose, eye: WallVec3, distance: Double,
    halfWidth: Double, top: Double, bottom: Double,
    yawRange: Double, verticalFov: Double, obstacles: List<LyricObstacle>, query: WallClearQuery,
): ViewAngles {
    fun score(pose: ViewAngles): Int {
        val yaw = Math.toRadians(pose.yaw.toDouble())
        val pitch = Math.toRadians(pose.pitch.toDouble())
        val x = player.eyeX - sin(yaw) * cos(pitch) * distance
        val y = player.eyeY - sin(pitch) * distance
        val z = player.eyeZ + cos(yaw) * cos(pitch) * distance
        fun visible(side: Double, down: Double): Int {
            val tx = x - cos(yaw) * side + sin(yaw) * sin(pitch) * down
            val ty = y - cos(pitch) * down
            val tz = z - sin(yaw) * side - cos(yaw) * sin(pitch) * down
            return if (query.clearFraction(eye.x, eye.y, eye.z, tx, ty, tz) >= 1.0) 1 else 0
        }
        val edge = halfWidth * 0.8
        val clear = 2 * visible(0.0, 0.0) + visible(-edge, top * 0.7) + visible(edge, top * 0.7) +
            visible(-edge, bottom * 0.8) + visible(edge, bottom * 0.8)
        return if (obstacles.any { it.overlaps(eye, x, y, z, halfWidth, top, bottom) }) clear - 1 else clear
    }

    var best = preferred
    var bestScore = score(best)
    if (bestScore == 6) return best
    val upperLimit = max(-60.0, player.pitch - verticalFov * 0.5 + Math.toDegrees(atan2(-top, distance)) + 3.0)
    val higher = max(upperLimit, preferred.pitch - 10.0).toFloat().coerceAtMost(preferred.pitch)
    val side = if (preferred.yaw < player.yaw) -1f else 1f
    val offset = min(yawRange, max(12.0, abs(preferred.yaw - player.yaw).toDouble())).toFloat()
    val otherSide = player.yaw - side * offset
    val sameSide = player.yaw + side * yawRange.toFloat()
    val alternatives = listOf(
        ViewAngles(preferred.yaw, higher), ViewAngles(otherSide, preferred.pitch),
        ViewAngles(otherSide, higher), ViewAngles(sameSide, higher),
    )
    for (pose in alternatives.distinct()) {
        if (pose == preferred) continue
        val current = score(pose)
        if (current > bestScore) {
            bestScore = current
            best = pose
            if (current == 6) break
        }
    }
    return best
}
