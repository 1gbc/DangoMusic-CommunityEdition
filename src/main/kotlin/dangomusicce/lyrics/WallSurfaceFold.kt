package dangomusicce.lyrics

import dangomusicce.platform.WallCell
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

data class WallInt3(val x: Int, val y: Int, val z: Int)

/** U points screen-right and V points screen-up, with U × V equal to the outward normal. */
data class SurfaceFrame(val normal: WallInt3, val uAxis: WallInt3, val vAxis: WallInt3)

data class FoldedGlyphPose(val pos: WallVec3, val frame: SurfaceFrame)

fun frameFor(face: WallFace, yawDeg: Float): SurfaceFrame {
    val ux = when (yawDeg) {
        0f -> -1
        180f -> 1
        else -> 0
    }
    val uz = when (yawDeg) {
        90f -> -1
        -90f -> 1
        else -> 0
    }
    return SurfaceFrame(
        WallInt3(face.nx, face.ny, face.nz),
        WallInt3(ux, 0, uz),
        WallInt3(uz * face.ny, 1 - abs(face.ny), -ux * face.ny),
    )
}

object WallSurfaceFold {
    private const val MAX_FOLDS = 4

    /** True when the entire text footprint has backing and an open voxel in front. */
    fun isFlat(placement: WallPlacement, query: WallCellQuery): Boolean {
        val (normal, uAxis, vAxis) = frameFor(placement.face, placement.yawDeg)
        val plane = WallInt3(abs(normal.x), abs(normal.y), abs(normal.z)) * placement.planeCoord
        val bounds = placement.bounds
        val uCells = floor(bounds.minU).toInt() until ceil(bounds.maxU).toInt()
        val vCells = floor(bounds.minV).toInt() until ceil(bounds.maxV).toInt()
        for (u in uCells) for (v in vCells) {
            val back = plane + uAxis.backingCell(u) + vAxis.backingCell(v)
            if (!query.at(back).supports(placement.foliage) || !query.at(back + normal).isAirLike()) return false
        }
        return true
    }

    /** Follow the surface vertically, then horizontally in the resulting frame. */
    fun resolve(
        placement: WallPlacement, du: Double, dv: Double, surfaceOffset: Double, query: WallCellQuery,
    ): FoldedGlyphPose {
        var point = placement.wallAnchor
        var frame = frameFor(placement.face, placement.yawDeg)
        var backing = initialBacking(placement, frame.normal)
        val allowFoliage = placement.foliage

        fun walk(distance: Double, alongU: Boolean) {
            if (distance == 0.0 || !distance.isFinite()) return
            val sign = if (distance < 0.0) -1 else 1
            var direction = (if (alongU) frame.uAxis else frame.vAxis) * sign
            if (direction == WallInt3(0, 0, 0)) return
            // At a starting seam, use the cell in the direction of travel.
            // This is floor(coord) for positive travel and ceil(coord) - 1 for negative travel.
            if (direction.distanceToEdge(point, backing) == 0.0) backing += direction
            var remaining = abs(distance)
            var folds = 0
            while (remaining > 0.0) {
                val room = direction.distanceToEdge(point, backing)
                if (remaining <= room) {
                    point = point.advance(direction, remaining)
                    return
                }

                point = point.advance(direction, room)
                remaining -= room
                val normal = frame.normal
                val frontHere = backing + normal
                val backNext = backing + direction
                val frontNext = frontHere + direction
                val frontCell = query.at(frontNext)
                val backCell = if (frontCell.isAirLike()) query.at(backNext) else null
                if (backCell != null && backCell.supports(allowFoliage)) {
                    backing = backNext
                    continue
                }

                val concave = frontCell.supports(allowFoliage) && query.at(frontHere).isAirLike()
                val convex = backCell != null && backCell.isAirLike() && query.at(backing).supports(allowFoliage)
                if (folds == MAX_FOLDS || (!concave && !convex)) {
                    point = point.advance(direction, remaining)
                    // Carry the terminal voxel into the next walk, even over unsupported cells.
                    backing += direction * ceil(remaining).toInt()
                    return
                }

                val nextNormal = if (concave) -direction else direction
                val nextDirection = if (concave) normal else -normal
                // Restore the sign of the screen axis and keep the tangent along the seam.
                val nextAxis = nextDirection * sign
                frame = if (alongU) frame.copy(normal = nextNormal, uAxis = nextAxis)
                else frame.copy(normal = nextNormal, vAxis = nextAxis)
                direction = nextDirection
                folds++
                if (concave) {
                    backing = frontNext
                    point = point.advance(direction, surfaceOffset)
                }
            }
        }

        walk(dv, alongU = false)
        walk(du, alongU = true)
        return FoldedGlyphPose(point.advance(frame.normal, surfaceOffset), frame)
    }

    private fun initialBacking(placement: WallPlacement, normal: WallInt3): WallInt3 {
        fun coord(axis: Int, anchor: Double) = if (axis == 0) floor(anchor).toInt() else placement.planeCoord
        val (x, y, z) = placement.wallAnchor
        return WallInt3(coord(normal.x, x), coord(normal.y, y), coord(normal.z, z))
    }
}

private fun WallCellQuery.at(pos: WallInt3) = cell(pos.x, pos.y, pos.z)
private fun WallCell.isAirLike() = this == WallCell.OPEN || this == WallCell.WATER
private fun WallCell.supports(foliage: Boolean) = this == WallCell.BACKING || (foliage && this == WallCell.FOLIAGE)

private fun WallInt3.backingCell(cell: Int): WallInt3 {
    // A reversed axis maps [i, i + 1] to [-i - 1, -i].
    fun coord(axis: Int) = when (axis) {
        1 -> cell
        -1 -> -cell - 1
        else -> 0
    }
    return WallInt3(coord(x), coord(y), coord(z))
}

private fun WallInt3.distanceToEdge(point: WallVec3, backing: WallInt3): Double {
    val origin = x * backing.x.toDouble() + y * backing.y.toDouble() + z * backing.z.toDouble()
    val edge = origin + if (x + y + z > 0) 1.0 else 0.0
    val cursor = x * point.x + y * point.y + z * point.z
    return (edge - cursor).coerceAtLeast(0.0)
}

private operator fun WallInt3.plus(other: WallInt3) = WallInt3(x + other.x, y + other.y, z + other.z)
private operator fun WallInt3.times(scale: Int) = WallInt3(x * scale, y * scale, z * scale)
private operator fun WallInt3.unaryMinus() = this * -1
private fun WallVec3.advance(axis: WallInt3, distance: Double) =
    WallVec3(x + axis.x * distance, y + axis.y * distance, z + axis.z * distance)
