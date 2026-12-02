package dangomusicce.lyrics

import java.lang.Character.UnicodeScript
import kotlin.math.ceil
import kotlin.math.floor

// The end of each interlude is exclusive, including an outro with unknown song duration.
enum class WallInterludeReason { TIMED_GAP, EXPLICIT_BLANK, PLAIN_GAP, OUTRO }

sealed class WallSongState {
    data class Line(val index: Int) : WallSongState()
    object Blank : WallSongState()
    data class Interlude(val startMs: Long, val endExclusiveMs: Long, val reason: WallInterludeReason) : WallSongState()
}

class WallInterludeDetector(val lines: List<LyricLine>, val durationMs: Long) {
    private val revealDurationsMs = LongArray(lines.size)
    private val popRevealDurationsMs = LongArray(lines.size)
    private val interludes: List<WallSongState.Interlude>

    init {
        val units = IntArray(lines.size) { index -> estimateUnits(lines[index].text) }
        val adjacentIntervals = lines.zipWithNext { line, next ->
            if (line.text.isNotBlank() && next.text.isNotBlank()) elapsedMs(line.timeMs, next.timeMs) else 0L
        }
        val intervals = adjacentIntervals.filter { it > 0L }
        val typicalIntervalMs = if (intervals.size >= 5) {
            median(intervals.map(Long::toDouble)).toLong().coerceIn(1_000L, 18_000L)
        } else null
        val medianMsPerUnit = typicalIntervalMs?.let { typical ->
            val samples = adjacentIntervals.mapIndexedNotNull { index, interval ->
                if (lines[index].words.isNullOrEmpty() && interval.toDouble() in (0.5 * typical)..(1.5 * typical)) {
                    interval / units[index].toDouble()
                } else null
            }
            if (samples.size >= 3) median(samples).coerceIn(100.0, 1_200.0) else null
        }

        val windowsByEnd = mutableMapOf<Long, WallSongState.Interlude>()
        fun addWindow(startMs: Long, endMs: Long, reason: WallInterludeReason) {
            if (startMs >= endMs) return
            val existing = windowsByEnd[endMs]
            if (existing == null || startMs < existing.startMs) {
                windowsByEnd[endMs] = WallSongState.Interlude(startMs, endMs, reason)
            }
        }

        val outroEndMs = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        var nextNonblankIndex = -1
        for (index in lines.indices.reversed()) {
            val line = lines[index]
            val nextNonblankMs = lines.getOrNull(nextNonblankIndex)?.timeMs
            val timed = !line.words.isNullOrEmpty()
            val calibrated = typicalIntervalMs != null && medianMsPerUnit != null
            val revealMs = when {
                timed -> elapsedMs(line.timeMs, line.ktvEndMs(nextNonblankMs ?: Long.MAX_VALUE))
                typicalIntervalMs != null && medianMsPerUnit != null -> {
                    val estimate = ceil(maxOf(0.9 * typicalIntervalMs, 1.35 * medianMsPerUnit * units[index])).toLong()
                    val limit = nextNonblankMs?.let { elapsedMs(line.timeMs, it).coerceAtLeast(1L) }
                    if (limit != null) estimate.coerceAtMost(limit) else estimate
                }
                else -> (240L * units[index]).coerceIn(1_000L, 6_500L)
            }
            revealDurationsMs[index] = revealMs

            if (line.text.isBlank()) {
                if (index == 0 || lines[index - 1].text.isNotBlank()) {
                    val endMs = nextNonblankMs ?: outroEndMs
                    val reason = if (nextNonblankMs == null) WallInterludeReason.OUTRO else WallInterludeReason.EXPLICIT_BLANK
                    if ((nextNonblankMs == null && durationMs <= 0L) || elapsedMs(line.timeMs, endMs) >= 2_500L) {
                        addWindow(line.timeMs, endMs, reason)
                    }
                }
                continue
            }

            var triggeredPlainGap = false
            when {
                nextNonblankMs == null -> {
                    val sungEndMs = when {
                        timed -> line.ktvEndMs(Long.MAX_VALUE)
                        calibrated -> addMs(line.timeMs, revealMs)
                        else -> addMs(line.timeMs, maxOf(8_000L, 2L * revealMs))
                    }
                    if (durationMs <= 0L || elapsedMs(sungEndMs, durationMs) >= 4_000L) {
                        addWindow(addMs(sungEndMs, if (timed) 700L else 1_200L), outroEndMs, WallInterludeReason.OUTRO)
                    }
                }
                timed -> {
                    val sungEndMs = line.ktvEndMs(nextNonblankMs)
                    if (elapsedMs(sungEndMs, nextNonblankMs) >= 4_000L) {
                        addWindow(addMs(sungEndMs, 700L), nextNonblankMs, WallInterludeReason.TIMED_GAP)
                    }
                }
                calibrated && typicalIntervalMs != null && nextNonblankIndex == index + 1 -> {
                    val gapThresholdMs = maxOf(13_500L, ceil(3.0 * typicalIntervalMs).toLong())
                    val estimatedEndMs = addMs(line.timeMs, revealMs)
                    if (adjacentIntervals[index] >= gapThresholdMs && elapsedMs(estimatedEndMs, nextNonblankMs) >= 8_000L) {
                        addWindow(addMs(estimatedEndMs, 1_200L), nextNonblankMs, WallInterludeReason.PLAIN_GAP)
                        triggeredPlainGap = true
                    }
                }
            }
            if (timed) {
                popRevealDurationsMs[index] = revealMs
            } else {
                val nextEntry = lines.getOrNull(index + 1)
                val slotMs = when {
                    nextEntry != null && nextEntry.text.isBlank() -> elapsedMs(line.timeMs, nextEntry.timeMs)
                    triggeredPlainGap -> revealMs
                    nextNonblankMs != null -> elapsedMs(line.timeMs, nextNonblankMs)
                    else -> {
                        val fallbackHold = if (calibrated) revealMs else maxOf(8_000L, 2L * revealMs)
                        if (durationMs > line.timeMs) minOf(elapsedMs(line.timeMs, durationMs), fallbackHold)
                        else fallbackHold
                    }
                }
                val rawTail = (0.23 * slotMs).toLong().coerceIn(450L, 1_500L)
                val tailMargin = minOf(rawTail, slotMs / 3L)
                popRevealDurationsMs[index] = (slotMs - tailMargin).coerceAtLeast(minOf(slotMs, 300L))
            }
            nextNonblankIndex = index
        }
        interludes = windowsByEnd.values.sortedBy { it.endExclusiveMs }
    }

