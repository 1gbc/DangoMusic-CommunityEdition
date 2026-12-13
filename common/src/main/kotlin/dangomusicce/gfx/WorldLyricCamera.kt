package dangomusicce.gfx

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The perspective used to render the world, including the actual camera translation and FOV. */
class WorldLyricCamera(view: LyricMatrix, private val projection: LyricMatrix) {
    private val cameraToWorld = if (projection.finite()) view.inverse() else null
    private val viewProjection = projection * view
    // In legacy third person the eye translation is part of the view matrix.
    internal val eyeOffset get() = cameraToWorld?.let { toWorld(it, 0f, 0f, 0f) }
    internal val angles = ViewAngles.fromViewBack(
        view[0, 2].toDouble(), view[1, 2].toDouble(), view[2, 2].toDouble(), view[0, 0].toDouble(), view[2, 0].toDouble(),
    )

    internal fun place(
        depth: Float, scale: Float, halfWidth: Float, top: Float, bottom: Float, floor: Float, facePlayer: Boolean,
        screenOffsetX: Float = 0f, screenOffsetY: Float = 0f,
    ): WorldLyricPose? {
        val inverse = cameraToWorld ?: return null
        val w = projection[3, 3] - projection[2, 3] * depth
        if (!w.isFinite() || w <= 0f || projection[0, 0] <= 0f || projection[1, 1] <= 0f) return null
        val screenX = -0.5f
        val x = (screenX * w + projection[2, 0] * depth - projection[3, 0]) / projection[0, 0]
        val y = (0.12f * w + projection[2, 1] * depth - projection[3, 1]) / projection[1, 1]
        val eye = toWorld(inverse, 0f, 0f, 0f)
        val center = toWorld(inverse, x, y, -depth)
        if (!center.x.isFinite() || !center.y.isFinite() || !center.z.isFinite()) return null

        // Preserve the resting perspective on the left, in camera coordinates. Looking
        // toward the poles or rolling the view must not alter that tilt on screen.
        val yaw = if (facePlayer) TILT_YAW else 0.0
        val pitch = if (facePlayer) TILT_PITCH else 0.0
        val yawSin = sin(yaw)
        val yawCos = cos(yaw)
        val pitchSin = sin(pitch)
        val right = directionInWorld(inverse, yawCos, 0.0, -yawSin)
        val down = directionInWorld(inverse, -yawSin * pitchSin, -cos(pitch), -yawCos * pitchSin)
        val corners = arrayOf(
            clipOffset(right, down, -halfWidth, top), clipOffset(right, down, halfWidth, top),
            clipOffset(right, down, -halfWidth, bottom), clipOffset(right, down, halfWidth, bottom),
        )
        val centerClip = projection.transform(x, y, -depth, 1f)

        // Fit the actual rotated plane into the left half of the viewport. The bounds
        // are in clip space so resizing and changes to the game's FOV need no GUI units.
        fun verticalShift(s: Float, horizontalShift: Float = 0f): Float? {
            var low = Float.NEGATIVE_INFINITY
            var high = Float.POSITIVE_INFINITY
            for (corner in corners) {
                val cornerW = centerClip.w + corner.w * s
                val cornerX = centerClip.x + corner.x * s
                if (cornerW <= 0f || cornerX < -0.94f * cornerW || cornerX > -0.05f * cornerW) return null
                val cornerY = centerClip.y + corner.y * s
                low = maxOf(low, -0.90f * cornerW - cornerY)
                high = minOf(high, 0.90f * cornerW - cornerY)
            }
            if (low > high) return null
            val lowestY = center.y + inverse[0, 1] * horizontalShift / projection[0, 0] +
                (min(top * down.y, bottom * down.y) - halfWidth * abs(right.y)) * s
            val cameraUpY = inverse[1, 1] / projection[1, 1]
            val desired = screenOffsetY * w
            val shift = if (floor.isFinite() && abs(cameraUpY) > 0.001f) {
                val groundShift = (floor - lowestY) / cameraUpY
                if (cameraUpY > 0f) maxOf(groundShift, desired) else minOf(groundShift, desired)
            } else desired
            return shift.coerceIn(low, high)
        }

        var size = scale
        if (verticalShift(size) == null) {
            var low = 0f
            var high = scale
            repeat(14) {
                val mid = (low + high) * 0.5f
                if (verticalShift(mid) == null) high = mid else low = mid
            }
            size = low
        }
        // Retain the resting text size. At the edge a wide stack has less room to lag.
        var minX = Float.NEGATIVE_INFINITY
        var maxX = Float.POSITIVE_INFINITY
        for (corner in corners) {
            val cornerW = centerClip.w + corner.w * size
            val cornerX = centerClip.x + corner.x * size
            minX = maxOf(minX, -0.94f * cornerW - cornerX)
            maxX = minOf(maxX, -0.05f * cornerW - cornerX)
        }
        val horizontalShift = (screenOffsetX * w).coerceIn(minX.coerceAtMost(0f), maxX.coerceAtLeast(0f))
        val verticalShift = verticalShift(size, horizontalShift) ?: return null
        val position = toWorld(inverse, x + horizontalShift / projection[0, 0], y + verticalShift / projection[1, 1], -depth)
        return WorldLyricPose(position, eye, right, down, size)
    }

