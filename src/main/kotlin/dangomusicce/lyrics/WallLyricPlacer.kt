package dangomusicce.lyrics

import dangomusicce.platform.WallCell
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

data class WallVec3(val x: Double, val y: Double, val z: Double)
data class WallBounds(val minU: Double, val maxU: Double, val minV: Double, val maxV: Double)

enum class WallFace(val nx: Int, val ny: Int, val nz: Int, val yawDeg: Float, val pitchDeg: Float = 0f) {
    NORTH(0, 0, -1, 0f),
    SOUTH(0, 0, 1, 180f),
    EAST(1, 0, 0, 90f),
    WEST(-1, 0, 0, -90f),
    UP(0, 1, 0, 0f, 90f),
    DOWN(0, -1, 0, 0f, -90f),
}

fun interface WallCellQuery {
    fun cell(x: Int, y: Int, z: Int): WallCell
}

fun interface WallClearQuery {
    fun clearFraction(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double): Double
}

fun interface WallLineMeasure {
    fun width(text: String): Float
}

data class WallProbe(
    val eye: WallVec3, val viewDir: WallVec3, val velocity: WallVec3, val fovDeg: Double,
    val windowHeightPx: Int, val maxDistance: Double, val wallScale: Float,
)

data class WallTextContent(val main: String, val phonetic: String? = null, val translation: String? = null)

/** planeCoord is the backing block's coordinate along the normal axis. Bounds use the text's U/V axes. */
data class WallCandidate(
    val face: WallFace, val planeCoord: Int, val bounds: WallBounds, val validCells: Int,
    val yawDeg: Float = face.yawDeg, val pitchDeg: Float = face.pitchDeg,
    val vertical: Boolean = false, val lowLedge: Boolean = false, val foliage: Boolean = false,
)

/** Bounds enclose the text, and center is the render origin at the middle of those bounds. */
data class WallPlacement(
    val face: WallFace, val planeCoord: Int, val wallAnchor: WallVec3, val center: WallVec3,
    val bounds: WallBounds, val scale: Float, val mainRows: List<String>, val phoneticRow: String?,
    val translationRow: String?, val droppedAnnotations: Boolean, val placedAtNanos: Long,
    val retiredAtNanos: Long?, val frozenSongMs: Long,
    val yawDeg: Float = face.yawDeg, val pitchDeg: Float = face.pitchDeg, val exitingAtNanos: Long? = null,
    val vertical: Boolean = false, val verticalSideways: Boolean = false,
    val foliage: Boolean = false, val submerged: Boolean = false,
)

object WallDistanceScale {
    const val MAX_AUTO_ROW_BLOCKS = 11.0

    @JvmStatic
    fun autoRowHeightBlocks(distance: Double): Double =
        (0.046 * distance * Math.pow(120.0 / maxOf(120.0, distance), 0.12))
            .coerceIn(0.38, MAX_AUTO_ROW_BLOCKS)

    @JvmStatic
    fun targetRowHeightBlocks(wallScale: Float, distance: Double, surfaceScale: Float): Double {
        if (!wallScale.isFinite() || wallScale < 0f) return Double.NaN
        val height = if (wallScale <= 0.01f) autoRowHeightBlocks(distance)
            else wallScale.toDouble().coerceIn(0.30, MAX_AUTO_ROW_BLOCKS)
        return (height * surfaceScale).coerceAtMost(MAX_AUTO_ROW_BLOCKS * 1.15)
    }
}

object WallLyricPlacer {
    const val SURFACE_OFFSET = 0.05
    const val ROW_HEIGHT = 11f
    const val ANNOTATION_SCALE = 0.72f
    const val ANNOTATION_GAP = 2.5f
    private const val MARGIN = 0.2
    private const val MAX_WIDTH = 16
    private const val MAX_HEIGHT = 8
    private const val WALL_ALIGNMENT_DISTANCE = 12.0
    private val yawOffsets = doubleArrayOf(0.0, -14.0, 14.0, -28.0, 28.0, -44.0, 44.0, -60.0, 60.0)
    private val pitchOffsets = doubleArrayOf(0.0, -10.0, 10.0, -22.0, 22.0, -36.0, 36.0, 16.0)

    fun findCandidates(probe: WallProbe, query: WallCellQuery): List<WallCandidate> =
        findCandidates(probe, query, emptyList(), null)

    /**
     * Records whether the lines already on the walls could have changed the outcome of one
     * [place] call. When they could not, searching again with fewer of them gives the same answer.
     */
    internal class PlaceTrace {
        var occupiedMattered = false
    }

