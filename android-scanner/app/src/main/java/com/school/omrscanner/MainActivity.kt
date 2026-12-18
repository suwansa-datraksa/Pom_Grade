package com.school.omrscanner

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.school.omrscanner.auth.GoogleAuthProvider
import com.school.omrscanner.data.AnswerKeyManager
import com.school.omrscanner.data.local.AppDatabase
import com.school.omrscanner.data.local.ScanEntity
import com.school.omrscanner.sync.SyncWorker
import com.school.omrscanner.template.TemplateFactory
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * MainActivity: Main dashboard for Pom Grade.
 * Displays scan counts, pending cloud syncs, auth status,
 * answer key readiness (fetched from Google Sheet or scanned via camera),
 * scan mode selector (With Student ID vs No-ID separate sheet),
 * and controls for starting shutter-based scanning, sync, history, and settings.
 *
 * Pom Grade - จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class MainActivity : AppCompatActivity() {

    private lateinit var tvAuthStatus: TextView
    private lateinit var tvCurrentExamId: TextView
    private lateinit var tvTemplatePresetBadge: TextView
    private lateinit var tvAnswerKeyStatus: TextView
    private lateinit var btnFetchKey: MaterialButton
    private lateinit var btnScanAnswerKey: MaterialButton
    private lateinit var rgScanMode: RadioGroup
    private lateinit var rbModeWithId: RadioButton
    private lateinit var rbModeNoId: RadioButton
    private lateinit var tvTotalScansCount: TextView
    private lateinit var tvPendingSyncCount: TextView
    private lateinit var btnStartScan: MaterialButton
    private lateinit var btnImportPhoto: MaterialButton
    private lateinit var btnSyncNow: MaterialButton
    private lateinit var btnViewHistory: MaterialButton
    private lateinit var btnSettings: MaterialButton

    private lateinit var authProvider: GoogleAuthProvider

    private val signInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePreferencesAndAuth()
        silentFetchKeys()
    }

    private val importPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val examId = tvCurrentExamId.text.toString()
            val scanMode = if (rbModeNoId.isChecked) {
                ScanEntity.MODE_NO_ID
            } else {
                ScanEntity.MODE_WITH_ID
            }
            val intent = Intent(this, CameraActivity::class.java).apply {
                putExtra(CameraActivity.EXTRA_EXAM_ID, examId)
                putExtra(CameraActivity.EXTRA_SCAN_MODE, scanMode)
                putExtra(CameraActivity.EXTRA_SCAN_PURPOSE, CameraActivity.PURPOSE_STUDENT)
                putExtra(CameraActivity.EXTRA_IMPORT_IMAGE_URI, uri.toString())
            }
            startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        authProvider = GoogleAuthProvider(this)

        tvAuthStatus = findViewById(R.id.tvAuthStatus)
        tvCurrentExamId = findViewById(R.id.tvCurrentExamId)
        tvTemplatePresetBadge = findViewById(R.id.tvTemplatePresetBadge)
        tvAnswerKeyStatus = findViewById(R.id.tvAnswerKeyStatus)
        btnFetchKey = findViewById(R.id.btnFetchKey)
        btnScanAnswerKey = findViewById(R.id.btnScanAnswerKey)
        rgScanMode = findViewById(R.id.rgScanMode)
        rbModeWithId = findViewById(R.id.rbModeWithId)
        rbModeNoId = findViewById(R.id.rbModeNoId)
        tvTotalScansCount = findViewById(R.id.tvTotalScansCount)
        tvPendingSyncCount = findViewById(R.id.tvPendingSyncCount)
        btnStartScan = findViewById(R.id.btnStartScan)
        btnImportPhoto = findViewById(R.id.btnImportPhoto)
        btnSyncNow = findViewById(R.id.btnSyncNow)
        btnViewHistory = findViewById(R.id.btnViewHistory)
        btnSettings = findViewById(R.id.btnSettings)

        setupListeners()
        observeDatabaseCounts()
        silentFetchKeys()
    }

    override fun onResume() {
        super.onResume()
        updatePreferencesAndAuth()
    }

    private fun setupListeners() {
        btnFetchKey.setOnClickListener {
            fetchKeysWithFeedback()
        }

        btnScanAnswerKey.setOnClickListener {
            val examId = tvCurrentExamId.text.toString()
            val intent = Intent(this, CameraActivity::class.java).apply {
                putExtra(CameraActivity.EXTRA_EXAM_ID, examId)
                putExtra(CameraActivity.EXTRA_SCAN_PURPOSE, CameraActivity.PURPOSE_ANSWER_KEY)
            }
            startActivity(intent)
        }

        rgScanMode.setOnCheckedChangeListener { _, checkedId ->
            val mode = if (checkedId == R.id.rbModeNoId) {
                ScanEntity.MODE_NO_ID
            } else {
                ScanEntity.MODE_WITH_ID
            }
            getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("scan_mode", mode)
                .apply()
        }

        btnStartScan.setOnClickListener {
            val examId = tvCurrentExamId.text.toString()
            val scanMode = if (rbModeNoId.isChecked) {
                ScanEntity.MODE_NO_ID
            } else {
                ScanEntity.MODE_WITH_ID
            }
            val intent = Intent(this, CameraActivity::class.java).apply {
                putExtra(CameraActivity.EXTRA_EXAM_ID, examId)
                putExtra(CameraActivity.EXTRA_SCAN_MODE, scanMode)
                putExtra(CameraActivity.EXTRA_SCAN_PURPOSE, CameraActivity.PURPOSE_STUDENT)
            }
            startActivity(intent)
        }

        btnImportPhoto.setOnClickListener {
            importPhotoLauncher.launch(arrayOf("image/*"))
        }

        btnSyncNow.setOnClickListener {
            Toast.makeText(this, "กำลังเริ่มการซิงค์ข้อมูลกับ Google Sheets…", Toast.LENGTH_SHORT).show()
            SyncWorker.enqueueImmediateSync(this)
        }

        btnViewHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        tvAuthStatus.setOnClickListener {
            if (!authProvider.isSignedIn()) {
                signInLauncher.launch(authProvider.getSignInIntent())
            }
        }
    }

    private fun updatePreferencesAndAuth() {
        val prefs = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
        val examId = prefs.getString("current_exam_id", "EXAM_001") ?: "EXAM_001"
        val savedMode = prefs.getString("scan_mode", ScanEntity.MODE_WITH_ID) ?: ScanEntity.MODE_WITH_ID

        tvCurrentExamId.text = examId
        tvTemplatePresetBadge.text = TemplateFactory.getActiveTemplateLabel(this)

        if (savedMode == ScanEntity.MODE_NO_ID) {
            rbModeNoId.isChecked = true
        } else {
            rbModeWithId.isChecked = true
        }

        if (authProvider.isSignedIn()) {
            val email = authProvider.getCurrentAccountEmail() ?: "เชื่อมต่อแล้ว"
            tvAuthStatus.text = "✓ บัญชี Google: $email"
            tvAuthStatus.setBackgroundColor(Color.parseColor("#10B981"))
        } else {
            tvAuthStatus.text = "แตะเพื่อลงชื่อเข้าใช้ Google (OAuth)"
            tvAuthStatus.setBackgroundColor(Color.parseColor("#2E4A9E"))
        }

        updateAnswerKeyBanner(examId)
    }

    private fun updateAnswerKeyBanner(examId: String) {
        val key = AnswerKeyManager.getAnswerKey(this, examId)
        val expectedQuestions = TemplateFactory.getActiveTemplate(this, examId).questions.size
        when {
            key.isEmpty() -> {
                tvAnswerKeyStatus.text = "⚠️ ยังไม่มีเฉลยของ $examId — กด 'ดึงเฉลยจาก Sheet' หรือ 'สแกนใบเฉลย'"
                tvAnswerKeyStatus.setBackgroundColor(Color.parseColor("#FEF3C7"))
                tvAnswerKeyStatus.setTextColor(Color.parseColor("#92400E"))
            }
            key.length != expectedQuestions -> {
                tvAnswerKeyStatus.text = "⚠️ เฉลยมี ${key.length} ข้อ แต่กระดาษตั้งไว้ $expectedQuestions ข้อ — กด 'สแกนใบเฉลย' หรือแก้ให้ครบ"
                tvAnswerKeyStatus.setBackgroundColor(Color.parseColor("#FEF3C7"))
                tvAnswerKeyStatus.setTextColor(Color.parseColor("#92400E"))
            }
            else -> {
                tvAnswerKeyStatus.text = "✅ เฉลยพร้อมแล้ว (${key.length} ข้อ) — ถ่ายเสร็จคำนวณคะแนนทันที"
                tvAnswerKeyStatus.setBackgroundColor(Color.parseColor("#DCFCE7"))
                tvAnswerKeyStatus.setTextColor(Color.parseColor("#166534"))
            }
        }
    }

    private fun silentFetchKeys() {
        lifecycleScope.launch {
            val result = AnswerKeyManager.fetchKeysFromServer(this@MainActivity)
            if (result.isSuccess) {
                val examId = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
                    .getString("current_exam_id", "EXAM_001") ?: "EXAM_001"
                updateAnswerKeyBanner(examId)
            }
        }
    }

    private fun fetchKeysWithFeedback() {
        btnFetchKey.isEnabled = false
        btnFetchKey.text = "กำลังดึงเฉลย…"
        lifecycleScope.launch {
            val result = AnswerKeyManager.fetchKeysFromServer(this@MainActivity)
            btnFetchKey.isEnabled = true
            btnFetchKey.text = getString(R.string.btn_fetch_key)

            val examId = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
                .getString("current_exam_id", "EXAM_001") ?: "EXAM_001"
            updateAnswerKeyBanner(examId)

            if (result.isSuccess) {
                val map = result.getOrNull().orEmpty()
                val currentKey = map[examId]?.key
                if (!currentKey.isNullOrEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        "✓ ดึงเฉลย $examId สำเร็จ (${currentKey.length} ข้อ)",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "ดึงข้อมูลแล้ว (${map.size} ชุด) แต่ยังไม่พบเฉลยของ $examId ใน Protected_Keys",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } else {
                Toast.makeText(
                    this@MainActivity,
                    "ไม่สามารถดึงเฉลยได้: ${result.exceptionOrNull()?.message ?: "กรุณาตรวจสอบเน็ต/URL"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun observeDatabaseCounts() {
        val db = AppDatabase.getInstance(this)

        lifecycleScope.launch {
            db.scanDao().observeTotalCount().collectLatest { total ->
                tvTotalScansCount.text = total.toString()
            }
        }

        lifecycleScope.launch {
            db.scanDao().observePendingCount().collectLatest { pending ->
                tvPendingSyncCount.text = pending.toString()
            }
        }
    }
}
