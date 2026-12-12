package dangomusicce.lyrics

import kotlin.math.min

/**
 * Paces the retries while no wall can take the current lyric line.
 *
 * One search casts about seventy rays and expands every surface they hit, all on the render
 * thread. Retrying at a fixed 400 ms where nothing fits (open ground, sky) therefore shows up
 * as a regular hitch. The delay doubles with each consecutive miss, up to 3.2 s, for as long
 * as the camera sees roughly the same thing; once it has moved or turned enough to reach other
 * surfaces the next retry is back at the base delay.
 *
 * "The same thing" is measured from the first miss of the current run, not from the previous
 * search, so walking or turning slowly still adds up and ends the long delays.
 */
class WallSearchBackoff {
    private var failures = 0
    private var searched = false
    private var lastNanos = 0L
    private var anchorEye: WallVec3? = null
    private var anchorDirection: WallVec3? = null

    /** Forget the history: the next [due] is immediately true (new line, seek, world change). */
    fun reset() {
        failures = 0
        searched = false
        anchorEye = null
        anchorDirection = null
    }

    /** Whether a retry may run now. [direction] must be a unit vector. */
    fun due(nowNanos: Long, eye: WallVec3, direction: WallVec3): Boolean {
        if (!searched) return true
        val delay = if (failures <= 1 || viewChanged(eye, direction)) BASE_NANOS
            else BASE_NANOS shl min(failures - 1, MAX_DOUBLINGS)
        return nowNanos - lastNanos >= delay
    }

    /** Call after every search with the camera it ran for. */
    fun record(nowNanos: Long, eye: WallVec3, direction: WallVec3, found: Boolean) {
        searched = true
        lastNanos = nowNanos
        when {
            found -> {
                failures = 0
                anchorEye = null
                anchorDirection = null
            }
            viewChanged(eye, direction) -> {
                // First miss for this view: later misses are counted against it.
                failures = 1
                anchorEye = eye
                anchorDirection = direction
            }
            else -> failures = min(failures + 1, MAX_DOUBLINGS + 1)
        }
    }

    private fun viewChanged(eye: WallVec3, direction: WallVec3): Boolean {
        val from = anchorEye ?: return true
        val facing = anchorDirection ?: return true
        val dx = eye.x - from.x
        val dy = eye.y - from.y
        val dz = eye.z - from.z
        if (!(dx * dx + dy * dy + dz * dz < MOVE_BLOCKS * MOVE_BLOCKS)) return true
        val cosine = direction.x * facing.x + direction.y * facing.y + direction.z * facing.z
        // Written so that a NaN counts as "changed".
        return !(cosine >= TURN_COSINE)
    }

    private companion object {
        const val BASE_NANOS = 400_000_000L
        /** 400 ms, 800 ms, 1.6 s, 3.2 s. */
        const val MAX_DOUBLINGS = 3
        const val MOVE_BLOCKS = 4.0
        /** cos(20 degrees). */
        const val TURN_COSINE = 0.9396926
    }
}