    private fun findCandidates(
        probe: WallProbe, query: WallCellQuery, occupied: List<WallPlacement>, trace: PlaceTrace?,
    ): List<WallCandidate> {
        val view = probe.viewDir.unit() ?: return emptyList()
        if (!probe.maxDistance.isFinite() || probe.maxDistance <= 0 || !probe.eye.length().isFinite()) return emptyList()
        val yaw = atan2(view.x, view.z)
        val pitch = atan2(view.y, hypot(view.x, view.z))
        val cardinalYaw = if (abs(view.z) >= abs(view.x)) {
            if (view.z >= 0) WallFace.NORTH.yawDeg else WallFace.SOUTH.yawDeg
        } else {
            if (view.x < 0) WallFace.EAST.yawDeg else WallFace.WEST.yawDeg
        }
        val wallVoxels = linkedSetOf<SurfaceVoxel>()
        val horizontalVoxels = linkedSetOf<SurfaceVoxel>()
        for (dy in yawOffsets) for (dp in pitchOffsets) {
            val azimuth = yaw + Math.toRadians(dy)
            val elevation = (pitch + Math.toRadians(dp)).coerceIn(-PI / 2, PI / 2)
            val ray = if (dy == 0.0 && dp == 0.0) view else
                WallVec3(sin(azimuth) * cos(elevation), sin(elevation), cos(azimuth) * cos(elevation))
            val voxel = march(probe.eye, ray, probe.maxDistance, query) ?: continue
            if (voxel.face.ny == 0) wallVoxels.add(voxel) else horizontalVoxels.add(voxel)
        }

        fun expandHits(voxels: Set<SurfaceVoxel>, yawFor: (SurfaceVoxel) -> Float): Set<WallCandidate> {
            val candidates = linkedSetOf<WallCandidate>()
            val hits = arrayListOf<Hit>()
            for (voxel in voxels) {
                val face = voxel.face
                val yawDeg = yawFor(voxel)
                val basis = face.basis(yawDeg)
                val hit = Hit(face, voxel.plane, basis.uCell(voxel.x, voxel.y, voxel.z),
                    basis.vCell(voxel.x, voxel.y, voxel.z), yawDeg, basis, foliage = voxel.foliage)
                if (hits.any { it.face == face && it.plane == hit.plane && it.yawDeg == yawDeg &&
                        it.foliage == hit.foliage && abs(it.u - hit.u) <= 1 && abs(it.v - hit.v) <= 1 }) continue
                val hitDist = hypot(hypot(voxel.x + 0.5 - probe.eye.x, voxel.z + 0.5 - probe.eye.z),
                    voxel.y + 0.5 - probe.eye.y)
                val (maxW, maxH) = when {
                    hitDist > 80.0 -> 48 to 24
                    hitDist > 32.0 -> 28 to 14
                    else -> MAX_WIDTH to MAX_HEIGHT
                }
                val candidate = expand(hit, query, maxW, maxH) ?: continue
                hits.add(hit)
                candidates.add(candidate)
            }
            return candidates
        }

        val wallCandidates = expandHits(wallVoxels) { it.face.yawDeg }
        val flankingWalls = buildList {
            for (placement in occupied) if (placement.face.ny == 0) {
                add(FlankingWall(placement.wallAnchor, placement.face, placement.yawDeg))
            }
            for ((face, plane, bounds, _, yawDeg) in wallCandidates) {
                val anchor = face.basis(yawDeg).point(face, plane, bounds.midU, bounds.midV, 0.0)
                add(FlankingWall(anchor, face, yawDeg))
            }
        }
        // The occupied placements come first in flankingWalls.
        val occupiedWalls = occupied.count { it.face.ny == 0 }
        val horizontalCandidates = expandHits(horizontalVoxels) { voxel ->
            var preferredYaw = cardinalYaw
            if (voxel.face == WallFace.UP) {
                var nearest = Double.POSITIVE_INFINITY
                var chosen = -1
                for ((index, wall) in flankingWalls.withIndex()) {
                    val (anchor, face, yawDeg) = wall
                    val dx = voxel.x + 0.5 - anchor.x
                    val dz = voxel.z + 0.5 - anchor.z
                    val distance = hypot(dx, dz)
                    if (distance <= WALL_ALIGNMENT_DISTANCE && distance < nearest &&
                        dx * face.nx + dz * face.nz >= -0.5 &&
                        (probe.eye.x - anchor.x) * face.nx + (probe.eye.z - anchor.z) * face.nz >= -0.5
                    ) {
                        nearest = distance
                        preferredYaw = yawDeg
                        chosen = index
                    }
                }
                // A floor aligned to a line that is already placed would be laid out differently without it.
                if (chosen in 0 until occupiedWalls) trace?.occupiedMattered = true
            }
            preferredYaw
        }
        return wallCandidates.toList() + horizontalCandidates
    }

    /** Fit at a world U/V position and verify the resulting footprint. */
    fun fitLine(
        candidate: WallCandidate, probe: WallProbe, content: WallTextContent, measure: WallLineMeasure,
        query: WallCellQuery, centerU: Double = candidate.bounds.midU, centerV: Double = candidate.bounds.midV,
        placedAtNanos: Long = 0L, frozenSongMs: Long = 0L,
    ): WallPlacement? {
        val (face, plane, wall) = candidate
        val width = 2 * (min(centerU - wall.minU, wall.maxU - centerU) - MARGIN)
        val vMargin = if (candidate.lowLedge) 0.10 else MARGIN
        val height = 2 * (min(centerV - wall.minV, wall.maxV - centerV) - vMargin)
        if (!(width > 0 && height > 0) || !content.main.any { !it.isWhitespace() }) return null
        val basis = face.basis(candidate.yawDeg)
        val anchor = basis.point(face, plane, centerU, centerV, 0.0)
        val center = basis.point(face, plane, centerU, centerV, SURFACE_OFFSET)
        val distance = (center - probe.eye).length()
        val rowHeight = ROW_HEIGHT.toDouble()
        if (!(distance > 0 && distance <= probe.maxDistance && rowHeight > 0 && rowHeight.isFinite()) ||
            probe.fovDeg !in 1e-6..179.999999 || probe.windowHeightPx <= 0
        ) return null
        val blocksPerPixel = 2 * distance * tan(Math.toRadians(probe.fovDeg) / 2) / probe.windowHeightPx
        val minimumRowHeight = if (candidate.vertical) max(0.14, 9 * blocksPerPixel)
            else max(0.22, 12 * blocksPerPixel)
        val minimum = (minimumRowHeight / rowHeight).let {
            val rounded = it.toFloat()
            if (rounded < it) Math.nextUp(rounded) else rounded
        }
        if (!probe.wallScale.isFinite() || probe.wallScale < 0f) return null
        val surfaceScale = when {
            face == WallFace.UP -> 1.28f
            face == WallFace.DOWN -> 1.15f
            candidate.vertical -> 1.12f
            else -> 1.0f
        }
        val targetRowBlocks = WallDistanceScale.targetRowHeightBlocks(probe.wallScale, distance, surfaceScale)
        if (!targetRowBlocks.isFinite()) return null
        val target = max(minimum, (targetRowBlocks / rowHeight).toFloat())
        if (!target.isFinite()) return null
        val phonetic = content.phonetic.asAnnotation()
        val translation = content.translation.asAnnotation()
        val main = content.main.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        fun fitScale(at: (Float) -> Layout?): Layout? {
            at(target)?.let { return it }
            var best = at(minimum) ?: return null
            var upper = target
            repeat(14) {
                val middle = (best.scale + upper) / 2
                val fit = at(middle)
                if (fit == null) upper = middle else best = fit
            }
            return best
        }

        val breaks by lazy { main.map(::wrapBreaks) }
        fun layout(annotations: List<String>): Layout? {
            val annotationWidth = annotations.maxOfOrNull { measure.width(it) * ANNOTATION_SCALE } ?: 0f
            val annotationHeight = if (annotations.isEmpty()) 0.0 else
                ANNOTATION_GAP + annotations.size * rowHeight * ANNOTATION_SCALE
            return fitScale { scale ->
                val fontWidth = width / scale
                if (annotationWidth > fontWidth) return@fitScale null
                val rowLimit = ((height / scale - annotationHeight) / rowHeight).toInt()
                    .coerceAtMost(if (candidate.vertical) 12 else 3)
                if (rowLimit < 1) return@fitScale null
                val rows = ArrayList<String>(rowLimit)
                for ((index, line) in main.withIndex()) {
                    if (rows.size == rowLimit) return@fitScale null
                    if (measure.width(line) <= fontWidth) rows.add(line)
                    else rows.addAll(wrap(line, breaks[index], fontWidth, rowLimit - rows.size, measure,
                        allowCharSplit = candidate.vertical) ?: return@fitScale null)
                }
                val textWidth = max(annotationWidth, rows.maxOf(measure::width)) * scale.toDouble()
                Layout(rows, scale, textWidth, (rows.size * rowHeight + annotationHeight) * scale)
            }
        }

        val options = listOf(phonetic to translation, phonetic to null, null to translation, null to null).distinct()
        val (shownPhonetic, shownTranslation, fit) = options.firstNotNullOfOrNull { (reading, meaning) ->
            layout(listOfNotNull(reading, meaning))?.let { Triple(reading, meaning, it) }
        } ?: return null
        val bounds = WallBounds(centerU - fit.width / 2, centerU + fit.width / 2,
            centerV - fit.height / 2, centerV + fit.height / 2)
        val submerged = submergedIfSupported(face, plane, center, bounds, candidate.yawDeg, candidate.foliage, query)
            ?: return null
        return WallPlacement(face, plane, anchor, center, bounds, fit.scale, fit.rows,
            shownPhonetic, shownTranslation, shownPhonetic != phonetic || shownTranslation != translation,
            placedAtNanos, null, frozenSongMs, candidate.yawDeg, candidate.pitchDeg,
            vertical = candidate.vertical, verticalSideways = false, foliage = candidate.foliage, submerged = submerged)
    }

