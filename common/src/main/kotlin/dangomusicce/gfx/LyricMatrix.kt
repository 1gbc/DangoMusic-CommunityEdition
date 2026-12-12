package dangomusicce.gfx

import java.nio.FloatBuffer
import kotlin.math.abs

/**
 * Column-major 4x4 matrix, addressed as [column, row]. Points are column vectors
 * relative to the render camera. Clip coordinates = projection * view * point.
 * Adapters copy a frame into this type and consume transforms synchronously at push().
 */
class LyricMatrix internal constructor() {
    private val values = FloatArray(16)

    constructor(source: FloatBuffer) : this() {
        val start = source.position()
        for (i in values.indices) values[i] = source[start + i]
    }

    fun store(target: FloatBuffer) {
        target.put(values)
    }

    fun copyTo(target: FloatArray) {
        values.copyInto(target)
    }

    internal operator fun get(column: Int, row: Int) = values[column * 4 + row]
    internal fun column(column: Int, x: Float, y: Float, z: Float, w: Float) {
        val i = column * 4
        values[i] = x
        values[i + 1] = y
        values[i + 2] = z
        values[i + 3] = w
    }

    internal fun transform(x: Float, y: Float, z: Float, w: Float): ClipPoint {
        fun at(row: Int) = this[0, row] * x + this[1, row] * y + this[2, row] * z + this[3, row] * w
        return ClipPoint(at(0), at(1), at(2), at(3))
    }

    internal operator fun times(right: LyricMatrix): LyricMatrix {
        val result = LyricMatrix()
        for (c in 0..3) for (r in 0..3) {
            result.values[c * 4 + r] = this[0, r] * right[c, 0] + this[1, r] * right[c, 1] +
                this[2, r] * right[c, 2] + this[3, r] * right[c, 3]
        }
        return result
    }

    internal fun blend(to: LyricMatrix, weight: Float): LyricMatrix {
        val result = LyricMatrix()
        for (i in values.indices) result.values[i] = values[i] + (to.values[i] - values[i]) * weight
        return result
    }

    /** Once per captured camera. Pivoting also handles rolled views with a zero diagonal. */
    internal fun inverse(): LyricMatrix? {
        val rows = DoubleArray(32)
        for (r in 0..3) {
            for (c in 0..3) rows[8 * r + c] = this[c, r].toDouble()
            rows[8 * r + 4 + r] = 1.0
        }
        for (c in 0..3) {
            val base = c * 8
            var pivot = base
            for (r in (c + 1)..3) {
                if (abs(rows[r * 8 + c]) > abs(rows[pivot + c])) pivot = r * 8
            }
            val divisor = rows[pivot + c]
            if (!divisor.isFinite() || abs(divisor) < 1e-10) return null
            for (i in c..7) {
                val source = rows[pivot + i]
                rows[pivot + i] = rows[base + i]
                rows[base + i] = source / divisor
            }
            for (r in 0..3) {
                if (r == c) continue
                val factor = rows[r * 8 + c]
                for (i in c..7) rows[r * 8 + i] -= factor * rows[base + i]
            }
        }
        val result = LyricMatrix()
        for (c in 0..3) for (r in 0..3) result.values[c * 4 + r] = rows[8 * r + 4 + c].toFloat()
        return result.takeIf { it.finite() }
    }

    internal fun finite() = values.all { it.isFinite() }
}

internal class LyricPoint(val x: Float, val y: Float, val z: Float) {
    operator fun plus(v: LyricPoint) = LyricPoint(x + v.x, y + v.y, z + v.z)
    fun cross(v: LyricPoint) = LyricPoint(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x)
}

internal class ClipPoint(val x: Float, val y: Float, val z: Float, val w: Float) {
    operator fun plus(v: ClipPoint) = ClipPoint(x + v.x, y + v.y, z + v.z, w + v.w)
}
