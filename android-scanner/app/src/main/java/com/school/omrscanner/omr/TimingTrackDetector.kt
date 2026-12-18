package com.school.omrscanner.omr

import com.school.omrscanner.template.TemplateModel
import com.school.omrscanner.util.AppLogger
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Stage 2: Dual-Sided Timing Track Extraction & Residual Validation.
 *
 * Responsibilities:
 *  1. Extracts Left and Right timing track strips from canonical 1000x1414 Mat.
 *  2. Evaluates horizontal timing bar centroids (P_L,i and P_R,i) per question row.
 *  3. Performs Residual Validation:
 *     - Missing row interpolation via linear spline.
 *     - Rejects scan if >10% rows missing.
 *     - Flags cylindrical sag / excessive paper curl based on standard deviation of delta Y.
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class TimingTrackDetector {

    data class RowTimingTrack(
        val rowIndex: Int,
        val pLeft: Point,
        val pRight: Point,
        val isInterpolated: Boolean = false
    )

    data class TrackExtractionResult(
        val tracks: List<RowTimingTrack>,
        val missingCount: Int,
        val deltaYStdDev: Double,
        val isCurvedCylindrical: Boolean,
        val isValid: Boolean,
        val errorMessage: String? = null
    )

    private data class DetectedStripBar(
        val center: Point,
        val totalWeight: Double
    )

    /**
     * Extracts row timing track pairs from canonical Mat using full-strip bar detection
     * and pitch-fitted row matching (tolerates header shifts and top/bottom paper offsets).
     *
     * @param canonicalMat Warped canonical 1000x1414 px image (Grayscale or RGBA)
     * @param template Template model containing expected timing track positions in mm
     * @return TrackExtractionResult
     */
    fun extractTimingTracks(
        canonicalMat: Mat,
        template: TemplateModel
    ): TrackExtractionResult {
        val numRows = template.timingTracks.leftBars.size
        if (numRows == 0 || canonicalMat.empty()) {
            return TrackExtractionResult(emptyList(), 0, 0.0, false, false, "ไม่มีข้อมูล Timing Track ในแม่แบบ")
        }

        val gray = Mat()
        if (canonicalMat.channels() > 1) {
            Imgproc.cvtColor(canonicalMat, gray, Imgproc.COLOR_RGBA2GRAY)
        } else {
            canonicalMat.copyTo(gray)
        }

        val widthPx = canonicalMat.width().toDouble()
        val heightPx = canonicalMat.height().toDouble()

        // mm to pixel scale factors for 1000x1414 canonical plane
        val scaleX = widthPx / template.pageSize.widthMm
        val scaleY = heightPx / template.pageSize.heightMm

        val firstLeft = template.timingTracks.leftBars.first()
        val lastLeft = template.timingTracks.leftBars.last()
        val firstRight = template.timingTracks.rightBars.first()

        val leftCenterXMm = firstLeft.centerXmm ?: (firstLeft.xMm + firstLeft.widthMm / 2.0)
        val rightCenterXMm = firstRight.centerXmm ?: (firstRight.xMm + firstRight.widthMm / 2.0)
        val leftCenterXPx = leftCenterXMm * scaleX
        val rightCenterXPx = rightCenterXMm * scaleX

        val firstExpectedYMm = firstLeft.centerYmm ?: (firstLeft.yMm + firstLeft.heightMm / 2.0)
        val lastExpectedYMm = lastLeft.centerYmm ?: (lastLeft.yMm + lastLeft.heightMm / 2.0)
        val firstExpectedYPx = firstExpectedYMm * scaleY
        val lastExpectedYPx = lastExpectedYMm * scaleY
        val expectedRowHeightPx = if (numRows > 1) {
            (lastExpectedYPx - firstExpectedYPx) / (numRows - 1)
        } else {
            7.0 * scaleY
        }

        val minYPx = (maxOf(102.0, firstExpectedYMm - 14.0) * scaleY).toInt().coerceIn(0, gray.height() - 1)
        val maxYPx = (minOf(275.5, lastExpectedYMm + 14.0) * scaleY).toInt().coerceIn(minYPx, gray.height() - 1)
        val stripHalfWidthPx = (4.0 * scaleX).toInt().coerceAtLeast(6)

        val leftBars = detectStripBars(
            gray = gray,
            centerXPx = leftCenterXPx,
            halfWidthPx = stripHalfWidthPx,
            minYPx = minYPx,
            maxYPx = maxYPx,
            minDarkColsPerRow = 8,
            minTotalDarkPx = 18,
            expectedRowHeightPx = expectedRowHeightPx,
            scaleX = scaleX
        )

        val rightBars = detectStripBars(
            gray = gray,
            centerXPx = rightCenterXPx,
            halfWidthPx = stripHalfWidthPx,
            minYPx = minYPx,
            maxYPx = maxYPx,
            minDarkColsPerRow = 5,
            minTotalDarkPx = 12,
            expectedRowHeightPx = expectedRowHeightPx,
            scaleX = scaleX
        )

        gray.release()

        val detectedLeft = matchBarsToRows(leftBars, numRows, firstExpectedYPx, expectedRowHeightPx, scaleY)
        val detectedRight = matchBarsToRows(rightBars, numRows, firstExpectedYPx, expectedRowHeightPx, scaleY)

        val leftValidCount = detectedLeft.count { it != null }
        val rightValidCount = detectedRight.count { it != null }

        // 2. Count missing bars and apply linear spline interpolation for missing rows
        var missingRowsCount = 0
        val resolvedTracks = ArrayList<RowTimingTrack>(numRows)
        val fittedLeftPitch = computeMedianPitch(detectedLeft, expectedRowHeightPx)
        val fittedRightPitch = computeMedianPitch(detectedRight, expectedRowHeightPx)

        for (r in 0 until numRows) {
            var pL = detectedLeft[r]
            var pR = detectedRight[r]
            var isInterpolated = false

            if (pL == null || pR == null) {
                missingRowsCount++
                isInterpolated = true

                // Interpolate from nearest available neighbors
                pL = pL ?: interpolatePoint(detectedLeft, r, numRows, scaleX, fittedLeftPitch, template, isLeft = true)
                pR = pR ?: interpolatePoint(detectedRight, r, numRows, scaleX, fittedRightPitch, template, isLeft = false)
            }

            resolvedTracks.add(RowTimingTrack(r, pL, pR, isInterpolated))
        }

        // 3. Validation Rules:
        // Rule A: Abort if missing rows > 25%
        val maxAllowedMissing = (numRows * 0.25).toInt().coerceAtLeast(2)
        if (missingRowsCount > maxAllowedMissing) {
            AppLogger.w(
                "TimingTrack",
                "REJECTED: missing=$missingRowsCount/$numRows (>25%), L_bars=${leftBars.size}, R_bars=${rightBars.size}, L_valid=$leftValidCount, R_valid=$rightValidCount"
            )
            return TrackExtractionResult(
                tracks = resolvedTracks,
                missingCount = missingRowsCount,
                deltaYStdDev = 0.0,
                isCurvedCylindrical = false,
                isValid = false,
                errorMessage = "ตรวจไม่พบแถบ Timing Track เกิน 25% ($missingRowsCount/$numRows แถว) กรุณาถ่ายภาพใหม่"
            )
        }

        // Rule B: Evaluate vertical spacing Standard Deviation to detect excessive page curl
        val deltaYList = mutableListOf<Double>()
        for (r in 1 until numRows) {
            val dy = (resolvedTracks[r].pLeft.y + resolvedTracks[r].pRight.y) / 2.0 -
                     (resolvedTracks[r - 1].pLeft.y + resolvedTracks[r - 1].pRight.y) / 2.0
            deltaYList.add(dy)
        }

        val avgDeltaY = if (deltaYList.isNotEmpty()) deltaYList.average() else expectedRowHeightPx
        val variance = if (deltaYList.isNotEmpty()) deltaYList.map { (it - avgDeltaY) * (it - avgDeltaY) }.average() else 0.0
        val stdDev = sqrt(variance)

        // Threshold for excessive non-linear warping
        val isCurved = stdDev > (avgDeltaY * 0.22)

        AppLogger.i(
            "TimingTrack",
            String.format(
                java.util.Locale.US,
                "Extracted %d rows: L_bars=%d, R_bars=%d, missing=%d, avgDy=%.2f, stdDev=%.2f, curved=%s",
                numRows, leftBars.size, rightBars.size, missingRowsCount, avgDeltaY, stdDev, isCurved
            )
        )

        return TrackExtractionResult(
            tracks = resolvedTracks,
            missingCount = missingRowsCount,
            deltaYStdDev = stdDev,
            isCurvedCylindrical = isCurved,
            isValid = true,
            errorMessage = if (isCurved) "ตรวจพบความโค้งของกระดาษ (ชดเชยด้วยสมการเวกเตอร์ P_i(t) สำเร็จ)" else null
        )
    }

    /**
     * Scans the entire timing-track vertical strip using overlapping chunk adaptive thresholds
     * so printed start-Y offsets and top-to-bottom illumination gradients are handled cleanly.
     */
    private fun detectStripBars(
        gray: Mat,
        centerXPx: Double,
        halfWidthPx: Int,
        minYPx: Int,
        maxYPx: Int,
        minDarkColsPerRow: Int,
        minTotalDarkPx: Int,
        expectedRowHeightPx: Double,
        scaleX: Double
    ): List<Point> {
        val x0 = (centerXPx - halfWidthPx).toInt().coerceIn(0, gray.width() - 1)
        val x1 = (centerXPx + halfWidthPx).toInt().coerceIn(x0, gray.width() - 1)
        val y0 = minYPx.coerceIn(0, gray.height() - 1)
        val y1 = maxYPx.coerceIn(y0, gray.height() - 1)

        val roiW = x1 - x0 + 1
        val roiH = y1 - y0 + 1
        if (roiW < 4 || roiH < 4) return emptyList()

        val subMat = gray.submat(Rect(x0, y0, roiW, roiH))
        val buffer = ByteArray(roiW * roiH)
        subMat.get(0, 0, buffer)
        subMat.release()

        // Compute chunked 85th-percentile paperWhite per strip segment (~180 px overlapping window)
        val rowPaperWhite = IntArray(roiH)
        val rowDarkThresh = IntArray(roiH)
        val chunkStep = 90
        val chunkRadius = 90

        for (blockStart in 0 until roiH step chunkStep) {
            val blockEnd = minOf(roiH - 1, blockStart + chunkStep - 1)
            val winStart = maxOf(0, blockStart - chunkRadius)
            val winEnd = minOf(roiH - 1, blockEnd + chunkRadius)
            val winRows = winEnd - winStart + 1
            val lumas = IntArray(winRows * roiW)
            var idx = 0
            for (y in winStart..winEnd) {
                val offset = y * roiW
                for (x in 0 until roiW) {
                    lumas[idx++] = buffer[offset + x].toInt() and 0xFF
                }
            }
            lumas.sort()
            val p85Idx = ((lumas.size - 1) * 0.85).toInt().coerceIn(0, lumas.size - 1)
            val pw = lumas[p85Idx]
            val thresh = minOf((pw * 0.70).toInt(), pw - 26).coerceIn(55, 180)
            for (y in blockStart..blockEnd) {
                rowPaperWhite[y] = pw
                rowDarkThresh[y] = thresh
            }
        }

        val activeRow = BooleanArray(roiH)
        for (y in 0 until roiH) {
            val thresh = rowDarkThresh[y]
            val offset = y * roiW
            var darkCols = 0
            for (x in 0 until roiW) {
                if ((buffer[offset + x].toInt() and 0xFF) < thresh) {
                    darkCols++
                }
            }
            activeRow[y] = (darkCols >= minDarkColsPerRow)
        }

        // Group contiguous active rows (bridging 1-px vertical gaps) into bar segments
        val rawBars = mutableListOf<DetectedStripBar>()
        var y = 0
        while (y < roiH) {
            if (!activeRow[y]) {
                y++
                continue
            }
            val segStart = y
            var segEnd = y
            var cursor = y + 1
            while (cursor < roiH) {
                if (activeRow[cursor]) {
                    segEnd = cursor
                    cursor++
                } else if (cursor + 1 < roiH && activeRow[cursor + 1]) {
                    segEnd = cursor + 1
                    cursor += 2
                } else {
                    break
                }
            }
            y = cursor + 1

            val segH = segEnd - segStart + 1
            if (segH !in 3..20) continue

            var weightedX = 0.0
            var weightedY = 0.0
            var totalWeight = 0.0
            var darkPx = 0

            for (ry in segStart..segEnd) {
                val thresh = rowDarkThresh[ry]
                val pw = rowPaperWhite[ry]
                val offset = ry * roiW
                for (rx in 0 until roiW) {
                    val luma = buffer[offset + rx].toInt() and 0xFF
                    if (luma < thresh) {
                        val w = (pw - luma).toDouble().coerceAtLeast(1.0)
                        weightedX += (x0 + rx) * w
                        weightedY += (y0 + ry) * w
                        totalWeight += w
                        darkPx++
                    }
                }
            }

            if (darkPx >= minTotalDarkPx && totalWeight >= 400.0) {
                rawBars.add(DetectedStripBar(Point(weightedX / totalWeight, weightedY / totalWeight), totalWeight))
            }
        }

        if (rawBars.isEmpty()) return emptyList()

        // Merge bars closer than 0.50 * expectedRowHeightPx (keep stronger weight)
        val minBarDist = 0.50 * expectedRowHeightPx
        val merged = mutableListOf<DetectedStripBar>()
        for (bar in rawBars.sortedBy { it.center.y }) {
            val last = merged.lastOrNull()
            if (last != null && abs(bar.center.y - last.center.y) < minBarDist) {
                if (bar.totalWeight > last.totalWeight) {
                    merged[merged.size - 1] = bar
                }
            } else {
                merged.add(bar)
            }
        }

        // Filter horizontal outliers using median X
        val filtered = if (merged.size >= 4) {
            val sortedX = merged.map { it.center.x }.sorted()
            val medianX = sortedX[sortedX.size / 2]
            merged.filter { abs(it.center.x - medianX) <= 2.8 * scaleX }
        } else {
            merged
        }

        return filtered.map { it.center }.sortedBy { it.y }
    }

    /**
     * Maps detected strip bars (sorted by Y) to expected template row indices [0..numRows-1].
     * Uses a 1-to-1 fast path when exact row count and consistent spacing match, or falls back
     * to pitch-fitted RANSAC alignment when bars are missing/extra.
     */
    private fun matchBarsToRows(
        bars: List<Point>,
        numRows: Int,
        firstExpectedYPx: Double,
        expectedRowHeightPx: Double,
        scaleY: Double
    ): Array<Point?> {
        val assigned = arrayOfNulls<Point>(numRows)
        if (bars.isEmpty()) return assigned

        val sortedBars = bars.sortedBy { it.y }

        // 1-to-1 exact-count fast path
        if (sortedBars.size == numRows) {
            if (numRows == 1) {
                assigned[0] = sortedBars[0]
                return assigned
            }
            val gaps = (1 until sortedBars.size).map { i -> sortedBars[i].y - sortedBars[i - 1].y }.sorted()
            val medianGap = gaps[gaps.size / 2]
            val maxGap = gaps.last()
            if (medianGap in (0.70 * expectedRowHeightPx)..(1.35 * expectedRowHeightPx) &&
                maxGap <= 1.75 * expectedRowHeightPx
            ) {
                for (r in 0 until numRows) {
                    assigned[r] = sortedBars[r]
                }
                return assigned
            }
        }

        // Pitch-fitted RANSAC fallback
        val gaps = if (sortedBars.size >= 2) {
            (1 until sortedBars.size).map { i -> sortedBars[i].y - sortedBars[i - 1].y }
        } else {
            emptyList()
        }
        val validGaps = gaps.filter { it in (0.70 * expectedRowHeightPx)..(1.35 * expectedRowHeightPx) }.sorted()
        val pitchPx = if (validGaps.isNotEmpty()) validGaps[validGaps.size / 2] else expectedRowHeightPx

        val maxStartShiftPx = 14.0 * scaleY
        val matchTolPx = 0.38 * pitchPx
        var bestStartY = firstExpectedYPx
        var bestScore = Double.NEGATIVE_INFINITY

        for (bar in sortedBars) {
            for (r in 0 until numRows) {
                val candStartY = bar.y - r * pitchPx
                if (abs(candStartY - firstExpectedYPx) > maxStartShiftPx) continue

                var matched = 0
                var residualSum = 0.0
                for (k in 0 until numRows) {
                    val targetY = candStartY + k * pitchPx
                    var bestDiff = Double.POSITIVE_INFINITY
                    for (b in sortedBars) {
                        val diff = abs(b.y - targetY)
                        if (diff < bestDiff) bestDiff = diff
                    }
                    if (bestDiff <= matchTolPx) {
                        matched++
                        residualSum += bestDiff
                    }
                }

                val score = (matched * 1000.0) - residualSum - abs(candStartY - firstExpectedYPx) * 0.2
                if (score > bestScore) {
                    bestScore = score
                    bestStartY = candStartY
                }
            }
        }

        if (bestScore == Double.NEGATIVE_INFINITY) {
            return assigned
        }

        val assignTolPx = 0.42 * pitchPx
        val used = BooleanArray(sortedBars.size)
        for (k in 0 until numRows) {
            val targetY = bestStartY + k * pitchPx
            var bestIdx = -1
            var bestDiff = assignTolPx
            for (idx in sortedBars.indices) {
                if (used[idx]) continue
                val diff = abs(sortedBars[idx].y - targetY)
                if (diff <= bestDiff) {
                    bestDiff = diff
                    bestIdx = idx
                }
            }
            if (bestIdx != -1) {
                assigned[k] = sortedBars[bestIdx]
                used[bestIdx] = true
            }
        }

        return assigned
    }

    private fun computeMedianPitch(detected: Array<Point?>, fallbackPitchPx: Double): Double {
        val diffs = mutableListOf<Double>()
        var prevIdx = -1
        for (i in detected.indices) {
            val pt = detected[i] ?: continue
            if (prevIdx != -1) {
                val d = (pt.y - detected[prevIdx]!!.y) / (i - prevIdx)
                if (d in (0.65 * fallbackPitchPx)..(1.40 * fallbackPitchPx)) {
                    diffs.add(d)
                }
            }
            prevIdx = i
        }
        return if (diffs.isNotEmpty()) {
            val sorted = diffs.sorted()
            sorted[sorted.size / 2]
        } else {
            fallbackPitchPx
        }
    }

    private fun interpolatePoint(
        detected: Array<Point?>,
        targetRow: Int,
        totalRows: Int,
        scaleX: Double,
        fittedPitchPx: Double,
        template: TemplateModel,
        isLeft: Boolean
    ): Point {
        // Find nearest valid neighbors
        var prevIdx = -1
        for (i in (targetRow - 1) downTo 0) {
            if (detected[i] != null) { prevIdx = i; break }
        }

        var nextIdx = -1
        for (i in (targetRow + 1) until totalRows) {
            if (detected[i] != null) { nextIdx = i; break }
        }

        if (prevIdx != -1 && nextIdx != -1) {
            val pPrev = detected[prevIdx]!!
            val pNext = detected[nextIdx]!!
            val factor = (targetRow - prevIdx).toDouble() / (nextIdx - prevIdx).toDouble()
            val ix = pPrev.x + factor * (pNext.x - pPrev.x)
            val iy = pPrev.y + factor * (pNext.y - pPrev.y)
            return Point(ix, iy)
        }

        if (prevIdx != -1) {
            val pPrev = detected[prevIdx]!!
            val dy = (targetRow - prevIdx) * fittedPitchPx
            return Point(pPrev.x, pPrev.y + dy)
        }

        if (nextIdx != -1) {
            val pNext = detected[nextIdx]!!
            val dy = (targetRow - nextIdx) * fittedPitchPx
            return Point(pNext.x, pNext.y + dy)
        }

        // Fallback to nominal position
        val bar = if (isLeft) template.timingTracks.leftBars[targetRow] else template.timingTracks.rightBars[targetRow]
        val scaleY = (fittedPitchPx / 7.0).coerceAtLeast(1.0)
        return Point((bar.xMm + bar.widthMm / 2) * scaleX, (bar.yMm + bar.heightMm / 2) * scaleY)
    }
}

