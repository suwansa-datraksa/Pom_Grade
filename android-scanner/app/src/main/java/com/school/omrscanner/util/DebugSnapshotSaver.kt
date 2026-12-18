package com.school.omrscanner.util

import android.content.Context
import android.graphics.Bitmap
import com.school.omrscanner.omr.BubbleEvaluator
import com.school.omrscanner.omr.MarkerDetector
import com.school.omrscanner.omr.ScanlineInterpolator
import com.school.omrscanner.omr.TimingTrackDetector
import com.school.omrscanner.template.TemplateFactory
import com.school.omrscanner.template.TemplateModel
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Generates annotated OMR debug snapshot PNGs directly from the warped canonical Mat
 * so teachers can visually verify timing tracks, scanlines, and bubble sampling alignment.
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
object DebugSnapshotSaver {

    const val SNAPSHOT_DIR_NAME = "debug_snapshots"
    private const val LATEST_SNAPSHOT_NAME = "latest_debug_snapshot.png"
    private const val MAX_KEEP_SNAPSHOTS = 10

    fun getLatestSnapshotFile(context: Context): File? {
        val dir = File(context.filesDir, SNAPSHOT_DIR_NAME)
        val latest = File(dir, LATEST_SNAPSHOT_NAME)
        return if (latest.exists() && latest.length() > 0L) latest else null
    }

    fun getSnapshotCount(context: Context): Int {
        val dir = File(context.filesDir, SNAPSHOT_DIR_NAME)
        if (!dir.exists()) return 0
        return dir.listFiles { f ->
            f.isFile && f.name.startsWith("snapshot_") && f.name.endsWith(".png")
        }?.size ?: 0
    }

