package com.school.omrscanner.omr

import com.school.omrscanner.util.AppLogger
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Stage 1: OpenCV-based Marker Detection & Geometric Rectification Engine.
 *
 * Improvements:
 * - Normalizes resolution before contour detection so low-res preview and high-res shutter behave identically.
 * - Filters solid dark square fiducials using rotation-invariant minAreaRect + interior darkness check.
 * - Selects the best 4-marker convex quad without rigid quadrant assumptions (tolerates tilt & off-center framing).
 * - Warps strictly 1-channel Grayscale (CV_8UC1) to exact fiducial center coordinates on A4 [210x297 mm].
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class MarkerDetector {

    companion object {
        const val CANONICAL_WIDTH = 1000.0
        const val CANONICAL_HEIGHT = 1414.0
        private const val MAX_PROCESS_DIM = 1400.0
        private const val AREA_RATIO_THRESHOLD = 1.55 // (14/8)^2 = 3.0625, allow perspective variance

        // True printed fiducial center coordinates on A4 (210x297 mm):
        // TL box (12,12,14,14) -> center (19, 19)
        // TR box (190,12,8,8) -> center (194, 16)
        // BR box (190,277,8,8) -> center (194, 281)
        // BL box (12,277,8,8) -> center (16, 281)
        private const val TL_CENTER_X_MM = 19.0
        private const val TL_CENTER_Y_MM = 19.0
        private const val TR_CENTER_X_MM = 194.0
        private const val TR_CENTER_Y_MM = 16.0
        private const val BR_CENTER_X_MM = 194.0
        private const val BR_CENTER_Y_MM = 281.0
        private const val BL_CENTER_X_MM = 16.0
        private const val BL_CENTER_Y_MM = 281.0
    }

    data class DetectionResult(
        val warpedCanonical: Mat,
        val rotationAngle: Int, // 0, 90, 180, 270
        val detectedCorners: List<Point>, // TL, TR, BR, BL in processed image
        val confidence: Double,
        val normalizedCorners: List<Point> = emptyList(), // TL, TR, BR, BL normalized [0..1]
        val imageWidth: Int = 0,
        val imageHeight: Int = 0
    )

    data class DetectedMarker(
        val center: Point,
        val area: Double,
        val contrast: Double = 0.0
    )

    private data class QuadMatch(
        val orderedCorners: List<DetectedMarker>, // TL, TR, BR, BL
        val score: Double,
        val hasDistinctLargeMarker: Boolean
    )

    /**
     * Executes fiducial detection and perspective rectification pipeline.
     * Always outputs a 1-channel Grayscale Mat (1000 x 1414 px), or null if 4 markers not found.
     */
    fun processFrame(inputMat: Mat, logTrace: Boolean = false): DetectionResult? {
        if (inputMat.empty() || inputMat.width() < 32 || inputMat.height() < 32) {
            return null
        }

        val workMat = Mat()
        val gray = Mat()
        var ownsWorkMat = false

        try {
            val maxDim = max(inputMat.width(), inputMat.height()).toDouble()
            if (maxDim > MAX_PROCESS_DIM) {
                val scale = MAX_PROCESS_DIM / maxDim
                val newW = (inputMat.width() * scale).toInt().coerceAtLeast(32)
                val newH = (inputMat.height() * scale).toInt().coerceAtLeast(32)
                Imgproc.resize(inputMat, workMat, Size(newW.toDouble(), newH.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                ownsWorkMat = true
            } else {
                inputMat.copyTo(workMat)
                ownsWorkMat = true
            }

            when (workMat.channels()) {
                1 -> workMat.copyTo(gray)
                3 -> Imgproc.cvtColor(workMat, gray, Imgproc.COLOR_BGR2GRAY)
                else -> Imgproc.cvtColor(workMat, gray, Imgproc.COLOR_RGBA2GRAY)
            }

            val imgW = gray.width()
            val imgH = gray.height()

            // Pass 1: Resolution-proportional adaptive thresholding
            val candidatesPass1 = extractCandidates(gray, useOtsuFallback = false)
            var bestQuad = selectBestFiducialQuad(candidatesPass1, gray, imgW, imgH)
            var usedOtsu = false

            // Pass 2: Global Otsu fallback for harsh shadows or uneven classroom lighting
            if (bestQuad == null) {
                val candidatesPass2 = extractCandidates(gray, useOtsuFallback = true)
                bestQuad = selectBestFiducialQuad(candidatesPass2, gray, imgW, imgH)
                usedOtsu = (bestQuad != null)
                if (logTrace) {
                    AppLogger.d(
                        "Marker",
                        "Pass1=${candidatesPass1.size} -> null; Pass2(Otsu)=${candidatesPass2.size} -> found=${bestQuad != null} (${imgW}x${imgH})"
                    )
                }
            } else if (logTrace) {
                AppLogger.d("Marker", "Pass1=${candidatesPass1.size} -> found=true (${imgW}x${imgH})")
            }

            if (bestQuad == null) {
                if (logTrace) {
                    AppLogger.w("Marker", "No valid 4-corner quad matched (${imgW}x${imgH})")
                }
                return null
            }

            val orderedMarkers = bestQuad.orderedCorners
            val tl = orderedMarkers[0].center
            val cx = orderedMarkers.map { it.center.x }.average()
            val cy = orderedMarkers.map { it.center.y }.average()

            val rotationAngle = when {
                tl.x <= cx && tl.y <= cy -> 0
                tl.x > cx && tl.y <= cy -> 90
                tl.x > cx && tl.y > cy -> 180
                else -> 270
            }

            val srcPtsMat = MatOfPoint2f(
                orderedMarkers[0].center,
                orderedMarkers[1].center,
                orderedMarkers[2].center,
                orderedMarkers[3].center
            )

            val scaleX = CANONICAL_WIDTH / 210.0
            val scaleY = CANONICAL_HEIGHT / 297.0
            val dstPtsMat = MatOfPoint2f(
                Point(TL_CENTER_X_MM * scaleX, TL_CENTER_Y_MM * scaleY),
                Point(TR_CENTER_X_MM * scaleX, TR_CENTER_Y_MM * scaleY),
                Point(BR_CENTER_X_MM * scaleX, BR_CENTER_Y_MM * scaleY),
                Point(BL_CENTER_X_MM * scaleX, BL_CENTER_Y_MM * scaleY)
            )

            val transformMatrix = Imgproc.getPerspectiveTransform(srcPtsMat, dstPtsMat)
            val warpedResult = Mat(CANONICAL_HEIGHT.toInt(), CANONICAL_WIDTH.toInt(), CvType.CV_8UC1)
            Imgproc.warpPerspective(
                gray,
                warpedResult,
                transformMatrix,
                Size(CANONICAL_WIDTH, CANONICAL_HEIGHT),
                Imgproc.INTER_LINEAR
            )

            srcPtsMat.release()
            dstPtsMat.release()
            transformMatrix.release()

            val normalized = orderedMarkers.map { m ->
                Point((m.center.x / imgW.toDouble()).coerceIn(0.0, 1.0), (m.center.y / imgH.toDouble()).coerceIn(0.0, 1.0))
            }

            val confidence = if (bestQuad.hasDistinctLargeMarker) 0.98 else 0.85
            if (logTrace) {
                val cornersStr = orderedMarkers.joinToString(", ") {
                    "(${it.center.x.toInt()},${it.center.y.toInt()}:${it.area.toInt()})"
                }
                AppLogger.i(
                    "Marker",
                    "Locked 4 corners [otsu=$usedOtsu, rot=$rotationAngle, conf=$confidence]: $cornersStr"
                )
            }

            return DetectionResult(
                warpedCanonical = warpedResult,
                rotationAngle = rotationAngle,
                detectedCorners = orderedMarkers.map { it.center },
                confidence = confidence,
                normalizedCorners = normalized,
                imageWidth = imgW,
                imageHeight = imgH
            )
        } finally {
            gray.release()
            if (ownsWorkMat) {
                workMat.release()
            }
        }
    }

    private fun extractCandidates(gray: Mat, useOtsuFallback: Boolean): List<DetectedMarker> {
        val blurred = Mat()
        val thresh = Mat()
        val hierarchy = Mat()
        val contours = mutableListOf<MatOfPoint>()

        try {
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)

            if (useOtsuFallback) {
                Imgproc.threshold(blurred, thresh, 0.0, 255.0, Imgproc.THRESH_BINARY_INV + Imgproc.THRESH_OTSU)
            } else {
                var blockSize = (gray.width() / 24).coerceIn(21, 55)
                if (blockSize % 2 == 0) blockSize++
                Imgproc.adaptiveThreshold(
                    blurred,
                    thresh,
                    255.0,
                    Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                    Imgproc.THRESH_BINARY_INV,
                    blockSize,
                    8.0
                )
            }

            Imgproc.findContours(thresh, contours, hierarchy, Imgproc.RETR_TREE, Imgproc.CHAIN_APPROX_SIMPLE)

            val rawCandidates = mutableListOf<DetectedMarker>()
            val imgW = gray.width()
            val imgH = gray.height()
            val totalFrameArea = imgW.toDouble() * imgH.toDouble()
            val minArea = totalFrameArea * 0.00012
            val maxArea = totalFrameArea * 0.06

            for (cnt in contours) {
                val cnt2f = MatOfPoint2f(*cnt.toArray())
                val area = Imgproc.contourArea(cnt2f)
                if (area <= minArea || area >= maxArea) {
                    cnt2f.release()
                    cnt.release()
                    continue
                }

                val peri = Imgproc.arcLength(cnt2f, true)
                val approx = MatOfPoint2f()
                Imgproc.approxPolyDP(cnt2f, approx, 0.045 * peri, true)

                val vertexCount = approx.total()
                if (vertexCount in 4L..5L) {
                    val rotRect = Imgproc.minAreaRect(cnt2f)
                    val rw = rotRect.size.width
                    val rh = rotRect.size.height
                    val minSide = min(rw, rh)
                    val maxSide = max(rw, rh)

                    if (minSide >= 6.0 && maxSide / minSide <= 1.60) {
                        val extent = area / (rw * rh)
                        if (extent >= 0.68) {
                            val cx = rotRect.center.x
                            val cy = rotRect.center.y

                            // Verify solid dark core surrounded by bright paper ring on >= 3 sides
                            val contrast = measurePrintedFiducialContrast(gray, cx, cy, minSide)
                            if (contrast != null) {
                                rawCandidates.add(DetectedMarker(Point(cx, cy), area, contrast))
                            }
                        }
                    }
                }

                approx.release()
                cnt2f.release()
                cnt.release()
            }

            // Deduplicate overlapping nested contours by keeping the larger contour
            val dedupRadiusSq = (min(imgW, imgH) * 0.03) * (min(imgW, imgH) * 0.03)
            val deduplicated = mutableListOf<DetectedMarker>()
            for (cand in rawCandidates.sortedByDescending { it.area }) {
                if (deduplicated.none { distanceSq(it.center, cand.center) < dedupRadiusSq }) {
                    deduplicated.add(cand)
                }
            }
            return deduplicated
        } finally {
            blurred.release()
            thresh.release()
            hierarchy.release()
        }
    }

    private fun sampleRegionMean(gray: Mat, x1: Int, y1: Int, x2: Int, y2: Int): Double? {
        val cx1 = x1.coerceIn(0, gray.width() - 1)
        val cy1 = y1.coerceIn(0, gray.height() - 1)
        val cx2 = x2.coerceIn(0, gray.width())
        val cy2 = y2.coerceIn(0, gray.height())
        val w = cx2 - cx1
        val h = cy2 - cy1
        if (w < 2 || h < 2) return null

        val sub = gray.submat(Rect(cx1, cy1, w, h))
        val meanScalar = Core.mean(sub)
        sub.release()
        return meanScalar.`val`[0]
    }

    /**
     * Checks that the candidate has a dark solid center surrounded by bright white paper
     * on at least 3 of 4 outer ring bands (rejecting black laptop bezels/keyboards).
     */
    private fun measurePrintedFiducialContrast(gray: Mat, cx: Double, cy: Double, minSide: Double): Double? {
        val half = (minSide * 0.22).toInt().coerceAtLeast(2)
        val innerMean = sampleRegionMean(
            gray,
            cx.toInt() - half,
            cy.toInt() - half,
            cx.toInt() + half,
            cy.toInt() + half
        ) ?: return null

        if (innerMean >= 130.0) return null

        val span = (minSide * 0.40).toInt().coerceAtLeast(3)
        val innerOff = (minSide * 0.72).toInt().coerceAtLeast(2)
        val outerOff = (minSide * 1.18).toInt().coerceAtLeast(innerOff + 2)
        val cxI = cx.toInt()
        val cyI = cy.toInt()

        val sideMeans = listOfNotNull(
            sampleRegionMean(gray, cxI - span, cyI - outerOff, cxI + span, cyI - innerOff), // Top
            sampleRegionMean(gray, cxI - span, cyI + innerOff, cxI + span, cyI + outerOff), // Bottom
            sampleRegionMean(gray, cxI - outerOff, cyI - span, cxI - innerOff, cyI + span), // Left
            sampleRegionMean(gray, cxI + innerOff, cyI - span, cxI + outerOff, cyI + span)  // Right
        )

        val brightContrasts = sideMeans.filter { it >= 125.0 && (it - innerMean) >= 42.0 }
        if (brightContrasts.size < 3) return null

        return brightContrasts.average() - innerMean
    }

    /**
     * Evaluates combinations of top marker candidates to locate the best A4 corner quadrilateral
     * regardless of tilt, framing offset, or 90/180/270 rotation. Never throws on degenerate geometry.
     */
    private fun selectBestFiducialQuad(
        candidates: List<DetectedMarker>,
        gray: Mat,
        width: Int,
        height: Int
    ): QuadMatch? {
        if (candidates.size < 4) return null

        val pool = candidates.sortedByDescending { it.area }.take(24)
        val totalFrameArea = width.toDouble() * height.toDouble()
        var bestMatch: QuadMatch? = null

        val n = pool.size
        for (i in 0 until n - 3) {
            for (j in i + 1 until n - 2) {
                for (k in j + 1 until n - 1) {
                    for (m in k + 1 until n) {
                        val four = listOf(pool[i], pool[j], pool[k], pool[m])
                        val match = evaluateQuad(four, gray, totalFrameArea) ?: continue
                        if (bestMatch == null || match.score > bestMatch.score) {
                            bestMatch = match
                        }
                    }
                }
            }
        }

        return bestMatch
    }

    private fun evaluateQuad(four: List<DetectedMarker>, gray: Mat, totalFrameArea: Double): QuadMatch? {
        val cx = four.map { it.center.x }.average()
        val cy = four.map { it.center.y }.average()

        // Sort strictly clockwise around centroid in image space (+x right, +y down)
        val cyclic = four.sortedBy { atan2(it.center.y - cy, it.center.x - cx) }

        // Check convexity via cross-product signs of consecutive edges
        var posCross = 0
        var negCross = 0
        for (idx in 0 until 4) {
            val a = cyclic[idx].center
            val b = cyclic[(idx + 1) % 4].center
            val c = cyclic[(idx + 2) % 4].center
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross > 0) posCross++ else if (cross < 0) negCross++
        }
        if (posCross != 4 && negCross != 4) return null

        // Identify the 14x14 mm Top-Left marker as the largest-area corner among the 4
        var largestIdx = 0
        for (idx in 1 until 4) {
            if (cyclic[idx].area > cyclic[largestIdx].area) {
                largestIdx = idx
            }
        }

        val ordered = List(4) { idx -> cyclic[(largestIdx + idx) % 4] }
        val p0 = ordered[0].center // TL
        val p1 = ordered[1].center // TR
        val p2 = ordered[2].center // BR
        val p3 = ordered[3].center // BL

        val topLen = dist(p0, p1)
        val rightLen = dist(p1, p2)
        val botLen = dist(p2, p3)
        val leftLen = dist(p3, p0)

        if (min(min(topLen, botLen), min(leftLen, rightLen)) < 40.0) return null

        val horizRatio = topLen / botLen
        val vertRatio = leftLen / rightLen
        if (horizRatio !in 0.50..2.00 || vertRatio !in 0.50..2.00) return null

        val avgHoriz = (topLen + botLen) / 2.0
        val avgVert = (leftLen + rightLen) / 2.0
        val whRatio = avgHoriz / avgVert
        // Printed fiducial span ratio is ~176.5 / 263.5 = 0.67; allow wide tilt perspective range
        if (whRatio !in 0.38..1.25) return null

        // Shoelace quad area
        val quadArea = 0.5 * abs(
            (p0.x * p1.y - p1.x * p0.y) +
            (p1.x * p2.y - p2.x * p1.y) +
            (p2.x * p3.y - p3.x * p2.y) +
            (p3.x * p0.y - p0.x * p3.y)
        )
        if (quadArea < totalFrameArea * 0.08) return null

        // Perspective-invariant same-edge area ratios: (14/8)^2 = 3.06 at top, 1.00 at bottom
        val tlToTr = ordered[0].area / ordered[1].area.coerceAtLeast(1.0)
        if (tlToTr !in 1.55..5.80) return null

        val blToBr = ordered[3].area / ordered[2].area.coerceAtLeast(1.0)
        if (blToBr !in 0.48..2.10) return null

        val otherAreasSorted = listOf(ordered[1].area, ordered[2].area, ordered[3].area).sorted()
        val medianOther = otherAreasSorted[1].coerceAtLeast(1.0)
        val tlRatio = ordered[0].area / medianOther
        if (tlRatio < 1.50) return null

        // Scale-invariant marker-side-to-edge ratios (rejects bubbles & desk/laptop blobs)
        val tlSideRatio = sqrt(ordered[0].area) / topLen
        val trSideRatio = sqrt(ordered[1].area) / topLen
        val brSideRatio = sqrt(ordered[2].area) / botLen
        val blSideRatio = sqrt(ordered[3].area) / botLen
        if (tlSideRatio !in 0.045..0.135) return null
        if (trSideRatio !in 0.025..0.085) return null
        if (brSideRatio !in 0.025..0.085) return null
        if (blSideRatio !in 0.025..0.085) return null

        // Verify interior of the quad encloses bright white paper rather than dark background
        val samplePts = listOf(
            Point(cx, cy),
            Point(p0.x + 0.35 * (cx - p0.x), p0.y + 0.35 * (cy - p0.y)),
            Point(p1.x + 0.35 * (cx - p1.x), p1.y + 0.35 * (cy - p1.y)),
            Point(p2.x + 0.35 * (cx - p2.x), p2.y + 0.35 * (cy - p2.y)),
            Point(p3.x + 0.35 * (cx - p3.x), p3.y + 0.35 * (cy - p3.y))
        )
        val interiorMeans = samplePts.mapNotNull { pt ->
            sampleRegionMean(gray, pt.x.toInt() - 4, pt.y.toInt() - 4, pt.x.toInt() + 4, pt.y.toInt() + 4)
        }
        if (interiorMeans.isEmpty() || interiorMeans.average() < 120.0) return null

        // Geometric-fidelity scoring (prefers accurate printed fiducial geometry over oversized background quads)
        val hasDistinctLarge = tlRatio >= AREA_RATIO_THRESHOLD
        val tlScore = (1.0 - abs(tlToTr - 3.06) / 3.06).coerceIn(0.2, 1.0)
        val bottomSymScore = (1.0 - abs(blToBr - 1.0) / 1.0).coerceIn(0.2, 1.0)
        val aspectScore = (1.0 - abs(whRatio - 0.67) / 0.67).coerceIn(0.2, 1.0)
        val sizeFactor = sqrt(quadArea / totalFrameArea).coerceIn(0.2, 1.0)
        val contrastFactor = (ordered.map { it.contrast }.average() / 120.0).coerceIn(0.5, 1.5)

        val score = tlScore * bottomSymScore * aspectScore * sizeFactor * contrastFactor
        return QuadMatch(ordered, score, hasDistinctLarge)
    }

    private fun dist(p1: Point, p2: Point): Double {
        return sqrt(distanceSq(p1, p2))
    }

    private fun distanceSq(p1: Point, p2: Point): Double {
        val dx = p1.x - p2.x
        val dy = p1.y - p2.y
        return dx * dx + dy * dy
    }
}