    fun place(
        probe: WallProbe, content: WallTextContent, measure: WallLineMeasure, query: WallCellQuery,
        clear: WallClearQuery = unobstructed, occupied: List<WallPlacement> = emptyList(), placedAtNanos: Long = 0L,
        frozenSongMs: Long = 0L,
    ): WallPlacement? = place(probe, content, measure, query, clear, occupied, placedAtNanos, frozenSongMs, null)

    internal fun place(
        probe: WallProbe, content: WallTextContent, measure: WallLineMeasure, query: WallCellQuery,
        clear: WallClearQuery, occupied: List<WallPlacement>, placedAtNanos: Long, frozenSongMs: Long,
        trace: PlaceTrace?,
    ): WallPlacement? {
        if (content.main.isBlank()) return null
        val view = probe.viewDir.unit() ?: return null
        val speed = probe.velocity.length()
        val moving = speed >= 0.08
        val movement = if (moving && speed.isFinite()) probe.velocity / speed else view
        val viewWeight = when {
            occupied.isEmpty() -> if (moving) 0.26 else 0.30
            moving -> 0.22
            else -> 0.16
        }
        val moveWeight = if (moving) 0.24 else 0.20
        val right = WallVec3(-view.z, 0.0, view.x).unit() ?: WallVec3(1.0, 0.0, 0.0)
        val camUp = right.cross(view).unit() ?: WallVec3(0.0, 1.0, 0.0)
        val tanHalfFovY = tan(Math.toRadians(probe.fovDeg.coerceIn(30.0, 130.0)) / 2.0).coerceAtLeast(0.25)
        val tanHalfFovX = tanHalfFovY * 1.65
        data class OccupiedProjection(
            val dir: WallVec3, val center: WallVec3, val face: WallFace, val plane: Int,
            val weight: Double, val inFront: Boolean, val sx: Double, val sy: Double,
        )
        val occupiedProj = occupied.sortedByDescending { it.placedAtNanos }.mapIndexedNotNull { rank, occ ->
            val delta = occ.center - probe.eye
            val dir = delta.unit() ?: return@mapIndexedNotNull null
            val weight = when (rank) {
                0 -> 1.0
                1 -> 0.72
                2 -> 0.48
                else -> 0.30
            }
            val forward = dir.dot(view)
            val inFront = forward > 0.1
            val sx = if (inFront) (dir.dot(right) / forward) / tanHalfFovX else 0.0
            val sy = if (inFront) (dir.dot(camUp) / forward) / tanHalfFovY else 0.0
            OccupiedProjection(dir, occ.center, occ.face, occ.planeCoord, weight, inFront, sx, sy)
        }
        val cachedQuery = CachedCellQuery(query)
        val candidates = findCandidates(probe, cachedQuery, occupied, trace)
        val widths = HashMap<String, Float>()
        val cachedMeasure = WallLineMeasure { text -> widths.getOrPut(text) { measure.width(text) } }
        fun bestOn(candidates: List<WallCandidate>): WallPlacement? {
            var best: WallPlacement? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for (candidate in candidates.sortedByDescending { it.validCells }) {
                val (face, plane, bounds, validCells, yawDeg) = candidate
                val horizontal = face.ny != 0
                val maxDistance = if (horizontal) min(probe.maxDistance, max(24.0, probe.maxDistance * 0.75))
                    else probe.maxDistance
                val minDist = if (face == WallFace.UP) (if (moving) 5.5 else 2.0) else 0.0
                val comfort = min(if (horizontal) (if (moving) 14.0 else 10.0) else (if (moving) 13.0 else 10.0),
                    probe.maxDistance)
                val minFacing = if (face == WallFace.UP && !moving) 0.34 else 0.25
                val preference = when {
                    candidate.vertical -> 0.12
                    candidate.lowLedge -> 0.08
                    candidate.foliage -> 0.0
                    face == WallFace.UP -> 0.08
                    else -> 0.0
                }
                val basis = face.basis(yawDeg)
                val neighbors = occupied.filter { it.face == face && it.planeCoord == plane }.map {
                    basis.project(it.bounds, it.face.basis(it.yawDeg))
                }
                for (u in centerOptions(bounds.minU, bounds.maxU)) for (v in centerOptions(bounds.minV, bounds.maxV)) {
                    val center = basis.point(face, plane, u, v, SURFACE_OFFSET)
                    val delta = center - probe.eye
                    val distance = delta.length()
                    if (!(distance > 0 && distance >= minDist && distance <= maxDistance)) continue
                    val direction = delta / distance
                    val movementDot = movement.dot(direction)
                    if (face == WallFace.UP && moving && movementDot < 0.35) continue
                    val facing = -(direction.x * face.nx + direction.y * face.ny + direction.z * face.nz)
                    if (facing < minFacing) continue
                    val forward = direction.dot(view)
                    val inFront = forward > 0.1
                    val sx = if (inFront) (direction.dot(right) / forward) / tanHalfFovX else 0.0
                    val sy = if (inFront) (direction.dot(camUp) / forward) / tanHalfFovY else 0.0
                    val bottomCenterPenalty = when {
                        inFront && sy < -0.45 && abs(sx) < 0.46 -> {
                            val depth = ((-0.45 - sy) / 0.55).coerceIn(0.0, 1.0)
                            val centerFactor = (1.0 - abs(sx) / 0.46).coerceIn(0.25, 1.0)
                            -(if (moving) 0.72 else 0.55) * (0.35 + 0.65 * depth) * centerFactor
                        }
                        inFront && moving && sy < -0.18 && abs(sx) < 0.28 -> -0.22
                        inFront && sy < -0.72 -> -0.12
                        else -> 0.0
                    }
                    var spreadScore = 0.0
                    if (occupiedProj.isNotEmpty()) {
                        var minScreenDist = Double.POSITIVE_INFINITY
                        for (occ in occupiedProj) {
                            val angDeg = Math.toDegrees(acos(direction.dot(occ.dir).coerceIn(-1.0, 1.0)))
                            val screenDist = if (inFront && occ.inFront) {
                                hypot((sx - occ.sx) * 0.85, sy - occ.sy)
                            } else {
                                angDeg / 45.0
                            }
                            if (screenDist < 0.65) {
                                spreadScore -= occ.weight * 0.58 * Math.pow(1.0 - screenDist / 0.65, 1.4)
                            }
                            if (angDeg < 26.0) {
                                spreadScore -= occ.weight * 0.32 * (1.0 - angDeg / 26.0)
                            }
                            val worldDist = (center - occ.center).length()
                            if (occ.face == face && occ.plane == plane && worldDist < 7.0) {
                                spreadScore -= occ.weight * 0.24 * (1.0 - worldDist / 7.0)
                            }
                            if (screenDist < minScreenDist) minScreenDist = screenDist
                        }
                        if (minScreenDist.isFinite()) {
                            spreadScore += 0.26 * min(minScreenDist / 1.15, 1.0)
                        }
                        if (inFront && abs(sx) <= 0.82 && sy in -0.40..0.72) {
                            spreadScore += 0.08
                        }
                    }
                    val underfootPenalty = if (face == WallFace.UP && !moving && distance < 4.0) -0.12 else 0.0
                    val score = viewWeight * view.dot(direction) + moveWeight * ((movementDot + 1) / 2) +
                        0.20 * facing + 0.15 * min(validCells.toDouble() / (MAX_WIDTH * MAX_HEIGHT), 1.5) +
                        0.15 / (1 + abs(distance - comfort) / comfort) + preference + underfootPenalty +
                        bottomCenterPenalty + spreadScore
                    if (score <= bestScore || !(clear.clearFraction(probe.eye.x, probe.eye.y, probe.eye.z,
                            center.x, center.y, center.z) >= 0.96)) continue
                    val fitted = fitLine(candidate, probe, content, cachedMeasure, cachedQuery, u, v, placedAtNanos,
                        frozenSongMs) ?: continue
                    val insetU = min(0.15, (fitted.bounds.maxU - fitted.bounds.minU) / 4.0)
                    val insetV = min(0.15, (fitted.bounds.maxV - fitted.bounds.minV) / 4.0)
                    val u0 = fitted.bounds.minU + insetU
                    val u1 = fitted.bounds.maxU - insetU
                    val v0 = fitted.bounds.minV + insetV
                    val v1 = fitted.bounds.maxV - insetV
                    fun cornerClear(cu: Double, cv: Double): Boolean {
                        val point = basis.point(face, plane, cu, cv, SURFACE_OFFSET)
                        return clear.clearFraction(probe.eye.x, probe.eye.y, probe.eye.z, point.x, point.y, point.z) >= 0.96
                    }
                    if (!(cornerClear(u0, v0) && cornerClear(u0, v1) &&
                            cornerClear(u1, v0) && cornerClear(u1, v1))) continue
                    if (neighbors.any { it.overlaps(fitted.bounds) }) {
                        // The only hard rejection caused by lines that are already placed.
                        trace?.occupiedMattered = true
                        continue
                    }
                    best = fitted
                    bestScore = score
                }
            }
            return best
        }
        return bestOn(candidates.filter { it.face.ny == 0 && !it.vertical && !it.lowLedge && !it.foliage })
            ?: bestOn(candidates.filter { it.vertical || it.lowLedge || it.foliage })
            ?: bestOn(candidates.filter { it.face.ny != 0 })
    }