    fun saveOmrSnapshot(
        context: Context,
        warpedGrayMat: Mat,
        template: TemplateModel,
        timingResult: TimingTrackDetector.TrackExtractionResult?,
        questionEvals: List<BubbleEvaluator.QuestionEvaluation>,
        studentIdResult: BubbleEvaluator.StudentIdEvaluation?,
        examId: String,
        sourceLabel: String
    ): File? {
        if (warpedGrayMat.empty()) return null

        val colorMat = Mat()
        var bitmap: Bitmap? = null

        return try {
            when (warpedGrayMat.channels()) {
                1 -> Imgproc.cvtColor(warpedGrayMat, colorMat, Imgproc.COLOR_GRAY2RGB)
                4 -> Imgproc.cvtColor(warpedGrayMat, colorMat, Imgproc.COLOR_RGBA2RGB)
                else -> warpedGrayMat.copyTo(colorMat)
            }

            val scaleX = colorMat.width().toDouble() / template.pageSize.widthMm
            val scaleY = colorMat.height().toDouble() / template.pageSize.heightMm
            val interpolator = ScanlineInterpolator()

            val safeExamId = examId.replace(Regex("[^\\x20-\\x7E]"), "_")
            val headerText = "POM GRADE DEBUG | Exam:$safeExamId | Src:$sourceLabel | Tracks:${timingResult?.tracks?.size ?: 0} (miss:${timingResult?.missingCount ?: -1})"
            Imgproc.putText(
                colorMat,
                headerText,
                Point(20.0, 28.0),
                Imgproc.FONT_HERSHEY_SIMPLEX,
                0.55,
                Scalar(220.0, 38.0, 38.0),
                2
            )

            // Draw Timing Tracks & faint row scanlines
            val cyan = Scalar(6.0, 182.0, 212.0)
            val interpOrange = Scalar(249.0, 115.0, 22.0)
            val scanlineColor = Scalar(186.0, 230.0, 253.0)
            timingResult?.tracks?.forEach { track ->
                val barColor = if (track.isInterpolated) interpOrange else cyan
                Imgproc.line(colorMat, track.pLeft, track.pRight, scanlineColor, 1)
                Imgproc.circle(colorMat, track.pLeft, 7, barColor, 2)
                Imgproc.circle(colorMat, track.pRight, 7, barColor, 2)
            }

            // Draw Student ID bubbles if evaluated
            if (studentIdResult != null && studentIdResult.perColumnDigits.isNotEmpty()) {
                val idRadiusPx = (2.1 * scaleX * 0.90).roundToInt().coerceIn(5, 14)
                val blue = Scalar(37.0, 99.0, 235.0)
                val lightGray = Scalar(148.0, 163.0, 184.0)
                val (adjustedIdCols, _) = TemplateFactory.computeAdjustedStudentIdColumns(
                    template = template,
                    track0 = timingResult?.tracks?.firstOrNull(),
                    scaleX = scaleX,
                    scaleY = scaleY
                )
                adjustedIdCols.forEachIndexed { colIdx, col ->
                    val chosenDigit = studentIdResult.perColumnDigits.getOrNull(colIdx)
                    col.forEachIndexed { digitIdx, center ->
                        val isPicked = (chosenDigit == digitIdx)
                        Imgproc.circle(
                            colorMat,
                            center,
                            idRadiusPx,
                            if (isPicked) blue else lightGray,
                            if (isPicked) 3 else 1
                        )
                    }
                }
            }

            // Draw Question Bubbles & evaluation annotations
            val evalByQ = questionEvals.associateBy { it.questionNumber }
            val green = Scalar(34.0, 197.0, 94.0)
            val red = Scalar(239.0, 68.0, 68.0)
            val gray = Scalar(148.0, 163.0, 184.0)

            for (qTemplate in template.questions) {
                val eval = evalByQ[qTemplate.questionNumber]
                val track = timingResult?.tracks?.getOrNull(qTemplate.rowIndex)
                val centers = if (track != null) {
                    qTemplate.options.map { opt -> interpolator.interpolate(track, opt.tOffset) }
                } else {
                    qTemplate.options.map { opt -> Point(opt.xMm * scaleX, opt.yMm * scaleY) }
                }
                val rPx = ((qTemplate.options.firstOrNull()?.radiusMm ?: 2.3) * scaleX * 0.76)
                    .roundToInt().coerceIn(6, 14)

                val recAns = eval?.recognizedAnswer ?: "-"
                val isUncertain = (recAns == "?" || recAns == "*")

                qTemplate.options.forEachIndexed { optIdx, opt ->
                    val pt = centers.getOrNull(optIdx) ?: return@forEachIndexed
                    val isSelected = (opt.choice == recAns)
                    val color = when {
                        isUncertain -> red
                        isSelected -> green
                        else -> gray
                    }
                    val thickness = if (isSelected || isUncertain) 3 else 1
                    Imgproc.circle(colorMat, pt, rPx, color, thickness)
                }

                val anchorPt = centers.lastOrNull()
                if (anchorPt != null && eval != null) {
                    val pct = (eval.f1 * 100.0).roundToInt()
                    val label = "Q${qTemplate.questionNumber}:$recAns($pct%)"
                    val labelColor = if (isUncertain || recAns == "-") red else green
                    Imgproc.putText(
                        colorMat,
                        label,
                        Point(anchorPt.x + rPx + 4.0, anchorPt.y + 4.0),
                        Imgproc.FONT_HERSHEY_SIMPLEX,
                        0.36,
                        labelColor,
                        1
                    )
                }
            }

            bitmap = Bitmap.createBitmap(colorMat.cols(), colorMat.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(colorMat, bitmap)

            val dir = File(context.filesDir, SNAPSHOT_DIR_NAME)
            if (!dir.exists()) dir.mkdirs()

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val outFile = File(dir, "snapshot_$ts.png")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }

            val latestFile = File(dir, LATEST_SNAPSHOT_NAME)
            outFile.copyTo(latestFile, overwrite = true)

            pruneOldSnapshots(dir)
            AppLogger.i("DebugSnapshot", "Saved debug snapshot: ${outFile.name} (${outFile.length() / 1024} KB)")
            outFile
        } catch (t: Throwable) {
            AppLogger.e("DebugSnapshot", "Failed to save debug snapshot", t)
            null
        } finally {
            colorMat.release()
            bitmap?.recycle()
        }
    }

    private fun pruneOldSnapshots(dir: File) {
        val files = dir.listFiles { f ->
            f.isFile && f.name.startsWith("snapshot_") && f.name.endsWith(".png")
        }?.sortedByDescending { it.lastModified() } ?: return

        if (files.size > MAX_KEEP_SNAPSHOTS) {
            files.drop(MAX_KEEP_SNAPSHOTS).forEach { it.delete() }
        }
    }
}
