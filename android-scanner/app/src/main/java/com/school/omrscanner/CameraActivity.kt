package com.school.omrscanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.AudioManager
import android.media.ExifInterface
import android.media.ToneGenerator
import android.net.Uri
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
import androidx.activity.result.contract.ActivityResultContracts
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
import com.school.omrscanner.util.AppLogger
import com.school.omrscanner.util.DebugSnapshotSaver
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
import kotlin.math.max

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
    private lateinit var btnPickGallery: MaterialButton

    private lateinit var cameraExecutor: ExecutorService
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var isFlashOn = false

    private val isProcessing = AtomicBoolean(false)
    private val lastAnalyzeTimestamp = AtomicLong(0L)
    @Volatile
    private var statusHoldUntilMs = 0L
    @Volatile
    private var lastPreviewErrLogMs = 0L
    private var isShowingErrorCard = false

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

    private val importImageLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importAndProcessImageUri(uri)
        }
    }

    companion object {
        private const val CAMERA_PERMISSION_REQ = 1001
        const val EXTRA_EXAM_ID = "EXAM_ID"
        const val EXTRA_SCAN_MODE = "SCAN_MODE"
        const val EXTRA_SCAN_PURPOSE = "SCAN_PURPOSE"
        const val EXTRA_IMPORT_IMAGE_URI = "IMPORT_IMAGE_URI"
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
        btnPickGallery = findViewById(R.id.btnPickGallery)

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

        btnPickGallery.setOnClickListener {
            importImageLauncher.launch(arrayOf("image/*"))
        }

        btnEditLastScan.setOnClickListener {
            if (isShowingErrorCard) {
                cardLastResult.visibility = View.GONE
                isShowingErrorCard = false
                return@setOnClickListener
            }
            val id = lastScanId
            if (!id.isNullOrEmpty()) {
                val intent = Intent(this, ReviewActivity::class.java).apply {
                    putExtra("SCAN_ID", id)
                }
                startActivity(intent)
            }
        }

        val importUriStr = intent.getStringExtra(EXTRA_IMPORT_IMAGE_URI)
        if (allPermissionsGranted()) {
            startCamera()
        } else if (importUriStr.isNullOrBlank()) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                CAMERA_PERMISSION_REQ
            )
        }

        if (!importUriStr.isNullOrBlank()) {
            importAndProcessImageUri(Uri.parse(importUriStr))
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
        try {
            if (isProcessing.get()) {
                return
            }

            val now = System.currentTimeMillis()
            if (now - lastAnalyzeTimestamp.get() < 350L) {
                return
            }
            lastAnalyzeTimestamp.set(now)

            val bitmap = toUprightBitmap(imageProxy, maxDim = 960)
            val mat = Mat()
            Utils.bitmapToMat(bitmap, mat)
            bitmap.recycle()

            val markerDetector = MarkerDetector()
            val detection = markerDetector.processFrame(mat)
            mat.release()

            val cornersCopy = detection?.normalizedCorners
            val detW = detection?.imageWidth ?: 0
            val detH = detection?.imageHeight ?: 0
            detection?.warpedCanonical?.release()

            if (!isProcessing.get()) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val holdActive = System.currentTimeMillis() < statusHoldUntilMs
                    if (detection != null) {
                        scannerOverlay.setDetectedQuad(cornersCopy, detW, detH)
                        scannerOverlay.setState(ScannerOverlayView.State.FIDUCIALS_FOUND)
                        if (!holdActive) {
                            tvScannerStatus.text = getString(R.string.scanner_fiducials_found)
                        }
                    } else {
                        scannerOverlay.setDetectedQuad(null)
                        scannerOverlay.setState(ScannerOverlayView.State.SEARCHING)
                        if (!holdActive) {
                            tvScannerStatus.text = getString(R.string.scanner_align_hint)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            // Log transient preview anomalies at most once every 5 seconds
            val errNow = System.currentTimeMillis()
            if (errNow - lastPreviewErrLogMs > 5000L) {
                lastPreviewErrLogMs = errNow
                AppLogger.w("Preview", "previewFiducialCheck anomaly: ${t.message}", t)
            }
        } finally {
            try {
                imageProxy.close()
            } catch (_: Throwable) {}
        }
    }

    /**
     * Captures a snapshot when teacher taps the Shutter Button and grades immediately.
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

        if (isShowingErrorCard) {
            cardLastResult.visibility = View.GONE
            isShowingErrorCard = false
        }
        statusHoldUntilMs = 0L

        btnCapture.isEnabled = false
        scannerOverlay.setState(ScannerOverlayView.State.PROCESSING)
        tvScannerStatus.text = "กำลังถ่ายภาพและประมวลผล…"

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                @SuppressLint("UnsafeOptInUsageError")
                override fun onCaptureSuccess(imageProxy: ImageProxy) {
                    var bitmap: Bitmap? = null
                    try {
                        bitmap = toUprightBitmap(imageProxy, maxDim = 1600)
                    } catch (t: Throwable) {
                        runOnUiThread {
                            showPersistentErrorCard(
                                "⚠️ อ่านภาพจากกล้องไม่สำเร็จ",
                                t.message ?: "กรุณากดปุ่มถ่ายใหม่อีกครั้ง"
                            )
                            releaseCaptureLock("ถ่ายภาพไม่สำเร็จ — กดถ่ายใหม่")
                        }
                    } finally {
                        try {
                            imageProxy.close()
                        } catch (_: Throwable) {}
                    }

                    if (bitmap != null) {
                        processCapturedBitmap(bitmap, sourceLabel = "CAMERA")
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    AppLogger.e("Camera", "ImageCapture onError", exception)
                    runOnUiThread {
                        showPersistentErrorCard(
                            "⚠️ ถ่ายภาพไม่สำเร็จ",
                            exception.message ?: "กล้องขัดข้อง กรุณากดถ่ายใหม่"
                        )
                        releaseCaptureLock("ไม่สามารถถ่ายภาพได้ — กดถ่ายใหม่")
                    }
                }
            }
        )
    }

    private fun importAndProcessImageUri(uri: Uri) {
        if (!isProcessing.compareAndSet(false, true)) {
            Toast.makeText(this, "กำลังประมวลผลภาพอยู่ กรุณารอสักครู่", Toast.LENGTH_SHORT).show()
            return
        }

        if (isShowingErrorCard) {
            cardLastResult.visibility = View.GONE
            isShowingErrorCard = false
        }
        statusHoldUntilMs = 0L
        btnCapture.isEnabled = false
        scannerOverlay.setState(ScannerOverlayView.State.PROCESSING)
        tvScannerStatus.text = "กำลังอ่านภาพที่นำเข้าและประมวลผล…"
        AppLogger.i("Import", "Importing photo URI=$uri | exam=$currentExamId | purpose=$scanPurpose | mode=$scanMode")

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bitmap = decodeUriToUprightBitmap(uri, maxDim = 1600)
                processCapturedBitmap(bitmap, sourceLabel = "GALLERY")
            } catch (t: Throwable) {
                AppLogger.e("Import", "Failed to decode gallery URI=$uri", t)
                withContext(Dispatchers.Main) {
                    showPersistentErrorCard(
                        "⚠️ ไม่สามารถเปิดรูปภาพที่เลือกได้",
                        t.message ?: "ไฟล์รูปภาพอาจเสียหายหรือไม่มีสิทธิ์เข้าถึง"
                    )
                    releaseCaptureLock("เปิดรูปไม่สำเร็จ — กดถ่ายหรือเลือกรูปใหม่")
                }
            }
        }
    }

    private fun decodeUriToUprightBitmap(uri: Uri, maxDim: Int = 1600): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val srcW = info.size.width
                val srcH = info.size.height
                val curMax = max(srcW, srcH)
                if (curMax > maxDim && curMax > 0) {
                    val scale = maxDim.toFloat() / curMax.toFloat()
                    val targetW = (srcW * scale).toInt().coerceAtLeast(1)
                    val targetH = (srcH * scale).toInt().coerceAtLeast(1)
                    decoder.setTargetSize(targetW, targetH)
                }
            }
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: throw IllegalStateException("ไม่สามารถเปิดไฟล์ภาพได้")

        var inSampleSize = 1
        val srcMax = max(boundsOpts.outWidth, boundsOpts.outHeight)
        if (srcMax > maxDim) {
            while ((srcMax / inSampleSize) > maxDim * 2) {
                inSampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: throw IllegalStateException("ไม่สามารถถอดรหัสภาพได้")

        val orientation = try {
            contentResolver.openInputStream(uri)?.use { exifStream ->
                ExifInterface(exifStream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val rotDeg = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val curMax = max(decoded.width, decoded.height).toFloat()
        val scale = if (curMax > maxDim) maxDim / curMax else 1.0f
        if (rotDeg == 0f && scale >= 0.99f) {
            return decoded
        }

        val matrix = Matrix().apply {
            if (scale < 0.99f) postScale(scale, scale)
            if (rotDeg != 0f) postRotate(rotDeg)
        }
        val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (upright != decoded) {
            decoded.recycle()
        }
        return upright
    }

    private fun toUprightBitmap(imageProxy: ImageProxy, maxDim: Int = 1600): Bitmap {
        val rawBitmap = imageProxy.toBitmap()
        val rot = imageProxy.imageInfo.rotationDegrees
        val curMax = max(rawBitmap.width, rawBitmap.height).toFloat()
        val scale = if (curMax > maxDim) maxDim / curMax else 1.0f

        if (rot == 0 && scale >= 0.99f) {
            return rawBitmap
        }

        val matrix = Matrix().apply {
            if (scale < 0.99f) {
                postScale(scale, scale)
            }
            if (rot != 0) {
                postRotate(rot.toFloat())
            }
        }
        val transformed = Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
        if (transformed != rawBitmap) {
            rawBitmap.recycle()
        }
        return transformed
    }

    private fun processCapturedBitmap(bitmap: Bitmap, sourceLabel: String = "CAMERA") {
        lifecycleScope.launch(Dispatchers.Default) {
            try {
                AppLogger.i(
                    "OMR",
                    "Processing $sourceLabel image ${bitmap.width}x${bitmap.height} | exam=$currentExamId | purpose=$scanPurpose | mode=$scanMode | qCount=${activeTemplate.questions.size}"
                )
                val mat = Mat()
                Utils.bitmapToMat(bitmap, mat)
                bitmap.recycle()

                val markerDetector = MarkerDetector()
                val detectionResult = markerDetector.processFrame(mat, logTrace = true)
                mat.release()

                if (detectionResult == null) {
                    AppLogger.w("OMR", "$sourceLabel aborted: 4-corner markers not found")
                    withContext(Dispatchers.Main) {
                        showPersistentErrorCard(
                            "⚠️ ไม่พบจุดมุมกระดาษครบ 4 มุม",
                            "กรุณาให้เห็นสี่เหลี่ยมดำ 4 มุมครบทั้ง 4 ด้าน (ขยับถอยหรือปรับแสง) แล้วกดถ่ายใหม่"
                        )
                        releaseCaptureLock("ไม่พบจุดมุม 4 จุด — กดถ่ายใหม่")
                    }
                    return@launch
                }

                val capCorners = detectionResult.normalizedCorners
                val capImgW = detectionResult.imageWidth
                val capImgH = detectionResult.imageHeight
                withContext(Dispatchers.Main) {
                    scannerOverlay.setDetectedQuad(capCorners, capImgW, capImgH)
                }

                val warpedMat = detectionResult.warpedCanonical
                val timingDetector = TimingTrackDetector()
                val timingResult = timingDetector.extractTimingTracks(warpedMat, activeTemplate)
                if (!timingResult.isValid) {
                    if (AppLogger.isDebugSnapshotEnabled(this@CameraActivity)) {
                        DebugSnapshotSaver.saveOmrSnapshot(
                            context = this@CameraActivity,
                            warpedGrayMat = warpedMat,
                            template = activeTemplate,
                            timingResult = timingResult,
                            questionEvals = emptyList(),
                            studentIdResult = null,
                            examId = currentExamId,
                            sourceLabel = "${sourceLabel}_TIMING_ERR"
                        )
                    }
                    warpedMat.release()
                    AppLogger.w("OMR", "$sourceLabel timing tracks invalid: ${timingResult.errorMessage}")
                    withContext(Dispatchers.Main) {
                        showPersistentErrorCard(
                            "⚠️ ตรวจแถบข้างกระดาษไม่ชัดเจน",
                            timingResult.errorMessage ?: "กรุณาถือกล้องให้นิ่งและปรับแสงแล้วถ่ายใหม่"
                        )
                        releaseCaptureLock("ตรวจแถบ Timing Track ไม่ผ่าน — กดถ่ายใหม่")
                    }
                    return@launch
                }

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
                    val qRadiusPx = ((qTemplate.options.firstOrNull()?.radiusMm ?: 2.3) * scaleX * 0.76).coerceIn(6.5, 13.0)
                    val qEval = evaluator.evaluateQuestion(
                        canonicalGrayMat = warpedMat,
                        questionNumber = qTemplate.questionNumber,
                        bubbleCenters = bubbleCenters,
                        choiceLabels = qTemplate.options.map { it.choice },
                        radiusPx = qRadiusPx
                    )
                    questionEvals.add(qEval)
                }

                questionEvals.chunked(5).forEach { chunk ->
                    val line = chunk.joinToString(" | ") { qe ->
                        val pct1 = (qe.f1 * 100).toInt()
                        val pct2 = (qe.f2 * 100).toInt()
                        "Q${qe.questionNumber}:${qe.recognizedAnswer}(f1=$pct1%,f2=$pct2%)"
                    }
                    AppLogger.d("Bubbles", line)
                }

                val encoder = AnswerEncoder()

                // Branch A: Answer Key Scanning Mode
                if (scanPurpose == PURPOSE_ANSWER_KEY) {
                    if (AppLogger.isDebugSnapshotEnabled(this@CameraActivity)) {
                        DebugSnapshotSaver.saveOmrSnapshot(
                            context = this@CameraActivity,
                            warpedGrayMat = warpedMat,
                            template = activeTemplate,
                            timingResult = timingResult,
                            questionEvals = questionEvals,
                            studentIdResult = null,
                            examId = currentExamId,
                            sourceLabel = "${sourceLabel}_KEY"
                        )
                    }
                    warpedMat.release()
                    val dummyIdEval = BubbleEvaluator.StudentIdEvaluation("00000", true, emptyList(), emptyList(), emptyList())
                    val encodedKey = encoder.encode(dummyIdEval, questionEvals, timingResult)
                    val scannedKeyRaw = encodedKey.answersString
                    AppLogger.i("OMR", "Scanned Answer Key ($sourceLabel): len=${scannedKeyRaw.length} raw=$scannedKeyRaw")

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
                    val (studentIdCols, row0DeltaPx) = TemplateFactory.computeAdjustedStudentIdColumns(
                        template = activeTemplate,
                        track0 = timingResult.tracks.firstOrNull(),
                        scaleX = scaleX,
                        scaleY = scaleY
                    )
                    val idRadiusMm = activeTemplate.studentIdMatrix.columns.firstOrNull()?.firstOrNull()?.radiusMm ?: 2.1
                    val idRadiusPx = (idRadiusMm * scaleX * 0.74).coerceIn(5.5, 10.0)
                    val idEval = evaluator.evaluateStudentIdGrid(
                        canonicalGrayMat = warpedMat,
                        columns = studentIdCols,
                        radiusPx = idRadiusPx
                    )
                    val colDiag = idEval.rawValues.indices.joinToString(" ") { colIdx ->
                        val sorted = idEval.rawValues[colIdx].sortedDescending()
                        val pct1 = ((sorted.getOrNull(0) ?: 0.0) * 100).toInt()
                        val pct2 = ((sorted.getOrNull(1) ?: 0.0) * 100).toInt()
                        val d = idEval.perColumnDigits.getOrNull(colIdx)?.toString() ?: "?"
                        "c${colIdx + 1}:$d($pct1%/$pct2%)"
                    }
                    AppLogger.d(
                        "StudentID",
                        String.format(Locale.US, "Adjusted ID grid row0Delta=%.2f px, r=%.1f px | %s", row0DeltaPx, idRadiusPx, colDiag)
                    )
                    idEval
                }

                if (AppLogger.isDebugSnapshotEnabled(this@CameraActivity)) {
                    DebugSnapshotSaver.saveOmrSnapshot(
                        context = this@CameraActivity,
                        warpedGrayMat = warpedMat,
                        template = activeTemplate,
                        timingResult = timingResult,
                        questionEvals = questionEvals,
                        studentIdResult = studentIdResult,
                        examId = currentExamId,
                        sourceLabel = sourceLabel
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
                AppLogger.i(
                    "OMR",
                    "Graded ($sourceLabel) id=$studentCodeFinal score=${grade.score}/${grade.maxScore} flag=$statusFlag sync=$syncStatus ans=$answersRaw"
                )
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
            } catch (e: Throwable) {
                AppLogger.e("OMR", "Exception during $sourceLabel processing", e)
                withContext(Dispatchers.Main) {
                    showPersistentErrorCard(
                        "⚠️ เกิดข้อผิดพลาดในการประมวลผล",
                        e.message ?: e.javaClass.simpleName
                    )
                    releaseCaptureLock("เกิดข้อผิดพลาด — แตะ 'ปิด' หรือกดถ่ายใหม่")
                }
            }
        }
    }

    private fun showPersistentErrorCard(title: String, detail: String) {
        isShowingErrorCard = true
        statusHoldUntilMs = System.currentTimeMillis() + 6000L

        val errColor = Color.parseColor("#DC2626")
        cardLastResult.strokeColor = errColor
        ivResultStatusIcon.setImageResource(android.R.drawable.ic_dialog_alert)
        ivResultStatusIcon.setColorFilter(errColor)

        tvLastStudentId.text = title
        tvLastScore.text = detail
        tvLastScore.textSize = 13f
        tvLastScore.setTextColor(errColor)

        tvLastAnswersPreview.text = "กดปุ่มถ่ายใหม่ หรือแตะ 'ปิด' เพื่อซ่อน"
        btnEditLastScan.text = "ปิด"
        btnEditLastScan.visibility = View.VISIBLE
        cardLastResult.visibility = View.VISIBLE
    }

    private fun renderInstantScoreCard(
        studentCode: String,
        isNoIdMode: Boolean,
        grade: AnswerKeyManager.GradeResult,
        answersRaw: String,
        statusFlag: String,
        needsReview: Boolean
    ) {
        isShowingErrorCard = false
        ivResultStatusIcon.setImageResource(android.R.drawable.checkbox_on_background)
        tvLastScore.textSize = 20f
        btnEditLastScan.text = "แก้ไข"
        btnEditLastScan.visibility = View.VISIBLE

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
        val fullKey = scannedKeyRaw
        val choiceCount = activeTemplate.questions.firstOrNull()?.options?.size?.coerceIn(2, 6) ?: 4
        val maxChoiceChar = ('A'.code + choiceCount - 1).toChar()
        val thaiLabels = listOf("ก", "ข", "ค", "ง", "จ", "ฉ")
        val legend = (0 until choiceCount).joinToString(", ") { idx -> "${('A'.code + idx).toChar()}=${thaiLabels[idx]}" }
        val totalQ = activeTemplate.questions.size
        val validCount = fullKey.count { it in 'A'..maxChoiceChar }
        val hasIssues = fullKey.contains('?') || fullKey.contains('*') || fullKey.contains('-') || fullKey.isEmpty()

        val etKeyInput = EditText(this).apply {
            setText(fullKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setPadding(40, 24, 40, 24)
        }

        val warningMsg = if (hasIssues) {
            "⚠️ อ่านได้ชัดเจน $validCount / $totalQ ข้อ (พบข้อว่าง '-' หรือไม่ชัดเจน '?/*') กรุณาตรวจสอบ/พิมพ์แก้ไขให้เหลือเฉพาะตัวอักษร A-$maxChoiceChar ก่อนบันทึก ($legend):"
        } else {
            "✓ ตรวจพบเฉลยครบถ้วน ($validCount / $totalQ ข้อ) สำหรับชุดข้อสอบ $currentExamId ($legend):"
        }

        AlertDialog.Builder(this)
            .setTitle("ยืนยันเฉลยข้อสอบ ($currentExamId)")
            .setMessage(warningMsg)
            .setView(etKeyInput)
            .setCancelable(false)
            .setPositiveButton("บันทึกเฉลย (ลงเครื่อง + Sheet)") { _, _ ->
                val finalKey = etKeyInput.text.toString().trim().uppercase()
                if (finalKey.isEmpty() || !finalKey.all { it in 'A'..maxChoiceChar || it.isDigit() }) {
                    Toast.makeText(this, "เฉลยต้องเป็นตัวอักษร A-$maxChoiceChar เท่านั้น กรุณาแก้ไขหรือถ่ายใหม่", Toast.LENGTH_LONG).show()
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