    fun isSupported(placement: WallPlacement, query: WallCellQuery): Boolean {
        val (face, plane, _, center, bounds) = placement
        if (submergedIfSupported(face, plane, center, bounds, placement.yawDeg, placement.foliage, query) != null) {
            return true
        }
        val basis = face.basis(placement.yawDeg)
        val x = floor(center.x).toInt()
        val y = floor(center.y).toInt()
        val z = floor(center.z).toInt()
        val hit = Hit(face, plane, basis.uCell(x, y, z), basis.vCell(x, y, z), placement.yawDeg, basis,
            foliage = placement.foliage)
        for (u in floor(bounds.minU).toInt() until ceil(bounds.maxU).toInt()) {
            for (v in floor(bounds.minV).toInt() until ceil(bounds.maxV).toInt()) {
                if (hit.cell(query, u, v, 0) == WallCell.UNLOADED || hit.cell(query, u, v, 1) == WallCell.UNLOADED) {
                    return false
                }
            }
        }
        return WallSurfaceFold.isConformedSupported(placement, query)
    }

    private fun submergedIfSupported(
        face: WallFace, plane: Int, center: WallVec3, bounds: WallBounds, yawDeg: Float, foliage: Boolean,
        query: WallCellQuery,
    ): Boolean? {
        val basis = face.basis(yawDeg)
        val x = floor(center.x).toInt()
        val y = floor(center.y).toInt()
        val z = floor(center.z).toInt()
        val hit = Hit(face, plane, basis.uCell(x, y, z), basis.vCell(x, y, z), yawDeg, basis, foliage = foliage)
        if (!hit.valid(query, hit.u, hit.v)) return null
        var total = 0
        var backing = 0
        var passable = 0
        var boundsCellsAnyWater = false
        for (u in floor(bounds.minU).toInt() until ceil(bounds.maxU).toInt()) {
            for (v in floor(bounds.minV).toInt() until ceil(bounds.maxV).toInt()) {
                val back = hit.cell(query, u, v, 0)
                val front = hit.cell(query, u, v, 1)
                if (back == WallCell.UNLOADED || front == WallCell.UNLOADED) return null
                if (back.supports(foliage)) backing++
                if (front.isPassable()) passable++
                if (front == WallCell.WATER) boundsCellsAnyWater = true
                total++
            }
        }
        if (total == 0 || backing * 4 < total * 3 || passable * 10 < total * 7) return null
        return hit.cell(query, hit.u, hit.v, 1) == WallCell.WATER || boundsCellsAnyWater
    }

