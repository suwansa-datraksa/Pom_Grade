package com.school.omrscanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.school.omrscanner.data.AnswerKeyManager
import com.school.omrscanner.data.local.AppDatabase
import com.school.omrscanner.data.local.ScanEntity
import com.school.omrscanner.omr.*
import com.school.omrscanner.sync.SyncWorker
import com.school.omrscanner.template.*
import com.school.omrscanner.ui.ScannerOverlayView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Point
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * CameraActivity: Shutter-triggered CameraX OMR scanner with live fiducial alignment preview.
 * Supports:
 *  - Mode 1 (WITH_ID): Evaluates 5-digit Student ID + Answers -> Raw_Scans sheet
 *  - Mode 2 (NO_ID): Skips Student ID requirement, labels sheet sequentially -> NoID_Scans sheet
 *  - Answer Key Mode (ANSWER_KEY): Captures a bubbled answer key sheet and saves to local + Google Sheets Protected_Keys
 * Displays instant grading score immediately after each shutter capture.
 *
 * Pom Grade - จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class CameraActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var scannerOverlay: ScannerOverlayView
    private lateinit var tvScannerExamId: TextView
    private lateinit var tvScanModeBadge: TextView
    private lateinit var tvScannerStatus: TextView
    private lateinit var tvSessionCount: TextView
    private lateinit var tvKeyReadyBadge: TextView
    private lateinit var tvPresetHud: TextView
    private lateinit var tvCaptureLabel: TextView
    private lateinit var cardLastResult: MaterialCardView
    private lateinit var ivResultStatusIcon: ImageView
    private lateinit var tvLastStudentId: TextView
    private lateinit var tvLastScore: TextView
    private lateinit var tvLastAnswersPreview: TextView
    private lateinit var btnEditLastScan: MaterialButton
    private lateinit var btnToggleFlash: ImageButton
    private lateinit var btnClose: ImageButton
    private lateinit var btnCapture: MaterialButton

    private lateinit var cameraExecutor: ExecutorService
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var isFlashOn = false

    private val isProcessing = AtomicBoolean(false)
    private val lastAnalyzeTimestamp = AtomicLong(0L)

    private var sessionScannedCount = 0
    private var currentExamId = "EXAM_001"
    private var deviceId = "DEVICE_ANDROID_01"
    private var scanMode = ScanEntity.MODE_WITH_ID
    private var scanPurpose = PURPOSE_STUDENT
    private var templatePreset = TemplateFactory.PRESET_40_Q
    private var lastScanId: String? = null

    private var activeTemplate: TemplateModel = TemplateFactory.getTemplate(TemplateFactory.PRESET_40_Q, "EXAM_001")

    private var toneGenerator: ToneGenerator? = null
    private var vibrator: Vibrator? = null

    companion object {
        private const val CAMERA_PERMISSION_REQ = 1001
        const val EXTRA_EXAM_ID = "EXAM_ID"
        const val EXTRA_SCAN_MODE = "SCAN_MODE"
        const val EXTRA_SCAN_PURPOSE = "SCAN_PURPOSE"
        const val PURPOSE_STUDENT = "STUDENT"
        const val PURPOSE_ANSWER_KEY = "ANSWER_KEY"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scanner)

        if (!OpenCVLoader.initDebug()) {
            Toast.makeText(this, "OpenCV Initialization Failed", Toast.LENGTH_LONG).show()
        }

        val prefs = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
        currentExamId = intent.getStringExtra(EXTRA_EXAM_ID)
            ?: prefs.getString("current_exam_id", "EXAM_001") ?: "EXAM_001"
        deviceId = prefs.getString("device_id", "DEVICE_ANDROID_01") ?: "DEVICE_ANDROID_01"
        scanMode = intent.getStringExtra(EXTRA_SCAN_MODE)
            ?: prefs.getString("scan_mode", ScanEntity.MODE_WITH_ID) ?: ScanEntity.MODE_WITH_ID
        scanPurpose = intent.getStringExtra(EXTRA_SCAN_PURPOSE) ?: PURPOSE_STUDENT

        activeTemplate = TemplateFactory.getActiveTemplate(this, currentExamId)

        previewView = findViewById(R.id.previewView)
        scannerOverlay = findViewById(R.id.scannerOverlay)
        tvScannerExamId = findViewById(R.id.tvScannerExamId)
        tvScanModeBadge = findViewById(R.id.tvScanModeBadge)
        tvScannerStatus = findViewById(R.id.tvScannerStatus)
        tvSessionCount = findViewById(R.id.tvSessionCount)
        tvKeyReadyBadge = findViewById(R.id.tvKeyReadyBadge)
        tvPresetHud = findViewById(R.id.tvPresetHud)
        tvCaptureLabel = findViewById(R.id.tvCaptureLabel)
        cardLastResult = findViewById(R.id.cardLastResult)
        ivResultStatusIcon = findViewById(R.id.ivResultStatusIcon)
        tvLastStudentId = findViewById(R.id.tvLastStudentId)
        tvLastScore = findViewById(R.id.tvLastScore)
        tvLastAnswersPreview = findViewById(R.id.tvLastAnswersPreview)
        btnEditLastScan = findViewById(R.id.btnEditLastScan)
        btnToggleFlash = findViewById(R.id.btnToggleFlash)
        btnClose = findViewById(R.id.btnClose)
        btnCapture = findViewById(R.id.btnCapture)

        setupHeaderAndModeBadges()

        cameraExecutor = Executors.newSingleThreadExecutor()

        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
            vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } catch (_: Exception) {}

        btnClose.setOnClickListener { finish() }

        btnToggleFlash.setOnClickListener {
            toggleFlash()
        }

        btnCapture.setOnClickListener {
            captureAndProcess()
        }

        btnEditLastScan.setOnClickListener {
            val id = lastScanId
            if (!id.isNullOrEmpty()) {
                val intent = Intent(this, ReviewActivity::class.java).apply {
                    putExtra("SCAN_ID", id)
                }
                startActivity(intent)
            }
        }

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                CAMERA_PERMISSION_REQ
            )
        }
    }

    private fun setupHeaderAndModeBadges() {
        tvScannerExamId.text = "EXAM: $currentExamId"
        tvSessionCount.text = "สแกนรอบนี้: $sessionScannedCount แผ่น"
        val choiceCount = activeTemplate.questions.firstOrNull()?.options?.size ?: 4
        tvPresetHud.text = "${activeTemplate.questions.size} ข้อ ($choiceCount ตัวเลือก)"

        if (scanPurpose == PURPOSE_ANSWER_KEY) {
            tvScanModeBadge.text = "🔑 สแกนใบเฉลย"
            tvScanModeBadge.setBackgroundColor(Color.parseColor("#D97706"))
            tvCaptureLabel.text = getString(R.string.btn_capture_key_shutter)
        } else if (scanMode == ScanEntity.MODE_NO_ID) {
            tvScanModeBadge.text = "⚡ ไม่ใช้รหัส ID"
            tvScanModeBadge.setBackgroundColor(Color.parseColor("#7C3AED"))
            tvCaptureLabel.text = getString(R.string.btn_capture_shutter)
        } else {
            tvScanModeBadge.text = "🆔 สแกนตามรหัส ID"
            tvScanModeBadge.setBackgroundColor(Color.parseColor("#2563EB"))
            tvCaptureLabel.text = getString(R.string.btn_capture_shutter)
        }

        val key = AnswerKeyManager.getAnswerKey(this, currentExamId)
        if (scanPurpose == PURPOSE_ANSWER_KEY) {
            tvKeyReadyBadge.text = "โหมดสร้างเฉลย"
            tvKeyReadyBadge.setTextColor(Color.parseColor("#FCD34D"))
        } else if (key.isNotEmpty()) {
            tvKeyReadyBadge.text = "เฉลย: พร้อม (${key.length} ข้อ)"
            tvKeyReadyBadge.setTextColor(Color.parseColor("#4ADE80"))
        } else {
            tvKeyReadyBadge.text = "เฉลย: ยังไม่มี"
            tvKeyReadyBadge.setTextColor(Color.parseColor("#FBBF24"))
        }
    }

    private fun toggleFlash() {
        camera?.let {
            if (it.cameraInfo.hasFlashUnit()) {
                isFlashOn = !isFlashOn
                it.cameraControl.enableTorch(isFlashOn)
                btnToggleFlash.alpha = if (isFlashOn) 1.0f else 0.6f
            }
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()

            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        previewFiducialCheck(imageProxy)
                    }
                }

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageCapture,
                    imageAnalysis
                )
            } catch (exc: Exception) {
                // Fallback if device only supports 2 concurrent camera use cases (Preview + ImageCapture)
                try {
                    cameraProvider.unbindAll()
                    camera = cameraProvider.bindToLifecycle(
                        this,
                        cameraSelector,
                        preview,
                        imageCapture
                    )
                } catch (exc2: Exception) {
                    Toast.makeText(this, "Camera bind error: ${exc2.message}", Toast.LENGTH_SHORT).show()
                }
            }

        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * Lightweight preview analyzer (~350ms throttle): only highlights alignment frame when 4 corners are visible.
     * Never captures or saves automatically — waits strictly for shutter button tap!
     */
    @SuppressLint("UnsafeOptInUsageError")
    private fun previewFiducialCheck(imageProxy: ImageProxy) {
        if (isProcessing.get()) {
            imageProxy.close()
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastAnalyzeTimestamp.get() < 350L) {
            imageProxy.close()
            return
        }
        lastAnalyzeTimestamp.set(now)

        val bitmap = toUprightBitmap(imageProxy)
        imageProxy.close()

        val mat = Mat()
        Utils.bitmapToMat(bitmap, mat)
        bitmap.recycle()

        val markerDetector = MarkerDetector()
        val detection = markerDetector.processFrame(mat)
        mat.release()
        detection?.warpedCanonical?.release()

        if (!isProcessing.get()) {
            runOnUiThread {
                if (detection != null) {
                    scannerOverlay.setState(ScannerOverlayView.State.FIDUCIALS_FOUND)
                    tvScannerStatus.text = getString(R.string.scanner_fiducials_found)
                } else {
                    scannerOverlay.setState(ScannerOverlayView.State.SEARCHING)
                    tvScannerStatus.text = getString(R.string.scanner_align_hint)
                }
            }
        }
    }

    /**
     * Captures a high-resolution snapshot when teacher taps the Shutter Button and grades immediately.
     */
    private fun captureAndProcess() {
        val capture = imageCapture
        if (capture == null) {
            Toast.makeText(this, "กล้องยังไม่พร้อม กรุณารอสักครู่", Toast.LENGTH_SHORT).show()
            return
        }

        if (!isProcessing.compareAndSet(false, true)) {
            return
        }

        btnCapture.isEnabled = false
        scannerOverlay.setState(ScannerOverlayView.State.PROCESSING)
        tvScannerStatus.text = "กำลังถ่ายภาพและประมวลผล…"

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                @SuppressLint("UnsafeOptInUsageError")
                override fun onCaptureSuccess(imageProxy: ImageProxy) {
                    val bitmap = toUprightBitmap(imageProxy)
                    imageProxy.close()
                    processCapturedBitmap(bitmap)
                }

                override fun onError(exception: ImageCaptureException) {
                    runOnUiThread {
                        releaseCaptureLock("ไม่สามารถถ่ายภาพได้: ${exception.message}")
                        Toast.makeText(
                            this@CameraActivity,
                            "ถ่ายภาพไม่สำเร็จ: ${exception.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    private fun toUprightBitmap(imageProxy: ImageProxy): Bitmap {
        val rawBitmap = imageProxy.toBitmap()
        val rot = imageProxy.imageInfo.rotationDegrees
        if (rot == 0) return rawBitmap

        val matrix = Matrix().apply { postRotate(rot.toFloat()) }
        val rotated = Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
        if (rotated != rawBitmap) {
            rawBitmap.recycle()
        }
        return rotated
    }

    private fun processCapturedBitmap(bitmap: Bitmap) {
        lifecycleScope.launch(Dispatchers.Default) {
            try {
                val mat = Mat()
                Utils.bitmapToMat(bitmap, mat)
                bitmap.recycle()

                val markerDetector = MarkerDetector()
                val detectionResult = markerDetector.processFrame(mat)
                mat.release()

                if (detectionResult == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            this@CameraActivity,
                            "ไม่พบจุดมุมกระดาษครบ 4 มุม กรุณาจัดมุมให้อยู่ในกรอบแล้วกดถ่ายใหม่",
                            Toast.LENGTH_LONG
                        ).show()
                        releaseCaptureLock("ไม่พบจุดมุม 4 จุด — กดถ่ายใหม่")
                    }
                    return@launch
                }

                val warpedMat = detectionResult.warpedCanonical
                val timingDetector = TimingTrackDetector()
                val timingResult = timingDetector.extractTimingTracks(warpedMat, activeTemplate)
                val interpolator = ScanlineInterpolator()
                val evaluator = BubbleEvaluator()

                val scaleX = MarkerDetector.CANONICAL_WIDTH / activeTemplate.pageSize.widthMm
                val scaleY = MarkerDetector.CANONICAL_HEIGHT / activeTemplate.pageSize.heightMm

                // Evaluate Questions
                val questionEvals = mutableListOf<BubbleEvaluator.QuestionEvaluation>()
                for (qTemplate in activeTemplate.questions) {
                    val track = timingResult.tracks.getOrNull(qTemplate.rowIndex)
                    val bubbleCenters = if (track != null) {
                        qTemplate.options.map { opt ->
                            interpolator.interpolate(track, opt.tOffset)
                        }
                    } else {
                        qTemplate.options.map { opt ->
                            Point(opt.xMm * scaleX, opt.yMm * scaleY)
                        }
                    }
                    val qRadiusPx = ((qTemplate.options.firstOrNull()?.radiusMm ?: 2.3) * scaleX * 0.90).coerceIn(7.0, 15.0)
                    val qEval = evaluator.evaluateQuestion(
                        canonicalGrayMat = warpedMat,
                        questionNumber = qTemplate.questionNumber,
                        bubbleCenters = bubbleCenters,
                        choiceLabels = qTemplate.options.map { it.choice },
                        radiusPx = qRadiusPx
                    )
                    questionEvals.add(qEval)
                }

                val encoder = AnswerEncoder()

                // Branch A: Answer Key Scanning Mode
                if (scanPurpose == PURPOSE_ANSWER_KEY) {
                    warpedMat.release()
                    val dummyIdEval = BubbleEvaluator.StudentIdEvaluation("00000", true, emptyList(), emptyList(), emptyList())
                    val encodedKey = encoder.encode(dummyIdEval, questionEvals, timingResult)
                    val scannedKeyRaw = encodedKey.answersString

                    withContext(Dispatchers.Main) {
                        triggerFeedback()
                        scannerOverlay.setState(ScannerOverlayView.State.SUCCESS)
                        showAnswerKeyConfirmDialog(scannedKeyRaw)
                    }
                    return@launch
                }

                // Branch B: Student Answer Sheet Mode (WITH_ID vs NO_ID)
                val db = AppDatabase.getInstance(this@CameraActivity)
                val isNoIdMode = (scanMode == ScanEntity.MODE_NO_ID)

                val studentIdResult = if (isNoIdMode) {
                    val nextSeq = db.scanDao().getNoIdCountForExam(currentExamId) + 1
                    val seqLabel = String.format(Locale.US, "NOID-%03d", nextSeq)
                    BubbleEvaluator.StudentIdEvaluation(
                        studentId = seqLabel,
                        isValid = true,
                        perColumnDigits = emptyList(),
                        perColumnCertainty = emptyList(),
                        rawValues = emptyList()
                    )
                } else {
                    val studentIdCols = activeTemplate.studentIdMatrix.columns.map { col ->
                        col.map { b -> Point(b.xMm * scaleX, b.yMm * scaleY) }
                    }
                    evaluator.evaluateStudentIdGrid(
                        canonicalGrayMat = warpedMat,
                        columns = studentIdCols
                    )
                }

                warpedMat.release()

                val encodedResult = encoder.encode(studentIdResult, questionEvals, timingResult)
                val answersRaw = encodedResult.answersString
                val statusFlag = if (isNoIdMode && encodedResult.statusFlag == "OK") {
                    "NO_ID_OK"
                } else {
                    encodedResult.statusFlag
                }

                val grade = AnswerKeyManager.gradeAnswers(
                    context = this@CameraActivity,
                    examId = currentExamId,
                    answersRaw = answersRaw,
                    fallbackTotalQ = activeTemplate.questions.size
                )

                val scanId = UUID.randomUUID().toString()
                val hasQuestionAmbiguity = answersRaw.contains('?') || answersRaw.contains('*')
                val syncStatus = if (isNoIdMode) {
                    if (hasQuestionAmbiguity) ScanEntity.STATUS_REVIEW_NEEDED else ScanEntity.STATUS_PENDING
                } else {
                    if (statusFlag == "NEEDS_REVIEW" || !studentIdResult.isValid) {
                        ScanEntity.STATUS_REVIEW_NEEDED
                    } else {
                        ScanEntity.STATUS_PENDING
                    }
                }

                val studentCodeFinal = studentIdResult.studentId ?: "00000"
                val scanEntity = ScanEntity(
                    scanId = scanId,
                    scannedAt = System.currentTimeMillis(),
                    deviceId = deviceId,
                    examId = currentExamId,
                    studentCode = studentCodeFinal,
                    score = grade.score,
                    maxScore = grade.maxScore,
                    answers = answersRaw,
                    flag = statusFlag,
                    syncStatus = syncStatus,
                    scanMode = scanMode
                )

                db.scanDao().insertScan(scanEntity)

                if (syncStatus == ScanEntity.STATUS_PENDING) {
                    SyncWorker.enqueueImmediateSync(this@CameraActivity)
                }

                withContext(Dispatchers.Main) {
                    sessionScannedCount++
                    lastScanId = scanId
                    tvSessionCount.text = "สแกนรอบนี้: $sessionScannedCount แผ่น"
                    scannerOverlay.setState(ScannerOverlayView.State.SUCCESS)

                    renderInstantScoreCard(
                        studentCode = studentCodeFinal,
                        isNoIdMode = isNoIdMode,
                        grade = grade,
                        answersRaw = answersRaw,
                        statusFlag = statusFlag,
                        needsReview = (syncStatus == ScanEntity.STATUS_REVIEW_NEEDED)
                    )

                    triggerFeedback()
                    releaseCaptureLock(getString(R.string.scanner_success))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    releaseCaptureLock("เกิดข้อผิดพลาด: ${e.message}")
                }
            }
        }
    }

    private fun renderInstantScoreCard(
        studentCode: String,
        isNoIdMode: Boolean,
        grade: AnswerKeyManager.GradeResult,
        answersRaw: String,
        statusFlag: String,
        needsReview: Boolean
    ) {
        tvLastStudentId.text = if (isNoIdMode) {
            "⚡ ไม่ใช้ ID • แผ่นที่: $studentCode"
        } else {
            "🆔 รหัสนักเรียน: $studentCode"
        }

        if (grade.hasKey) {
            val pct = if (grade.maxScore > 0) (grade.score / grade.maxScore) * 100.0 else 0.0
            val scoreStr = formatScore(grade.score)
            val maxStr = formatScore(grade.maxScore)
            tvLastScore.text = String.format(Locale.US, "คะแนน: %s / %s (%.1f%%)", scoreStr, maxStr, pct)
        } else {
            tvLastScore.text = "บันทึกคำตอบแล้ว (ยังไม่มีเฉลย)"
        }

        val previewAns = if (answersRaw.length > 20) answersRaw.substring(0, 20) + "…" else answersRaw
        tvLastAnswersPreview.text = if (needsReview) {
            "⚠️ พบจุดไม่ชัดเจน ($statusFlag) • กด 'แก้ไข' เพื่อตรวจ"
        } else {
            "คำตอบ: $previewAns"
        }

        if (needsReview) {
            cardLastResult.strokeColor = Color.parseColor("#D97706")
            tvLastScore.setTextColor(Color.parseColor("#D97706"))
            ivResultStatusIcon.setColorFilter(Color.parseColor("#D97706"))
        } else {
            val successColor = ContextCompat.getColor(this, R.color.status_success)
            cardLastResult.strokeColor = successColor
            tvLastScore.setTextColor(successColor)
            ivResultStatusIcon.setColorFilter(successColor)
        }

        cardLastResult.visibility = View.VISIBLE
    }

    private fun showAnswerKeyConfirmDialog(scannedKeyRaw: String) {
        // Trim trailing unassigned blanks if key sheet has fewer answered items than preset, or keep clean A-E
        val cleaned = scannedKeyRaw.trimEnd('-')
        val hasIssues = cleaned.contains('?') || cleaned.contains('*') || cleaned.contains('-') || cleaned.isEmpty()

        val etKeyInput = EditText(this).apply {
            setText(cleaned)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setPadding(40, 24, 40, 24)
        }

        val warningMsg = if (hasIssues) {
            "⚠️ พบข้อที่ว่าง (-) หรือฝนซ้ำ (?/*) กรุณาตรวจสอบ/พิมพ์แก้ไขให้เหลือเฉพาะตัวอักษร A-D ก่อนบันทึก:"
        } else {
            "✓ ตรวจพบเฉลยครบถ้วน (${cleaned.length} ข้อ) สำหรับชุดข้อสอบ $currentExamId (A=ก, B=ข, C=ค, D=ง):"
        }

        AlertDialog.Builder(this)
            .setTitle("ยืนยันเฉลยข้อสอบ ($currentExamId)")
            .setMessage(warningMsg)
            .setView(etKeyInput)
            .setCancelable(false)
            .setPositiveButton("บันทึกเฉลย (ลงเครื่อง + Sheet)") { _, _ ->
                val finalKey = etKeyInput.text.toString().trim().uppercase()
                if (finalKey.isEmpty() || !finalKey.all { it in 'A'..'F' || it.isDigit() }) {
                    Toast.makeText(this, "เฉลยต้องเป็นตัวอักษร A-F เท่านั้น กรุณาแก้ไขหรือถ่ายใหม่", Toast.LENGTH_LONG).show()
                    releaseCaptureLock(getString(R.string.scanner_align_hint))
                    return@setPositiveButton
                }

                AnswerKeyManager.saveAnswerKeyLocally(this, currentExamId, finalKey)
                Toast.makeText(this, "กำลังบันทึกเฉลย ${finalKey.length} ข้อ ขึ้น Google Sheets…", Toast.LENGTH_SHORT).show()

                lifecycleScope.launch {
                    val pushResult = AnswerKeyManager.pushKeyToServer(this@CameraActivity, currentExamId, finalKey)
                    if (pushResult.isSuccess) {
                        Toast.makeText(
                            this@CameraActivity,
                            "✓ บันทึกเฉลย $currentExamId (${finalKey.length} ข้อ) ลงแอปและ Google Sheet เรียบร้อย!",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Toast.makeText(
                            this@CameraActivity,
                            "✓ บันทึกเฉลยลงเครื่องแล้ว (ส่งขึ้น Sheet ไม่สำเร็จ: ${pushResult.exceptionOrNull()?.message})",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    finish()
                }
            }
            .setNegativeButton("ถ่ายใหม่") { dialog, _ ->
                dialog.dismiss()
                releaseCaptureLock(getString(R.string.scanner_align_hint))
            }
            .show()
    }

    private fun releaseCaptureLock(statusText: String) {
        isProcessing.set(false)
        btnCapture.isEnabled = true
        scannerOverlay.setState(ScannerOverlayView.State.SEARCHING)
        tvScannerStatus.text = statusText
    }

    private fun formatScore(value: Double): String {
        return if (value % 1.0 == 0.0) {
            value.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", value)
        }
    }

    private fun triggerFeedback() {
        val prefs = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
        val playSound = prefs.getBoolean("feedback_sound", true)
        val doVibrate = prefs.getBoolean("feedback_vibrate", true)

        try {
            if (playSound) {
                toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            }
            if (doVibrate) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(100)
                }
            }
        } catch (_: Exception) {}
    }

    private fun allPermissionsGranted() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQ) {
            if (allPermissionsGranted()) {
                startCamera()
            } else {
                Toast.makeText(this, "จำเป็นต้องอนุญาตการเข้าถึงกล้องเพื่อสแกน", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        toneGenerator?.release()
    }
}