    fun resolve(songMs: Long): WallSongState {
        val index = upperBound(lines.size) { lines[it].timeMs <= songMs } - 1
        val line = lines.getOrNull(index)
        if (line != null && line.timeMs == songMs && line.text.isNotBlank()) return WallSongState.Line(index)

        val windowIndex = upperBound(interludes.size) { interludes[it].endExclusiveMs <= songMs }
        val window = interludes.getOrNull(windowIndex)
        if (window != null && songMs >= window.startMs) return window

        return if (line == null || line.text.isBlank()) WallSongState.Blank else WallSongState.Line(index)
    }

    fun estimatedSungDurationMs(index: Int): Long = revealDurationsMs[index]

    fun popRevealDurationMs(index: Int): Long = popRevealDurationsMs[index]

    private inline fun upperBound(size: Int, atOrBefore: (Int) -> Boolean): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = low + (high - low) / 2
            if (atOrBefore(mid)) low = mid + 1 else high = mid
        }
        return low
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2.0 else sorted[middle]
    }

    private fun estimateUnits(text: String): Int {
        var units = 0
        var tokenLength = 0
        var offset = 0
        while (offset < text.length) {
            val codePoint = text.codePointAt(offset)
            offset += Character.charCount(codePoint)
            when {
                isLatinLetterOrDigit(codePoint) -> tokenLength++
                tokenLength > 0 && isCombiningMark(codePoint) -> Unit
                tokenLength > 0 && isTokenJoiner(codePoint) && offset < text.length &&
                    isLatinLetterOrDigit(text.codePointAt(offset)) -> Unit
                else -> {
                    units += ceil(tokenLength / 3.0).toInt()
                    tokenLength = 0
                    if (isCjk(codePoint)) units++
                }
            }
        }
        return (units + ceil(tokenLength / 3.0).toInt()).coerceAtLeast(1)
    }

    private fun isLatinLetterOrDigit(codePoint: Int): Boolean = Character.isDigit(codePoint) ||
        (Character.isLetter(codePoint) && UnicodeScript.of(codePoint) == UnicodeScript.LATIN)
}

data class WallPopSample(val visible: Boolean, val alpha: Float, val scale: Float, val offsetY: Float)