    private data class FlankingWall(val anchor: WallVec3, val face: WallFace, val yawDeg: Float)

    private data class Layout(val rows: List<String>, val scale: Float, val width: Double, val height: Double)

    private data class Hit(
        val face: WallFace, val plane: Int, val u: Int, val v: Int, val yawDeg: Float, val basis: SurfaceBasis,
        val foliage: Boolean = false,
    ) {
        fun cell(query: WallCellQuery, u: Int, v: Int, front: Int): WallCell = query.cell(
            blockOf(basis.ux, u) + blockOf(basis.vx, v) + abs(face.nx) * plane + face.nx * front,
            blockOf(basis.uy, u) + blockOf(basis.vy, v) + abs(face.ny) * plane + face.ny * front,
            blockOf(basis.uz, u) + blockOf(basis.vz, v) + abs(face.nz) * plane + face.nz * front,
        )

        fun valid(query: WallCellQuery, u: Int, v: Int): Boolean =
            cell(query, u, v, 0).supports(foliage) && cell(query, u, v, 1).isPassable()
    }

    private data class SurfaceVoxel(val face: WallFace, val x: Int, val y: Int, val z: Int, val foliage: Boolean = false) {
        val plane get() = abs(face.nx) * x + abs(face.ny) * y + abs(face.nz) * z
    }

    /** Voxel DDA, advancing tied axes together so edge-only contacts are skipped. */
    private fun march(eye: WallVec3, ray: WallVec3, limit: Double, query: WallCellQuery): SurfaceVoxel? {
        val origin = doubleArrayOf(eye.x, eye.y, eye.z)
        val dir = doubleArrayOf(ray.x, ray.y, ray.z)
        val step = IntArray(3) { if (dir[it] < 0) -1 else 1 }
        val cell = IntArray(3) { floor(origin[it]).toInt() }
        val stride = DoubleArray(3) { abs(1.0 / dir[it]) }
        val next = DoubleArray(3) {
            if (dir[it] == 0.0) Double.POSITIVE_INFINITY else
                ((cell[it].toDouble() + if (step[it] > 0) 1 else 0) - origin[it]) / dir[it]
        }
        var face: WallFace? = null
        while (true) {
            val (x, y, z) = cell
            val material = query.cell(x, y, z)
            if (material == WallCell.UNLOADED) return null
            if (face != null && !material.isPassable()) {
                return if (material == WallCell.BACKING || material == WallCell.FOLIAGE) {
                    SurfaceVoxel(face, x, y, z, foliage = (material == WallCell.FOLIAGE))
                } else null
            }
            val crossing = next.min()
            if (crossing > limit) return null
            var axis = -1
            for (i in next.indices) if (next[i] == crossing) {
                cell[i] += step[i]
                next[i] += stride[i]
                if (axis == -1 || abs(dir[i]) > abs(dir[axis])) axis = i
            }
            face = when (axis) {
                0 -> if (step[0] > 0) WallFace.WEST else WallFace.EAST
                1 -> if (step[1] < 0) WallFace.UP else WallFace.DOWN
                2 -> if (step[2] > 0) WallFace.NORTH else WallFace.SOUTH
                else -> null
            }
        }
    }

