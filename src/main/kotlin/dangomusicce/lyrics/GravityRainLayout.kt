package dangomusicce.lyrics

import dangomusicce.platform.WallCell
import java.util.Random
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

data class RainToken @JvmOverloads constructor(
    val text: String,
    val charIndex: Int,
    val charLength: Int,
    val isCjk: Boolean,
    val spaceBefore: Boolean = false,
)

data class RainColumnSpec(
    val tokens: List<RainToken>,
    val columnIndex: Int,
    val columnCount: Int,
)

enum class RainPhase {
    WAITING,
    PLUNGING,
    DRIFTING,
    FALLING,
    IMPACTED,
}

data class RainDropSample(
    val y: Double,
    val alpha: Float,
    val scaleX: Float,
    val scaleY: Float,
    val phase: RainPhase,
    val impacted: Boolean,
)

data class RainColumnBounds(
    val groundY: Double,
    val hasGround: Boolean,
    val ceilingY: Double?,
)

data class RecentRainSpot(
    val x: Double,
    val z: Double,
    val relYawDeg: Double,
    val depth: Double,
)

data class RainSpotCandidate(
    val offsetDeg: Double,
    val depth: Double,
)

object GravityRainLayout {
    const val DEFAULT_PLUNGE_DURATION_SEC = 0.30f
    const val DEFAULT_GRAVITY = 36.0

    private const val LEADING_PUNCT = "「『（《【“‘([{"
    private const val TRAILING_PUNCT = "，。、！？；：」』）》】”’…—,.!?;:)]}"

    private fun isCjkCodePoint(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL,
        -> true
        else -> false
    }