    /** Fit the rendered single line after the spring, floor lift and block avoidance have run. */
    internal fun fitFloatingLine(
        x: Double, y: Double, z: Double, yaw: Float, pitch: Float, scale: Float,
        halfWidth: Float, top: Float, bottom: Float, referenceDepth: Float, floor: Float, strength: Float,
    ): LyricMatrix? {
        val inverse = cameraToWorld ?: return null
        if (projection[0, 0] <= 0f || projection[1, 1] <= 0f || projection[2, 3] >= 0f) return null
        var anchor = LyricPoint(x.toFloat(), y.toFloat(), z.toFloat())
        var center = viewProjection.transform(anchor.x, anchor.y, anchor.z, 1f)
        val yawRad = Math.toRadians(yaw.toDouble())
        val pitchRad = Math.toRadians(pitch.toDouble())
        val yawSin = sin(yawRad).toFloat()
        val yawCos = cos(yawRad).toFloat()
        val pitchSin = sin(pitchRad).toFloat()
        // The same world-space glyph axes as LegacyWorld.push.
        val right = LyricPoint(-yawCos, 0f, -yawSin)
        val down = LyricPoint(yawSin * pitchSin, -cos(pitchRad).toFloat(), -yawCos * pitchSin)
        val corners = arrayOf(
            clipOffset(right, down, -halfWidth, top), clipOffset(right, down, halfWidth, top),
            clipOffset(right, down, -halfWidth, bottom), clipOffset(right, down, halfWidth, bottom),
        )
        val eye = toWorld(inverse, 0f, 0f, 0f)
        val referenceW = projection[3, 3] - projection[2, 3] * referenceDepth
        if (!center.w.isFinite() || !referenceW.isFinite() || referenceW <= 0f) return null

        // The spring keeps a radial distance, but perspective uses forward depth.
        // Ease in a depth floor before any corner of the text can rush toward the lens.
        val nearestW = center.w + corners.minOf { it.w } * scale
        val band = referenceW * 0.2f
        val deficit = (referenceW - nearestW).coerceAtLeast(0f)
        val extraW = if (deficit < band) deficit * deficit / (2f * band) else deficit - band * 0.5f
        if (extraW > 0f) {
            val dz = extraW / projection[2, 3]
            anchor += directionInWorld(inverse, 0.0, 0.0, dz.toDouble())
            val clipShift = projection.transform(0f, 0f, dz, 0f)
            center += clipShift
        }
        if (strength <= 0f) {
            return if (extraW > 0f) WorldLyricPose(anchor, eye, right, down, scale).transform(0f, 0f, 1f) else null
        }

        fun fallback(): LyricMatrix? {
            // If the tilted text is too wide to fit, use a front-facing plane.
            val depthW = referenceW
            val edge = 0.98f * depthW
            val size = minOf(scale, edge * 0.999f / (halfWidth * projection[0, 0]),
                1.998f * edge / ((bottom - top) * projection[1, 1]))
            val xMargin = halfWidth * size * projection[0, 0]
            val lowY = -edge + bottom * size * projection[1, 1]
            val highY = edge + top * size * projection[1, 1]
            val targetScale = depthW / abs(center.w).coerceAtLeast(0.05f)
            val targetX = (center.x * targetScale).coerceIn(-edge + xMargin, edge - xMargin)
            val targetY = (center.y * targetScale).coerceIn(lowY, highY)
            val cameraX = (targetX + projection[2, 0] * referenceDepth - projection[3, 0]) / projection[0, 0]
            val centerY = (targetY + projection[2, 1] * referenceDepth - projection[3, 1]) / projection[1, 1]
            var position = toWorld(inverse, cameraX, centerY, -referenceDepth)
            val cameraRight = directionInWorld(inverse, 1.0, 0.0, 0.0)
            val cameraDown = directionInWorld(inverse, 0.0, -1.0, 0.0)
            val cameraUpY = inverse[1, 1] / projection[1, 1]
            if (floor.isFinite() && abs(cameraUpY) > 0.001f) {
                val lowest = position.y + (min(top * cameraDown.y, bottom * cameraDown.y) -
                    halfWidth * abs(cameraRight.y)) * size
                val lift = (floor - lowest).coerceAtLeast(0f) / cameraUpY
                val shiftY = (targetY + lift).coerceIn(lowY, highY) - targetY
                val shift = directionInWorld(inverse, 0.0, (shiftY / projection[1, 1]).toDouble(), 0.0)
                position += shift
            }
            val fitted = WorldLyricPose(position, eye, cameraRight, cameraDown, size).transform(0f, 0f, 1f)
            if (strength >= 1f) return fitted
            val original = WorldLyricPose(anchor, eye, right, down, scale).transform(0f, 0f, 1f)
            return original.blend(fitted, strength)
        }

        // At constant camera depth, horizontal and vertical translation can move
        // the entire plane inside the viewport without changing its tilt or size.
        var minX = Float.NEGATIVE_INFINITY
        var maxX = Float.POSITIVE_INFINITY
        var minY = Float.NEGATIVE_INFINITY
        var maxY = Float.POSITIVE_INFINITY
        for (corner in corners) {
            val w = center.w + corner.w * scale
            val zClip = center.z + corner.z * scale
            if (!w.isFinite() || !zClip.isFinite() || w <= 0f || abs(zClip) >= w) return fallback()
            val xClip = center.x + corner.x * scale
            val yClip = center.y + corner.y * scale
            val edge = 0.98f * w
            minX = maxOf(minX, -edge - xClip)
            maxX = minOf(maxX, edge - xClip)
            minY = maxOf(minY, -edge - yClip)
            maxY = minOf(maxY, edge - yClip)
        }
        if (minX > maxX || minY > maxY) return fallback()
        val dx = 0f.coerceIn(minX, maxX)
        val dy = 0f.coerceIn(minY, maxY)
        if (dx == 0f && dy == 0f && extraW == 0f) return null

        val shift = directionInWorld(inverse, (dx * strength / projection[0, 0]).toDouble(),
            (dy * strength / projection[1, 1]).toDouble(), 0.0)
        anchor += shift
        return WorldLyricPose(anchor, eye, right, down, scale).transform(0f, 0f, 1f)
    }