object WallWordPopSchedule {
    @JvmStatic
    fun build(line: LyricLine, estimatedSungDurationMs: Long): LongArray {
        val nonWhitespaceText = line.text.filterNot(Char::isWhitespace)
        if (nonWhitespaceText.isEmpty()) return LongArray(0)
        val charUnits = mapRevealUnits(line.text, nonWhitespaceText.length)
        val unitCount = charUnits.last() + 1

        val words = line.words.orEmpty()
        val unitTimes = if (words.isNotEmpty()) alignedUnitTimes(line, words, nonWhitespaceText, charUnits, unitCount) else null
        val starts = unitTimes ?: run {
            val timedDuration = if (words.isEmpty()) 0L else elapsedMs(line.timeMs, line.ktvEndMs(Long.MAX_VALUE))
            val duration = (timedDuration.takeIf { it > 0L } ?: estimatedSungDurationMs).coerceAtLeast(300L)
            if (unitCount <= 1) {
                longArrayOf(0L)
            } else {
                val startSpan = (duration - 160L).coerceAtLeast(minOf(duration, 200L))
                val bonuses = computeBoundaryBonuses(line.text, unitCount)
                val cumWeights = DoubleArray(unitCount)
                for (i in 0 until unitCount - 1) cumWeights[i + 1] = cumWeights[i] + 1.0 + bonuses[i]
                val totalWeight = cumWeights[unitCount - 1]
                LongArray(unitCount) { i ->
                    if (totalWeight <= 0.0) 0L else floor(startSpan * (cumWeights[i] / totalWeight)).toLong()
                }
            }
        }
        for (index in 1 until starts.size) starts[index] = maxOf(starts[index], starts[index - 1])
        return LongArray(charUnits.size) { starts[charUnits[it]] }
    }

    private fun computeBoundaryBonuses(text: String, unitCount: Int): DoubleArray {
        val bonuses = DoubleArray((unitCount - 1).coerceAtLeast(0))
        if (bonuses.isEmpty()) return bonuses
        var unitIndex = -1
        var inToken = false
        var lastCommittedUnit = -1
        var lastUnitIsCjk = false
        var pendingBonus = 0.0
        var sawAsciiSpace = false
        var offset = 0
        while (offset < text.length) {
            val codePoint = text.codePointAt(offset)
            val codeUnits = Character.charCount(codePoint)
            val whitespace = text[offset].isWhitespace()
            offset += codeUnits
            when {
                whitespace -> {
                    inToken = false
                    if (lastCommittedUnit >= 0) {
                        if (codePoint == 0x3000) pendingBonus = maxOf(pendingBonus, 0.60)
                        else {
                            sawAsciiSpace = true
                            pendingBonus = maxOf(pendingBonus, 0.15)
                        }
                    }
                }
                isCjk(codePoint) -> {
                    val unit = ++unitIndex
                    inToken = false
                    if (lastCommittedUnit in 0 until unit && unit - 1 < bonuses.size) {
                        val spaceBonus = if (sawAsciiSpace) 0.45 else 0.0
                        bonuses[unit - 1] = maxOf(pendingBonus, spaceBonus)
                    }
                    lastCommittedUnit = unit
                    lastUnitIsCjk = true
                    pendingBonus = 0.0
                    sawAsciiSpace = false
                }
                Character.isLetterOrDigit(codePoint) -> {
                    if (!inToken) {
                        val unit = ++unitIndex
                        inToken = true
                        if (lastCommittedUnit in 0 until unit && unit - 1 < bonuses.size) {
                            val spaceBonus = if (sawAsciiSpace && lastUnitIsCjk) 0.45 else 0.0
                            bonuses[unit - 1] = maxOf(pendingBonus, spaceBonus)
                        }
                        lastCommittedUnit = unit
                        lastUnitIsCjk = false
                        pendingBonus = 0.0
                        sawAsciiSpace = false
                    }
                }
                inToken && isCombiningMark(codePoint) -> Unit
                inToken && isTokenJoiner(codePoint) && offset < text.length &&
                    isRevealTokenChar(text.codePointAt(offset)) -> Unit
                else -> {
                    inToken = false
                    if (lastCommittedUnit >= 0 && isPausePunctuation(codePoint)) {
                        pendingBonus = maxOf(pendingBonus, 0.35)
                    }
                }
            }
        }
        return bonuses
    }

    private fun isPausePunctuation(codePoint: Int): Boolean =
        codePoint == ','.code || codePoint == '，'.code || codePoint == '、'.code ||
            codePoint == ';'.code || codePoint == '；'.code