    /** Find the largest dense rectangle through the hit, then expand outward for distant wide walls. */
    private fun expand(hit: Hit, query: WallCellQuery, maxW: Int = MAX_WIDTH, maxH: Int = MAX_HEIGHT): WallCandidate? {
        if (hit.foliage && hit.face.ny != 0) return null
        val width = MAX_WIDTH * 2 - 1
        val height = MAX_HEIGHT * 2 - 1
        val u0 = hit.u - MAX_WIDTH + 1
        val v0 = hit.v - MAX_HEIGHT + 1
        val sums = Array(width + 1) { IntArray(height + 1) }
        for (u in 0 until width) for (v in 0 until height) {
            val valid = if (hit.valid(query, u0 + u, v0 + v)) 1 else 0
            sums[u + 1][v + 1] = valid + sums[u][v + 1] + sums[u + 1][v] - sums[u][v]
        }
        fun count(l: Int, r: Int, b: Int, t: Int) = sums[r][t] - sums[l][t] - sums[r][b] + sums[l][b]
        val hu = MAX_WIDTH - 1
        val hv = MAX_HEIGHT - 1
        if (count(hu, hu + 1, hv, hv + 1) == 0) return null
        // Follow supported cells from the hit, allowing one-cell gaps along each axis.
        val directions = intArrayOf(1, 0, -1, 0, 1)
        fun connected(l: Int, r: Int, b: Int, t: Int, total: Int): Boolean {
            val seen = BooleanArray(width * height)
            val pending = ArrayDeque<Int>()
            pending.add(hu * height + hv)
            seen[pending.first()] = true
            var visited = 0
            while (pending.isNotEmpty()) {
                val index = pending.removeFirst()
                visited++
                for (i in 0..3) for (step in 1..2) {
                    val u = index / height + directions[i] * step
                    val v = index % height + directions[i + 1] * step
                    if (u !in l until r || v !in b until t) break
                    if (count(u, u + 1, v, v + 1) == 0) continue
                    val next = u * height + v
                    if (!seen[next]) {
                        seen[next] = true
                        pending.add(next)
                    }
                    break
                }
            }
            return visited == total
        }
        fun bestRectangle(
            minWidth: Int, maxWidth: Int, minHeight: Int, vertical: Boolean, lowLedge: Boolean, foliage: Boolean,
        ): WallCandidate? {
            var best: WallCandidate? = null
            var bestOffset = Int.MAX_VALUE
            var bestValid = 0
            for (l in 0..hu) for (r in max(hu + 1, l + minWidth)..(l + maxWidth)) {
                for (b in 0..hv) for (t in max(hv + 1, b + minHeight)..(b + MAX_HEIGHT)) {
                    val valid = count(l, r, b, t)
                    if (valid < bestValid) continue
                    val offset = abs(l + r - 2 * hu - 1) + abs(b + t - 2 * hv - 1)
                    val area = (r - l) * (t - b)
                    if ((valid == bestValid && offset >= bestOffset) || valid * 4 < area * 3) continue
                    if (count(l, l + 1, b, t) == 0 || count(r - 1, r, b, t) == 0 ||
                        count(l, r, b, b + 1) == 0 || count(l, r, t - 1, t) == 0) continue
                    if (valid != area && !connected(l, r, b, t, valid)) continue
                    val bounds = WallBounds((u0 + l).toDouble(), (u0 + r).toDouble(),
                        (v0 + b).toDouble(), (v0 + t).toDouble())
                    best = WallCandidate(hit.face, hit.plane, bounds, valid, hit.yawDeg,
                        vertical = vertical, lowLedge = lowLedge, foliage = foliage)
                    bestOffset = offset
                    bestValid = valid
                }
            }
            return best
        }
        fun growDistantWall(core: WallCandidate): WallCandidate {
            var l = floor(core.bounds.minU).toInt()
            var r = ceil(core.bounds.maxU).toInt()
            var b = floor(core.bounds.minV).toInt()
            var t = ceil(core.bounds.maxV).toInt()
            var valid = core.validCells
            var growing = true
            while (growing) {
                growing = false
                if (r - l < maxW) {
                    if (hit.u - (l - 1) < maxW) {
                        var add = 0
                        for (v in b until t) if (hit.valid(query, l - 1, v)) add++
                        val newArea = (r - l + 1) * (t - b)
                        if (add > 0 && add * 4 >= (t - b) * 3 && (valid + add) * 4 >= newArea * 3) {
                            l--; valid += add; growing = true
                        }
                    }
                    if (r - l < maxW && r - hit.u < maxW) {
                        var add = 0
                        for (v in b until t) if (hit.valid(query, r, v)) add++
                        val newArea = (r - l + 1) * (t - b)
                        if (add > 0 && add * 4 >= (t - b) * 3 && (valid + add) * 4 >= newArea * 3) {
                            r++; valid += add; growing = true
                        }
                    }
                }
                if (t - b < maxH) {
                    if (hit.v - (b - 1) < maxH) {
                        var add = 0
                        for (u in l until r) if (hit.valid(query, u, b - 1)) add++
                        val newArea = (r - l) * (t - b + 1)
                        if (add > 0 && add * 4 >= (r - l) * 3 && (valid + add) * 4 >= newArea * 3) {
                            b--; valid += add; growing = true
                        }
                    }
                    if (t - b < maxH && t - hit.v < maxH) {
                        var add = 0
                        for (u in l until r) if (hit.valid(query, u, t)) add++
                        val newArea = (r - l) * (t - b + 1)
                        if (add > 0 && add * 4 >= (r - l) * 3 && (valid + add) * 4 >= newArea * 3) {
                            t++; valid += add; growing = true
                        }
                    }
                }
            }
            return if (valid == core.validCells) core else core.copy(
                bounds = WallBounds(l.toDouble(), r.toDouble(), b.toDouble(), t.toDouble()),
                validCells = valid,
            )
        }
        if (hit.foliage) return bestRectangle(3, MAX_WIDTH, 2, vertical = false, lowLedge = false, foliage = true)
        val wall = bestRectangle(3, MAX_WIDTH, 2, vertical = false, lowLedge = false, foliage = false)
        if (wall != null) {
            return if (hit.face.ny == 0 && (maxW > MAX_WIDTH || maxH > MAX_HEIGHT)) growDistantWall(wall) else wall
        }
        if (hit.face.ny != 0) return null
        return bestRectangle(1, 2, 4, vertical = true, lowLedge = false, foliage = false)
            ?: bestRectangle(3, MAX_WIDTH, 1, vertical = false, lowLedge = true, foliage = false)
    }