    /** Cap the extra floor lift against the real vertical frustum, leaving room for the text. */
    internal fun limitUpwardLift(x: Double, y: Double, z: Double, requested: Double): Double {
        if (cameraToWorld == null) return 0.0
        val center = viewProjection.transform(x.toFloat(), y.toFloat(), z.toFloat(), 1f)
        if (!center.y.isFinite() || !center.w.isFinite() || center.w <= 0f) return 0.0
        val margin = 0.85
        val upY = viewProjection[1, 1].toDouble()
        val upW = viewProjection[1, 3].toDouble()
        // All clip-space coordinates are linear in the extra world-up displacement.
        fun limit(room: Double, slope: Double): Double =
            if (slope < 0.0) (room / -slope).coerceAtLeast(0.0) else requested
        return minOf(
            requested,
            limit(margin * center.w - center.y, margin * upW - upY),
            limit(margin * center.w + center.y, margin * upW + upY),
            limit(center.w - 0.05, upW),
        )
    }

    private fun clipOffset(right: LyricPoint, down: LyricPoint, x: Float, y: Float): ClipPoint =
        viewProjection.transform(right.x * x + down.x * y, right.y * x + down.y * y,
            right.z * x + down.z * y, 0f)

    private fun directionInWorld(inverse: LyricMatrix, x: Double, y: Double, z: Double): LyricPoint {
        val d = inverse.transform(x.toFloat(), y.toFloat(), z.toFloat(), 0f)
        return LyricPoint(d.x, d.y, d.z)
    }

    private fun toWorld(inverse: LyricMatrix, x: Float, y: Float, z: Float): LyricPoint {
        val p = inverse.transform(x, y, z, 1f)
        return LyricPoint(p.x, p.y, p.z)
    }

    private companion object {
        val TILT_YAW = Math.toRadians(32.0)
        val TILT_PITCH = Math.toRadians(4.0)
    }
}

internal class WorldLyricPose(
    private val position: LyricPoint,
    val eye: LyricPoint,
    private val right: LyricPoint,
    private val down: LyricPoint,
    val scale: Float,
) {
    private val normal = right.cross(down)
    val yaw get() = Math.toDegrees(atan2(-normal.x.toDouble(), normal.z.toDouble())).toFloat()
    val pitch get() = Math.toDegrees(atan2(-normal.y.toDouble(),
        sqrt((normal.x * normal.x + normal.z * normal.z).toDouble()))).toFloat()

    fun transform(x: Float, y: Float, reach: Float): LyricMatrix {
        val origin = point(x, y, reach)
        val size = reach * scale
        return LyricMatrix().apply {
            column(0, right.x * size, right.y * size, right.z * size, 0f)
            column(1, down.x * size, down.y * size, down.z * size, 0f)
            column(2, normal.x * size, normal.y * size, normal.z * size, 0f)
            column(3, origin.x, origin.y, origin.z, 1f)
        }
    }

    /** Move and shrink the whole plane along the camera rays to keep its projection fixed. */
    fun point(x: Float, y: Float, reach: Float): LyricPoint = LyricPoint(
        eye.x + (position.x + (right.x * x + down.x * y) * scale - eye.x) * reach,
        eye.y + (position.y + (right.y * x + down.y * y) * scale - eye.y) * reach,
        eye.z + (position.z + (right.z * x + down.z * y) * scale - eye.z) * reach,
    )
}