    /** Split lyric text vertically into CJK single-char drops and Latin whole-word (or letter-by-letter) drops. */
    @JvmOverloads
    fun tokenize(text: String, splitLatinLetters: Boolean = false): List<RainToken> {
        if (text.isBlank()) return emptyList()
        val tokens = ArrayList<RainToken>()
        val word = StringBuilder()
        var wordStart = 0
        var wordSpaceBefore = false
        var sawSpace = false
        var nonSpaceIndex = 0
        var pendingPrefix = StringBuilder()
        var prefixStart = -1

        fun flushWord() {
            if (word.isEmpty()) return
            val full = buildString {
                if (pendingPrefix.isNotEmpty()) append(pendingPrefix)
                append(word)
            }
            val startIdx = if (prefixStart >= 0) prefixStart else wordStart
            pendingPrefix.clear()
            prefixStart = -1
            tokens += RainToken(full, startIdx, full.length, isCjk = false, spaceBefore = wordSpaceBefore)
            word.clear()
            wordSpaceBefore = false
        }

        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charLen = Character.charCount(cp)
            val piece = text.substring(i, i + charLen)
            i += charLen

            if (Character.isWhitespace(cp)) {
                flushWord()
                if (tokens.isNotEmpty()) sawSpace = true
                continue
            }

            if (charLen == 1 && piece[0] in LEADING_PUNCT) {
                flushWord()
                if (prefixStart < 0) prefixStart = nonSpaceIndex
                pendingPrefix.append(piece)
                nonSpaceIndex += charLen
                continue
            }

            if (charLen == 1 && piece[0] in TRAILING_PUNCT) {
                if (word.isNotEmpty()) {
                    word.append(piece)
                    nonSpaceIndex += charLen
                } else if (!sawSpace && tokens.isNotEmpty() && pendingPrefix.isEmpty()) {
                    val last = tokens.removeAt(tokens.lastIndex)
                    tokens += last.copy(text = last.text + piece, charLength = last.charLength + charLen)
                    nonSpaceIndex += charLen
                } else {
                    if (prefixStart < 0) prefixStart = nonSpaceIndex
                    val combined = pendingPrefix.toString() + piece
                    val startIdx = prefixStart
                    pendingPrefix.clear()
                    prefixStart = -1
                    tokens += RainToken(combined, startIdx, combined.length, isCjk = true, spaceBefore = sawSpace)
                    sawSpace = false
                    nonSpaceIndex += charLen
                }
                continue
            }

            val cjk = isCjkCodePoint(cp)
            if (cjk || splitLatinLetters) {
                flushWord()
                val combined = if (pendingPrefix.isNotEmpty()) {
                    val s = pendingPrefix.toString() + piece
                    pendingPrefix.clear()
                    s
                } else piece
                val startIdx = if (prefixStart >= 0) prefixStart else nonSpaceIndex
                prefixStart = -1
                tokens += RainToken(combined, startIdx, combined.length, isCjk = cjk, spaceBefore = sawSpace)
                sawSpace = false
                nonSpaceIndex += charLen
            } else {
                if (word.isEmpty()) {
                    wordStart = nonSpaceIndex
                    wordSpaceBefore = sawSpace
                    sawSpace = false
                }
                word.append(piece)
                nonSpaceIndex += charLen
            }
        }
        flushWord()
        if (pendingPrefix.isNotEmpty()) {
            val stray = pendingPrefix.toString()
            tokens += RainToken(stray, prefixStart.coerceAtLeast(0), stray.length, isCjk = true, spaceBefore = sawSpace)
        }
        return tokens
    }

    /** Partition long lines cleanly into 1..3 balanced vertical columns when [splitLongLines] is enabled. */
    fun splitColumns(tokens: List<RainToken>, splitLongLines: Boolean, maxPerColumn: Int = 8): List<RainColumnSpec> {
        if (tokens.isEmpty()) return emptyList()
        val limit = maxPerColumn.coerceAtLeast(1)
        if (!splitLongLines || tokens.size <= limit) {
            return listOf(RainColumnSpec(tokens, columnIndex = 0, columnCount = 1))
        }
        val cols = ceil(tokens.size / limit.toDouble()).toInt().coerceIn(2, 3)
        val base = tokens.size / cols
        val rem = tokens.size % cols
        val result = ArrayList<RainColumnSpec>(cols)
        var offset = 0
        for (c in 0 until cols) {
            val count = base + if (c < rem) 1 else 0
            result += RainColumnSpec(tokens.subList(offset, offset + count), columnIndex = c, columnCount = cols)
            offset += count
        }
        return result
    }

    fun splitColumns(tokens: List<RainToken>, maxPerColumn: Int = 9): List<RainColumnSpec> =
        splitColumns(tokens, splitLongLines = true, maxPerColumn = maxPerColumn)

    /** Right-to-left column offset: column 0 sits at screen-right (+), later columns move left (-). */
    fun columnLateralOffset(columnIndex: Int, columnCount: Int, colStep: Double): Double =
        ((columnCount - 1) / 2.0 - columnIndex) * colStep

    /** Compute world-space text scale locked at spawn time so glyph size & line spacing stay fixed as player moves. */
    fun worldGlyphScale(rainScaleSetting: Float, spawnDistance: Double): Float {
        val rowBlocks = if (rainScaleSetting <= 0.01f) {
            (0.056 * spawnDistance.coerceAtLeast(4.0)).coerceIn(0.32, 2.40)
        } else {
            0.48 * rainScaleSetting.toDouble().coerceIn(0.4, 2.5)
        }
        return (rowBlocks / WallLyricPlacer.ROW_HEIGHT).toFloat()
    }

    /** Sample random spawn distance in [8, 32] blocks, heavily weighted (80%) toward [16, 32]. */
    fun sampleRandomDepth(random: Random): Double =
        if (random.nextDouble() < 0.80) 16.0 + random.nextDouble() * 16.0
        else 8.0 + random.nextDouble() * 8.0

    /** Sample random initial drop height in [8, 32] blocks, heavily weighted (80%) toward [16, 32]. */
    fun sampleRandomDropHeight(random: Random): Double =
        if (random.nextDouble() < 0.80) 16.0 + random.nextDouble() * 16.0
        else 8.0 + random.nextDouble() * 8.0

    /** Compute automatic ripple radius multiplier from column drop count with subtle natural randomness. */
    fun autoRippleScale(columnDropCount: Int, random: Random): Float {
        val count = columnDropCount.coerceAtLeast(1)
        val base = (1.55 / count.toDouble().pow(0.24)).coerceIn(0.58, 1.55)
        val jitter = 0.86 + random.nextDouble() * 0.28
        return (base * jitter).toFloat().coerceIn(0.50f, 1.85f)
    }

    /** Cumulative vertical spacing units for each drop in a column. */
    fun columnUnitOffsets(tokens: List<RainToken>, splitLatinLetters: Boolean): DoubleArray {
        val offsets = DoubleArray(tokens.size)
        var accum = 0.0
        for (i in 1 until tokens.size) {
            val tok = tokens[i]
            accum += when {
                tok.isCjk -> 1.0
                splitLatinLetters -> if (tok.spaceBefore) 1.30 else 0.70
                else -> 0.86
            }
            offsets[i] = accum
        }
        return offsets
    }

    /** Gather up to [maxLines] continuous vocal lines starting at [currentIndex], stopping before any interlude. */
    fun upcomingLineIndices(
        lines: List<LyricLine>,
        detector: WallInterludeDetector,
        currentIndex: Int,
        maxLines: Int,
        maxLookaheadMs: Long = 14_000L,
    ): List<Int> {
        if (currentIndex !in lines.indices || maxLines <= 0) return emptyList()
        val result = ArrayList<Int>(maxLines)
        result += currentIndex
        val baseMs = lines[currentIndex].timeMs
        for (next in (currentIndex + 1) until lines.size) {
            if (result.size >= maxLines) break
            val cand = lines[next]
            if (cand.text.isBlank()) continue
            if (cand.timeMs - baseMs > maxLookaheadMs) break
            val prev = lines[result.last()]
            val midMs = prev.timeMs + (cand.timeMs - prev.timeMs) / 2L
            val preMs = (cand.timeMs - 1L).coerceAtLeast(prev.timeMs)
            if (detector.resolve(midMs) is WallSongState.Interlude ||
                detector.resolve(preMs) is WallSongState.Interlude
            ) {
                break
            }
            result += next
        }
        return result
    }

    /** Pick an uncrowded horizontal angle & depth, repelling both active lines and recently fallen spots. */
    fun chooseSpreadSpot(
        spreadDeg: Double,
        fixedDepth: Double?,
        slotIndex: Int,
        slotCount: Int,
        activeAnchors: List<Pair<Double, Double>>,
        recentSpots: List<RecentRainSpot>,
        eyeX: Double,
        eyeZ: Double,
        viewYawDeg: Double,
        random: Random,
    ): RainSpotCandidate {
        val randomSpread = spreadDeg < 0.0
        val maxSpread = when {
            randomSpread -> 50.0
            slotCount > 1 -> max(spreadDeg, 16.0)
            else -> spreadDeg
        }
        fun nextDepth(): Double = if (fixedDepth == null) sampleRandomDepth(random)
        else (fixedDepth + (random.nextDouble() - 0.5) * 1.4).coerceIn(8.0, 32.0)

        if (!randomSpread && slotCount <= 1 && maxSpread < 0.5) {
            return RainSpotCandidate(0.0, fixedDepth ?: sampleRandomDepth(random))
        }

        val candidates = ArrayList<RainSpotCandidate>(16)
        if (slotCount > 1 && !randomSpread) {
            val bandWidth = (2.0 * maxSpread) / slotCount
            val bandRight = maxSpread - slotIndex * bandWidth
            val bandLeft = bandRight - bandWidth
            for (i in 0 until 10) {
                val u = (i + random.nextDouble()) / 10.0
                candidates += RainSpotCandidate(bandLeft + u * bandWidth, nextDepth())
            }
            if (maxSpread >= 35.0) {
                val wingSpan = (maxSpread - 35.0).coerceAtLeast(0.5)
                repeat(2) {
                    candidates += RainSpotCandidate(-maxSpread + random.nextDouble() * wingSpan, nextDepth())
                    candidates += RainSpotCandidate(35.0 + random.nextDouble() * wingSpan, nextDepth())
                }
            } else {
                for (i in 0 until 4) {
                    val u = (i + random.nextDouble()) / 4.0
                    candidates += RainSpotCandidate(-maxSpread + u * (2.0 * maxSpread), nextDepth())
                }
            }
        } else if (maxSpread >= 35.0) {
            val wingSpan = (maxSpread - 35.0).coerceAtLeast(0.5)
            repeat(4) {
                candidates += RainSpotCandidate(-maxSpread + random.nextDouble() * wingSpan, nextDepth())
                candidates += RainSpotCandidate(35.0 + random.nextDouble() * wingSpan, nextDepth())
            }
            val innerStrata = 8
            val innerSpan = 70.0 / innerStrata
            for (s in 0 until innerStrata) {
                candidates += RainSpotCandidate(-35.0 + (s + random.nextDouble()) * innerSpan, nextDepth())
            }
        } else {
            val strata = 7
            val stratumSpan = (2.0 * maxSpread) / strata
            for (s in 0 until strata) {
                repeat(2) {
                    candidates += RainSpotCandidate(-maxSpread + (s + random.nextDouble()) * stratumSpan, nextDepth())
                }
            }
        }

        val angGap = max(12.0, maxSpread * 0.52)
        val normAngDenom = max(10.0, maxSpread)
        var best = candidates.first()
        var bestScore = Double.NEGATIVE_INFINITY

        for (cand in candidates) {
            val rad = Math.toRadians(viewYawDeg + cand.offsetDeg)
            val cx = eyeX - sin(rad) * cand.depth
            val cz = eyeZ + cos(rad) * cand.depth
            var score = random.nextDouble() * 0.08

            for ((ax, az) in activeAnchors) {
                val d = hypot(cx - ax, cz - az)
                if (d < 2.6) {
                    score -= 4.8 * (1.0 - d / 2.6)
                }
            }

            if (recentSpots.isNotEmpty()) {
                var minRecentAng = Double.POSITIVE_INFINITY
                var minRecentWorld = Double.POSITIVE_INFINITY
                for (i in recentSpots.indices) {
                    val ageIndex = recentSpots.lastIndex - i
                    val weight = 0.76.pow(ageIndex)
                    val spot = recentSpots[i]
                    val angDist = abs(cand.offsetDeg - spot.relYawDeg)
                    if (angDist < angGap) {
                        score -= weight * 2.8 * (1.0 - angDist / angGap).pow(1.35)
                    }
                    val worldDist = hypot(cx - spot.x, cz - spot.z)
                    if (worldDist < 3.8) {
                        score -= weight * 2.0 * (1.0 - worldDist / 3.8)
                    }
                    if (angDist < minRecentAng) minRecentAng = angDist
                    if (worldDist < minRecentWorld) minRecentWorld = worldDist
                }
                if (minRecentAng.isFinite()) {
                    score += 0.75 * min(minRecentAng / normAngDenom, 1.0)
                }
                if (minRecentWorld.isFinite()) {
                    score += 0.35 * min(minRecentWorld / 4.5, 1.0)
                }
            }
            if (maxSpread >= 35.0 && abs(cand.offsetDeg) >= 35.0) {
                score += 0.42
            }

            if (score > bestScore) {
                bestScore = score
                best = cand
            }
        }
        return best
    }

    private fun isGroundSurface(cell: WallCell): Boolean =
        cell == WallCell.BACKING || cell == WallCell.BLOCKED || cell == WallCell.FOLIAGE || cell == WallCell.WATER

    private fun isRoofBlock(cell: WallCell): Boolean =
        cell == WallCell.BACKING || cell == WallCell.BLOCKED || cell == WallCell.FOLIAGE

    /** Probe ground landing top surface and any overhead ceiling below/above (x, z). */
    fun probeColumnBounds(
        x: Double,
        z: Double,
        eyeY: Double,
        dropHeight: Double,
        query: WallCellQuery,
    ): RainColumnBounds {
        val bx = floor(x).toInt()
        val bz = floor(z).toInt()
        val refY = floor(eyeY).toInt().coerceIn(0, 255)
        var groundY = eyeY - 4.0
        var hasGround = false
        val startedInsideSolid = isGroundSurface(query.cell(bx, refY, bz))
        if (startedInsideSolid) {
            val topLimit = min(255, refY + 64)
            for (by in refY..topLimit) {
                val cell = query.cell(bx, by, bz)
                if (!isGroundSurface(cell) && cell != WallCell.UNLOADED) {
                    groundY = by.toDouble()
                    hasGround = true
                    break
                }
            }
        } else {
            val scanTop = min(255, refY + 1)
            for (by in scanTop downTo 0) {
                val cell = query.cell(bx, by, bz)
                if (cell == WallCell.UNLOADED) continue
                if (isGroundSurface(cell)) {
                    groundY = by + 1.0
                    hasGround = true
                    break
                }
            }
        }
        var ceilingY: Double? = null
        if (!startedInsideSolid || hasGround) {
            val roofStart = max(0, floor(max(eyeY, groundY)).toInt() + 1)
            val roofEnd = min(255, roofStart + ceil(dropHeight).toInt() + 4)
            for (by in roofStart..roofEnd) {
                val cell = query.cell(bx, by, bz)
                if (isRoofBlock(cell)) {
                    ceilingY = by.toDouble()
                    break
                }
            }
        }
        return RainColumnBounds(groundY, hasGround, ceilingY)
    }

    /** Keep slow viewport drift gentle enough that even slow verses stay comfortably readable. */
    fun computeSlowSpeed(lowestEntryY: Double, groundY: Double, expectedHoldSec: Double): Double {
        val clearance = (lowestEntryY - (groundY + 0.45)).coerceAtLeast(0.12)
        val maxDrift = min(0.85, clearance * 0.65)
        return min(0.22, maxDrift / expectedHoldSec.coerceAtLeast(0.5))
    }

    /** Sample vertical position, alpha, and raindrop velocity stretch at time [ageSec]. */
    @JvmOverloads
    fun sampleDrop(
        ageSec: Float,
        releaseAgeSec: Float?,
        spawnY: Double,
        slowEntryY: Double,
        groundY: Double,
        slowSpeed: Double,
        plungeDurationSec: Float = DEFAULT_PLUNGE_DURATION_SEC,
        gravityAccel: Double = DEFAULT_GRAVITY,
        hasGround: Boolean = true,
    ): RainDropSample {
        if (ageSec < 0f) {
            return RainDropSample(spawnY, 0f, 1f, 1f, RainPhase.WAITING, impacted = false)
        }
        val plungeSec = plungeDurationSec.coerceAtLeast(0.05f)
        if (releaseAgeSec != null && ageSec >= releaseAgeSec) {
            val yAtRelease: Double
            val vAtRelease: Double
            if (releaseAgeSec < plungeSec) {
                val rp = (releaseAgeSec / plungeSec).coerceIn(0f, 1f)
                val rInv = 1.0 - rp
                val rEased = 1.0 - rInv * rInv * rInv * rInv
                yAtRelease = spawnY - (spawnY - slowEntryY) * rEased
                val rawV = 4.0 * (spawnY - slowEntryY).coerceAtLeast(0.0) * (rInv * rInv * rInv) / plungeSec
                vAtRelease = rawV.coerceIn(slowSpeed, 24.0)
            } else {
                val driftElapsed = (releaseAgeSec - plungeSec).toDouble()
                yAtRelease = (slowEntryY - slowSpeed * driftElapsed).coerceAtLeast(groundY + 0.35)
                vAtRelease = slowSpeed.coerceAtLeast(0.0)
            }
            val dt = (ageSec - releaseAgeSec).toDouble().coerceAtLeast(0.0)
            val y = yAtRelease - (vAtRelease * dt + 0.5 * gravityAccel * dt * dt)
            if (y <= groundY) {
                return RainDropSample(groundY, 0f, 1f, 1f, RainPhase.IMPACTED, impacted = true)
            }
            val speed = vAtRelease + gravityAccel * dt
            val stretch = (speed / 26.0).coerceIn(0.0, 0.48).toFloat()
            val alpha = if (!hasGround && dt > 1.35) (1f - ((dt - 1.35) / 0.35).toFloat()).coerceIn(0f, 1f) else 1f
            return RainDropSample(y, alpha, 1f - stretch * 0.18f, 1f + stretch, RainPhase.FALLING, impacted = false)
        }

        if (ageSec < plungeSec) {
            val p = (ageSec / plungeSec).coerceIn(0f, 1f)
            val inv = 1.0 - p
            val eased = 1.0 - inv * inv * inv * inv
            val y = spawnY - (spawnY - slowEntryY) * eased
            val alpha = (p / 0.28f).coerceIn(0f, 1f)
            val streak = (inv * inv * 0.55).toFloat()
            return RainDropSample(y, alpha, 1f - streak * 0.20f, 1f + streak, RainPhase.PLUNGING, impacted = false)
        }

        val driftTime = (ageSec - plungeSec).toDouble()
        val y = (slowEntryY - slowSpeed * driftTime).coerceAtLeast(groundY + 0.35)
        return RainDropSample(y, 1f, 1f, 1f, RainPhase.DRIFTING, impacted = false)
    }
}