    private fun centerOptions(min: Double, max: Double): List<Double> = buildList {
        val mid = (min + max) / 2
        add(mid)
        for (step in 1 until (max - min).toInt()) {
            add(mid - step * 0.5)
            add(mid + step * 0.5)
        }
    }

    private fun isCjk(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
        else -> false
    }

    private fun wrapBreaks(text: String): List<Int> = buildList {
        val chars = BreakIterator.getCharacterInstance(Locale.ROOT)
        chars.setText(text)
        var start = chars.first()
        var end = chars.next()
        while (end != BreakIterator.DONE) {
            if (end == text.length || text[end].isWhitespace() || text[end - 1].isWhitespace() ||
                isCjk(text.codePointAt(start)) || isCjk(text.codePointAt(end))) add(end)
            start = end
            end = chars.next()
        }
    }

    private fun wrap(
        text: String, breaks: List<Int>, width: Double, limit: Int, measure: WallLineMeasure, allowCharSplit: Boolean,
    ): List<String>? {
        val characters by lazy { BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) } }
        val rows = ArrayList<String>(limit)
        var start = 0
        var cut = 0
        while (start < text.length && rows.size < limit) {
            while (start < text.length && text[start].isWhitespace()) start++
            if (start == text.length) break
            while (cut < breaks.size && breaks[cut] <= start) cut++
            var end = start
            var row = ""
            while (cut < breaks.size) {
                val part = text.substring(start, breaks[cut]).trimEnd()
                if (measure.width(part) > width) break
                row = part
                end = breaks[cut++]
            }
            if (end == start && allowCharSplit) {
                var charEnd = characters.following(start)
                while (charEnd != BreakIterator.DONE && charEnd < breaks[cut]) {
                    val part = text.substring(start, charEnd)
                    if (measure.width(part) > width) break
                    row = part
                    end = charEnd
                    charEnd = characters.next()
                }
            }
            if (end == start) return null
            rows.add(row)
            start = end
        }
        return rows.takeIf { text.substring(start).isBlank() }
    }
}

/** Tracks one line key per world. Retirement freezes the last song time observed for that line. */
class WallLyricTrail(private val clockNanos: () -> Long = System::nanoTime) {
    private var worldToken: Any? = null
    private var songKey: Any? = null
    private var seekGeneration = 0
    private var pausedAtNanos: Long? = null
    private var lineKey: Any? = null
    private var current: WallPlacement? = null
    private var lastSongMs = 0L
    private val retired = ArrayDeque<WallPlacement>()
    private val exiting = ArrayDeque<WallPlacement>()
    private var gapSinceNanos: Long? = null

    val lastFallbackKey: Any? get() = lineKey.takeIf { current == null }
    val alpha: Float get() = pausedAtNanos?.let {
        (1f - (clockNanos() - it).toFloat() / PAUSE_FADE_NANOS).coerceIn(0f, 1f)
    } ?: 1f

    /** Call before placing or drawing. Song keys compare by value and world tokens by identity. */
    fun syncPlayback(songKey: Any?, seekGeneration: Int, worldToken: Any?, paused: Boolean) {
        syncWorld(worldToken)
        if (this.songKey != songKey || this.seekGeneration != seekGeneration) {
            clear()
            this.songKey = songKey
            this.seekGeneration = seekGeneration
        }
        if (paused) onPause() else onResume()
    }

    fun syncWorld(token: Any?) {
        if (token == null || token !== worldToken) clear()
        worldToken = token
    }

    fun clear() {
        lineKey = null
        current = null
        lastSongMs = 0L
        retired.clear()
        exiting.clear()
        gapSinceNanos = null
    }

    fun onPause() {
        if (pausedAtNanos == null) pausedAtNanos = clockNanos()
    }

    fun onResume() {
        pausedAtNanos = null
    }

    fun promoteOrPlace(
        lineKey: Any, content: WallTextContent, songMs: Long, probe: WallProbe, measure: WallLineMeasure,
        query: WallCellQuery, clear: WallClearQuery = unobstructed, maxLines: Int,
    ): WallPlacement? {
        val now = clockNanos()
        val budget = maxLines.coerceIn(1, 12)
        prune(query, budget, now)
        if (pausedAtNanos == null) {
            if (this.lineKey != lineKey) {
                current?.let { retired.addLast(it.copy(retiredAtNanos = now, frozenSongMs = maxOf(lastSongMs, songMs))) }
                this.lineKey = lineKey
                current = null
                if (probe.maxDistance > 0 && !content.main.isBlank()) {
                    val occupied = retired.toList()
                    val trace = WallLyricPlacer.PlaceTrace()
                    for (evictions in 0..occupied.size) {
                        trace.occupiedMattered = false
                        val placed = WallLyricPlacer.place(probe, content, measure, query, clear,
                            occupied.drop(evictions), now, songMs, trace)
                        if (placed == null) {
                            // Nothing here was blocked by an older line, so dropping more of them and
                            // running the whole search again cannot find a spot either.
                            if (!trace.occupiedMattered) break
                            continue
                        }
                        current = placed
                        repeat(max(evictions, occupied.size + 1 - budget)) { exitOldest(now) }
                        break
                    }
                }
            }
            lastSongMs = songMs
        }
        updateGap(now)
        return current
    }

    fun updateSongMs(songMs: Long) {
        if (pausedAtNanos == null) lastSongMs = songMs
    }

    fun tick(query: WallCellQuery, maxLines: Int) = prune(query, maxLines.coerceIn(1, 12), clockNanos())

    fun active(): WallPlacement? = current
    fun trails(): List<WallPlacement> = retired.toList()
    fun exiting(): List<WallPlacement> = exiting.toList()
    fun retiredCount(): Int = retired.size
    fun retireRank(p: WallPlacement): Int {
        if (p == current) return 0
        val index = retired.indexOf(p)
        return if (index >= 0) retired.size - index else -1
    }

    fun allVisible(): List<WallPlacement> =
        if (alpha > 0f) listOfNotNull(current) + retired + exiting else emptyList()