    private fun mapRevealUnits(text: String, charCount: Int): IntArray {
        val charUnits = IntArray(charCount)
        var unitIndex = -1
        var inToken = false
        var charIndex = 0
        var offset = 0
        while (offset < text.length) {
            val codePoint = text.codePointAt(offset)
            val codeUnits = Character.charCount(codePoint)
            val whitespace = text[offset].isWhitespace()
            offset += codeUnits
            when {
                whitespace -> inToken = false
                isCjk(codePoint) -> {
                    unitIndex++
                    inToken = false
                }
                Character.isLetterOrDigit(codePoint) -> {
                    if (!inToken) unitIndex++
                    inToken = true
                }
                inToken && isCombiningMark(codePoint) -> Unit
                inToken && isTokenJoiner(codePoint) && offset < text.length &&
                    isRevealTokenChar(text.codePointAt(offset)) -> Unit
                else -> inToken = false
            }
            if (!whitespace) repeat(codeUnits) { charUnits[charIndex++] = unitIndex.coerceAtLeast(0) }
        }
        return charUnits
    }

    private fun isRevealTokenChar(codePoint: Int): Boolean = Character.isLetterOrDigit(codePoint) && !isCjk(codePoint)

    private fun alignedUnitTimes(
        line: LyricLine, words: List<LyricWord>, nonWhitespaceText: String, charUnits: IntArray, unitCount: Int,
    ): LongArray? {
        val starts = LongArray(unitCount) { Long.MAX_VALUE }
        var charOffset = 0
        for (word in words) {
            val wordText = word.text.filterNot(Char::isWhitespace)
            if (wordText.isEmpty()) continue
            if (!nonWhitespaceText.startsWith(wordText, charOffset)) return null

            val firstUnit = charUnits[charOffset]
            charOffset += wordText.length
            val lastUnit = charUnits[charOffset - 1]
            val wordStart = elapsedMs(line.timeMs, word.startMs)
            val wordDuration = word.durMs.coerceAtLeast(1L)
            val unitsInWord = lastUnit - firstUnit + 1
            for (unit in firstUnit..lastUnit) {
                val start = addMs(wordStart, distributedStartMs(unit - firstUnit, wordDuration, unitsInWord))
                starts[unit] = minOf(starts[unit], start)
            }
        }
        return starts.takeIf { charOffset == nonWhitespaceText.length }
    }

    // Split the quotient and remainder to keep the floor exact without multiplying the full duration.
    private fun distributedStartMs(index: Int, durationMs: Long, count: Int): Long =
        durationMs / count * index + durationMs % count * index / count

    @JvmStatic
    fun computePop(ageMs: Float): WallPopSample {
        if (ageMs < 0f) return WallPopSample(false, 0f, 1f, 0f)
        val t = (ageMs / 160f).coerceIn(0f, 1f)
        val a = (ageMs / 60f).coerceIn(0f, 1f)
        val alpha = a * a * (3f - 2f * a)
        val inv = 1f - t
        return WallPopSample(true, alpha, 1f + 0.32f * inv * inv, -0.35f * inv * inv)
    }

    @JvmStatic
    fun retiredGlyphAgeMs(charAtMs: Long, retiredSongOffsetMs: Long, sinceRetireMs: Float, maxCharAtMs: Long): Float {
        if (retiredSongOffsetMs >= charAtMs) {
            return (retiredSongOffsetMs - charAtMs).toFloat() + sinceRetireMs.coerceAtLeast(0f)
        }
        val maxRem = (maxCharAtMs - retiredSongOffsetMs).coerceAtLeast(1L)
        val rem = (charAtMs - retiredSongOffsetMs).coerceAtLeast(0L)
        val delay = if (maxCharAtMs > retiredSongOffsetMs) 80f * rem / maxRem else 0f
        return sinceRetireMs - delay
    }
}

private fun isCjk(codePoint: Int): Boolean = when (UnicodeScript.of(codePoint)) {
    UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL -> true
    else -> false
}

private fun isCombiningMark(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
    Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
    else -> false
}

private fun isTokenJoiner(codePoint: Int): Boolean = codePoint == '\''.code || codePoint == '’'.code || codePoint == '-'.code

private fun elapsedMs(startMs: Long, endMs: Long): Long {
    if (endMs <= startMs) return 0L
    val elapsed = endMs - startMs
    return if (elapsed < 0L) Long.MAX_VALUE else elapsed
}

private fun addMs(startMs: Long, durationMs: Long): Long =
    if (startMs > Long.MAX_VALUE - durationMs) Long.MAX_VALUE else startMs + durationMs
