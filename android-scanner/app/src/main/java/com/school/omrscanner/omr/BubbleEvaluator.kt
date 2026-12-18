package com.school.omrscanner.omr

import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

/**
 * Bubble Fill Evaluation Engine according to Architecture v6 Decision Rules.
 *
 * Uses Continuous Soft-Darkness + Relative Mean Contrast (resistant to 2B pencil
 * specular glare and uneven overhead lighting) combined with Row-Relative Margin rules:
 *
 * Question Evaluation Rules (f1 = max fill, f2 = 2nd max fill, delta = f1 - f2):
 *  0. Guard Zone (0.18 <= f1 < 0.24 && delta >= 0.08)       -> '?' (UNCERTAIN glare guard -> NEEDS_REVIEW)
 *  1. f1 < 0.24 || (f1 < 0.30 && delta < 0.08)                 -> '-' (BLANK / Unanswered)
 *  2. f2 >= 0.42 && delta < 0.20                              -> '*' (MULTIPLE marks)
 *  3. Standard (f1 >= 0.48 && delta >= 0.18),
 *     Erasure override (f1 >= 0.55 && delta >= 0.25), OR
 *     Row-Relative Margin (f1 >= 0.32 && delta >= 0.16 && f1 / max(f2, 0.05) >= 2.2) -> Choice
 *  4. Otherwise                                               -> '?' (UNCERTAIN -> NEEDS_REVIEW)
 *
 * Student ID Rules (5 Digits, 0-9 each):
 *  - Uses inner bubble radius (~7.5 px) plus standard, row-relative, or 10-row column-relative
 *    contrast (resilient against top-edge focus blur under steep tilt).
 *  - Missing or ambiguous columns return null / flag for manual review.
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class BubbleEvaluator {

    companion object {
        const val THRESHOLD_GUARD_MIN_F1 = 0.18
        const val THRESHOLD_GUARD_DELTA = 0.08
        const val THRESHOLD_BLANK = 0.24
        const val THRESHOLD_BLANK_LOW_DELTA_F1 = 0.30
        const val THRESHOLD_BLANK_LOW_DELTA = 0.08
        const val THRESHOLD_MULTIPLE_F2 = 0.42
        const val THRESHOLD_MULTIPLE_DELTA = 0.20
        const val THRESHOLD_VALID_F1 = 0.48
        const val THRESHOLD_DELTA = 0.18
        const val THRESHOLD_ROW_REL_F1 = 0.32
        const val THRESHOLD_ROW_REL_DELTA = 0.16
        const val THRESHOLD_ROW_REL_RATIO = 2.2
        const val DEFAULT_BUBBLE_RADIUS_PX = 14.0
    }

    data class BubbleMetric(
        val center: Point,
        val fillRatio: Double,
        val darkPixelsCount: Int,
        val totalMaskPixels: Int
    )

    data class QuestionEvaluation(
        val questionNumber: Int,
        val recognizedAnswer: String, // "A", "B", "C", "D", "E", "-", "*", "?"
        val fillRatios: List<Double>,
        val f1: Double,
        val f2: Double,
        val delta: Double,
        val isCertain: Boolean
    )

    data class StudentIdEvaluation(
        val studentId: String?,
        val isValid: Boolean,
        val perColumnDigits: List<Int?>,
        val perColumnCertainty: List<Boolean>,
        val rawValues: List<List<Double>>
    )

    /**
     * Calculates the fill ratio of a circular bubble at specified (x, y) coordinates.
     */
    fun evaluateBubbleFill(
        canonicalGrayMat: Mat,
        center: Point,
        radiusPx: Double = DEFAULT_BUBBLE_RADIUS_PX
    ): BubbleMetric {
        val cx = center.x.roundToInt()
        val cy = center.y.roundToInt()
        val r = radiusPx.roundToInt()
        val rSq = radiusPx * radiusPx

        val minX = (cx - r).coerceIn(0, canonicalGrayMat.width() - 1)
        val maxX = (cx + r).coerceIn(0, canonicalGrayMat.width() - 1)
        val minY = (cy - r).coerceIn(0, canonicalGrayMat.height() - 1)
        val maxY = (cy + r).coerceIn(0, canonicalGrayMat.height() - 1)

        val roiW = maxX - minX + 1
        val roiH = maxY - minY + 1
        if (roiW <= 0 || roiH <= 0) {
            return BubbleMetric(center, 0.0, 0, 0)
        }

        // Guard against non-grayscale input Mat (defensive 1-channel conversion)
        val subRaw = canonicalGrayMat.submat(Rect(minX, minY, roiW, roiH))
        val subGray = Mat()
        if (subRaw.channels() == 1) {
            subRaw.copyTo(subGray)
        } else {
            Imgproc.cvtColor(subRaw, subGray, if (subRaw.channels() == 3) Imgproc.COLOR_BGR2GRAY else Imgproc.COLOR_RGBA2GRAY)
        }
        subRaw.release()

        val buffer = ByteArray(roiW * roiH)
        subGray.get(0, 0, buffer)
        subGray.release()

        // Adaptive local paper-white estimation from slightly wider neighborhood (r * 1.8)
        val bgR = (radiusPx * 1.8).roundToInt()
        val bgMinX = (cx - bgR).coerceIn(0, canonicalGrayMat.width() - 1)
        val bgMaxX = (cx + bgR).coerceIn(0, canonicalGrayMat.width() - 1)
        val bgMinY = (cy - bgR).coerceIn(0, canonicalGrayMat.height() - 1)
        val bgMaxY = (cy + bgR).coerceIn(0, canonicalGrayMat.height() - 1)
        val bgW = bgMaxX - bgMinX + 1
        val bgH = bgMaxY - bgMinY + 1
        var paperWhite = 220.0

        if (bgW > 0 && bgH > 0) {
            val bgRaw = canonicalGrayMat.submat(Rect(bgMinX, bgMinY, bgW, bgH))
            val bgGray = Mat()
            if (bgRaw.channels() == 1) {
                bgRaw.copyTo(bgGray)
            } else {
                Imgproc.cvtColor(bgRaw, bgGray, if (bgRaw.channels() == 3) Imgproc.COLOR_BGR2GRAY else Imgproc.COLOR_RGBA2GRAY)
            }
            bgRaw.release()

            val bgBuf = ByteArray(bgW * bgH)
            bgGray.get(0, 0, bgBuf)
            bgGray.release()

            val sortedLumas = IntArray(bgBuf.size) { idx -> bgBuf[idx].toInt() and 0xFF }
            sortedLumas.sort()
            val p85Index = ((sortedLumas.size - 1) * 0.85).roundToInt().coerceIn(0, sortedLumas.size - 1)
            paperWhite = sortedLumas[p85Index].toDouble().coerceAtLeast(60.0)
        }

        val dropStart = maxOf(20.0, paperWhite * 0.11)
        val dropFull = maxOf(76.0, paperWhite * 0.38)
        val rampSpan = (dropFull - dropStart).coerceAtLeast(1.0)

        var totalMask = 0
        var darkCount = 0
        var softSum = 0.0
        var lumaSum = 0.0

        for (y in 0 until roiH) {
            val dy = (minY + y) - cy
            val dySq = dy * dy
            val rowOffset = y * roiW

            for (x in 0 until roiW) {
                val dx = (minX + x) - cx
                if (dx * dx + dySq <= rSq) {
                    totalMask++
                    val luma = (buffer[rowOffset + x].toInt() and 0xFF).toDouble()
                    lumaSum += luma

                    val drop = paperWhite - luma
                    val soft = when {
                        drop <= dropStart -> 0.0
                        drop >= dropFull -> 1.0
                        else -> (drop - dropStart) / rampSpan
                    }
                    softSum += soft
                    if (soft >= 0.5) {
                        darkCount++
                    }
                }
            }
        }

        val fillRatio = if (totalMask > 0) {
            val softScore = softSum / totalMask
            val meanLuma = lumaSum / totalMask
            val relMeanContrast = (((paperWhite - meanLuma) - (paperWhite * 0.08)) / maxOf(paperWhite * 0.34, 25.0))
                .coerceIn(0.0, 1.0)
            (0.65 * softScore + 0.35 * relMeanContrast).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        return BubbleMetric(center, fillRatio, darkCount, totalMask)
    }

    /**
     * Decodes a question row following the 4 Decision Rules.
     */
    fun evaluateQuestion(
        canonicalGrayMat: Mat,
        questionNumber: Int,
        bubbleCenters: List<Point>,
        choiceLabels: List<String> = listOf("A", "B", "C", "D"),
        radiusPx: Double = DEFAULT_BUBBLE_RADIUS_PX
    ): QuestionEvaluation {
        val metrics = bubbleCenters.map { evaluateBubbleFill(canonicalGrayMat, it, radiusPx) }
        val fillRatios = metrics.map { it.fillRatio }

        // Find f1 (max) and f2 (2nd max)
        var maxIdx = -1
        var f1 = -1.0
        var f2 = -1.0

        for (i in fillRatios.indices) {
            val r = fillRatios[i]
            if (r > f1) {
                f2 = f1
                f1 = r
                maxIdx = i
            } else if (r > f2) {
                f2 = r
            }
        }

        val delta = (f1 - f2).coerceAtLeast(0.0)
        val dominanceRatio = f1 / maxOf(f2, 0.05)

        // Decision Rules (Glare Guard Zone + Blank + Multiple + Standard/Erasure/Row-Relative Margin):
        val (ans, isCertain) = when {
            // Rule 0: Heavy-glare Guard Zone — prominent mark just below blank cutoff flags for review
            f1 >= THRESHOLD_GUARD_MIN_F1 && f1 < THRESHOLD_BLANK && delta >= THRESHOLD_GUARD_DELTA ->
                Pair("?", false)

            // Rule 1: Blank / Unanswered
            f1 < THRESHOLD_BLANK || (f1 < THRESHOLD_BLANK_LOW_DELTA_F1 && delta < THRESHOLD_BLANK_LOW_DELTA) ->
                Pair("-", true)

            // Rule 2: Multiple marks
            f2 >= THRESHOLD_MULTIPLE_F2 && delta < THRESHOLD_MULTIPLE_DELTA ->
                Pair("*", false)

            // Rule 3: Valid single mark (Standard OR Erasure override OR Row-Relative Margin under glare)
            (f1 >= THRESHOLD_VALID_F1 && delta >= THRESHOLD_DELTA) ||
                (f1 >= 0.55 && delta >= 0.25) ||
                (f1 >= THRESHOLD_ROW_REL_F1 && delta >= THRESHOLD_ROW_REL_DELTA && dominanceRatio >= THRESHOLD_ROW_REL_RATIO) ->
                Pair(choiceLabels.getOrElse(maxIdx) { "?" }, true)

            // Rule 4: Uncertain / Flag for review
            else -> Pair("?", false)
        }

        return QuestionEvaluation(
            questionNumber = questionNumber,
            recognizedAnswer = ans,
            fillRatios = fillRatios,
            f1 = f1,
            f2 = f2,
            delta = delta,
            isCertain = isCertain
        )
    }

    /**
     * Evaluates a 5-digit Student ID grid requiring exactly 1 valid mark per column.
     */
    fun evaluateStudentIdGrid(
        canonicalGrayMat: Mat,
        columns: List<List<Point>>, // 5 columns, 10 bubbles each
        radiusPx: Double = 7.5
    ): StudentIdEvaluation {
        require(columns.size == 5) { "Student ID matrix must have 5 columns, got ${columns.size}" }

        val detectedDigits = mutableListOf<Int?>()
        val columnCertainty = mutableListOf<Boolean>()
        val allRatios = mutableListOf<List<Double>>()

        for (colIdx in columns.indices) {
            val colCenters = columns[colIdx]
            val metrics = colCenters.map { evaluateBubbleFill(canonicalGrayMat, it, radiusPx) }
            val ratios = metrics.map { it.fillRatio }
            allRatios.add(ratios)

            var bestDigit = -1
            var f1 = -1.0
            var f2 = -1.0

            for (d in 0..9) {
                val r = ratios.getOrElse(d) { 0.0 }
                if (r > f1) {
                    f2 = f1
                    f1 = r
                    bestDigit = d
                } else if (r > f2) {
                    f2 = r
                }
            }

            val delta = (f1 - f2).coerceAtLeast(0.0)
            val dominanceRatio = f1 / maxOf(f2, 0.05)
            val sortedRatios = ratios.sorted()
            val bgMedian = sortedRatios.getOrElse(sortedRatios.size / 2) { 0.0 }
            val bgContrast = (f1 - bgMedian).coerceAtLeast(0.0)

            // Requirement 7: Exactly 1 valid mark per column (standard, row-relative, or 10-row column-relative)
            if ((f1 >= 0.45 && delta >= 0.20) ||
                (f1 >= THRESHOLD_ROW_REL_F1 && delta >= THRESHOLD_ROW_REL_DELTA && dominanceRatio >= THRESHOLD_ROW_REL_RATIO) ||
                (f1 >= 0.25 && delta >= 0.12 && bgContrast >= 0.16 && dominanceRatio >= 1.80)
            ) {
                detectedDigits.add(bestDigit)
                columnCertainty.add(true)
            } else {
                detectedDigits.add(null)
                columnCertainty.add(false)
            }
        }

        val allValid = detectedDigits.all { it != null }
        val idString = if (allValid) detectedDigits.joinToString("") else null

        return StudentIdEvaluation(
            studentId = idString,
            isValid = allValid,
            perColumnDigits = detectedDigits,
            perColumnCertainty = columnCertainty,
            rawValues = allRatios
        )
    }
}