    @JvmOverloads
    fun exitAll(songMs: Long = lastSongMs): Int {
        val now = clockNanos()
        val frozen = maxOf(lastSongMs, songMs)
        lastSongMs = frozen
        val moved = (if (current != null) 1 else 0) + retired.size
        current?.let {
            exiting.addLast(it.copy(retiredAtNanos = it.retiredAtNanos ?: now, frozenSongMs = frozen, exitingAtNanos = now))
        }
        while (retired.isNotEmpty()) {
            exiting.addLast(retired.removeFirst().copy(exitingAtNanos = now))
        }
        current = null
        gapSinceNanos = null
        return moved
    }

    private fun exitOldest(now: Long) {
        exiting.addLast(retired.removeFirst().copy(exitingAtNanos = now))
    }

    private fun updateGap(now: Long) {
        if (current != null) {
            gapSinceNanos = null
            return
        }
        val since = gapSinceNanos ?: now.also { gapSinceNanos = it }
        if (now - since >= GAP_NANOS) while (retired.isNotEmpty()) exitOldest(now)
    }

    private fun prune(query: WallCellQuery, budget: Int, now: Long) {
        current = current?.takeIf { WallLyricPlacer.isSupported(it, query) }
        retired.removeAll { !WallLyricPlacer.isSupported(it, query) }
        exiting.removeAll { now - checkNotNull(it.exitingAtNanos) >= EXIT_ANIM_NANOS ||
            !WallLyricPlacer.isSupported(it, query) }
        while (retired.size + (if (current != null) 1 else 0) > budget) exitOldest(now)
        updateGap(now)
    }

    companion object {
        const val EXIT_ANIM_NANOS = 420_000_000L
        private const val GAP_NANOS = 16_000_000_000L
        private const val PAUSE_FADE_NANOS = 1_000_000_000L
    }
}

private class CachedCellQuery(private val inner: WallCellQuery, private val limit: Int = 65_536) : WallCellQuery {
    private val seen = HashMap<Long, WallCell>(4096)

    override fun cell(x: Int, y: Int, z: Int): WallCell {
        val key = (((x.toLong() and 0x3FFFFFFL) shl 38) or ((z.toLong() and 0x3FFFFFFL) shl 12) or (y.toLong() and 0xFFFL))
        seen[key]?.let { return it }
        val resolved = inner.cell(x, y, z)
        if (seen.size < limit) seen[key] = resolved
        return resolved
    }
}

private val WallBounds.midU get() = (minU + maxU) / 2
private val WallBounds.midV get() = (minV + maxV) / 2
private fun WallBounds.overlaps(other: WallBounds): Boolean =
    minU < other.maxU + 0.2 && maxU + 0.2 > other.minU && minV < other.maxV + 0.2 && maxV + 0.2 > other.minV

private fun WallCell.isPassable() = this == WallCell.OPEN || this == WallCell.WATER
private fun WallCell.supports(foliage: Boolean) = this == WallCell.BACKING || (foliage && this == WallCell.FOLIAGE)

private val unobstructed = WallClearQuery { _, _, _, _, _, _ -> 1.0 }

/** U is render-right and V is render-up, matching LegacyWorld.push for the chosen yaw and pitch. */
private data class SurfaceBasis(val ux: Int, val uy: Int, val uz: Int, val vx: Int, val vy: Int, val vz: Int) {
    fun uCell(x: Int, y: Int, z: Int) = blockOf(ux, x) + blockOf(uy, y) + blockOf(uz, z)
    fun vCell(x: Int, y: Int, z: Int) = blockOf(vx, x) + blockOf(vy, y) + blockOf(vz, z)

    fun point(face: WallFace, plane: Int, u: Double, v: Double, offset: Double): WallVec3 {
        val surface = plane.toDouble() + if (face.nx + face.ny + face.nz > 0) 1 else 0
        return WallVec3(
            ux * u + vx * v + abs(face.nx) * surface + face.nx * offset,
            uy * u + vy * v + abs(face.ny) * surface + face.ny * offset,
            uz * u + vz * v + abs(face.nz) * surface + face.nz * offset,
        )
    }

    fun project(bounds: WallBounds, source: SurfaceBasis): WallBounds {
        if (this == source) return bounds
        val uu = ux * source.ux + uy * source.uy + uz * source.uz
        val uv = ux * source.vx + uy * source.vy + uz * source.vz
        val vu = vx * source.ux + vy * source.uy + vz * source.uz
        val vv = vx * source.vx + vy * source.vy + vz * source.vz
        // The cardinal bases differ by signed permutations, so opposite corners span the rectangle.
        val u0 = uu * bounds.minU + uv * bounds.minV
        val u1 = uu * bounds.maxU + uv * bounds.maxV
        val v0 = vu * bounds.minU + vv * bounds.minV
        val v1 = vu * bounds.maxU + vv * bounds.maxV
        return WallBounds(min(u0, u1), max(u0, u1), min(v0, v1), max(v0, v1))
    }
}

private fun WallFace.basis(yawDeg: Float): SurfaceBasis {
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
    return SurfaceBasis(ux, 0, uz, uz * ny, 1 - abs(ny), -ux * ny)
}

// A reversed axis maps [i, i + 1] to [-i - 1, -i], in either direction.
private fun blockOf(axis: Int, cell: Int): Int = when (axis) {
    1 -> cell
    -1 -> -cell - 1
    else -> 0
}

private operator fun WallVec3.minus(other: WallVec3) = WallVec3(x - other.x, y - other.y, z - other.z)
private operator fun WallVec3.div(value: Double) = WallVec3(x / value, y / value, z / value)
private fun WallVec3.dot(other: WallVec3) = x * other.x + y * other.y + z * other.z
private fun WallVec3.cross(other: WallVec3) = WallVec3(
    y * other.z - z * other.y,
    z * other.x - x * other.z,
    x * other.y - y * other.x,
)
private fun WallVec3.length() = hypot(hypot(x, z), y)
private fun WallVec3.unit() = length().takeIf { it > 0 && it.isFinite() }?.let { this / it }
private fun String?.asAnnotation() = this?.trim()?.takeIf(String::isNotEmpty)?.replace(Regex("[\\r\\n]+"), " ")
