package com.school.omrscanner

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.school.omrscanner.auth.GoogleAuthProvider
import com.school.omrscanner.data.AnswerKeyManager
import com.school.omrscanner.template.TemplateFactory
import com.school.omrscanner.util.AppLogger
import com.school.omrscanner.util.DebugSnapshotSaver
import kotlinx.coroutines.launch
import java.io.File

/**
 * SettingsActivity: Allows configuring Exam ID, Google Apps Script backend URL,
 * Device ID, template presets (20/40/40-5c/60/80/100Q), Custom Layout, JSON import,
 * answer key, and sensory feedback toggles.
 *
 * Pom Grade - จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var tvSettingsAuthEmail: TextView
    private lateinit var btnAuthGoogle: MaterialButton
    private lateinit var etExamId: TextInputEditText
    private lateinit var etBackendUrl: TextInputEditText
    private lateinit var etDeviceId: TextInputEditText
    private lateinit var rgTemplatePreset: RadioGroup
    private lateinit var rbPreset20: RadioButton
    private lateinit var rbPreset40: RadioButton
    private lateinit var rbPreset40_5C: RadioButton
    private lateinit var rbPreset60: RadioButton
    private lateinit var rbPreset80: RadioButton
    private lateinit var rbPreset100: RadioButton
    private lateinit var rbPresetCustom: RadioButton
    private lateinit var rbPresetJson: RadioButton
    private lateinit var llCustomLayoutBox: LinearLayout
    private lateinit var etCustomQuestions: TextInputEditText
    private lateinit var etCustomChoices: TextInputEditText
    private lateinit var etCustomColumns: TextInputEditText
    private lateinit var llJsonImportBox: LinearLayout
    private lateinit var tvImportedJsonStatus: TextView
    private lateinit var btnImportTemplateJson: MaterialButton
    private lateinit var etAnswerKey: TextInputEditText
    private lateinit var switchSound: SwitchMaterial
    private lateinit var switchVibrate: SwitchMaterial
    private lateinit var switchDebugSnapshot: SwitchMaterial
    private lateinit var tvLogStatus: TextView
    private lateinit var btnViewLogs: MaterialButton
    private lateinit var btnShareLogs: MaterialButton
    private lateinit var btnViewSnapshot: MaterialButton
    private lateinit var btnClearLogs: MaterialButton
    private lateinit var btnSaveSettings: MaterialButton

    private lateinit var authProvider: GoogleAuthProvider

    private val openJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            handleImportedJsonUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        authProvider = GoogleAuthProvider(this)

        toolbar = findViewById(R.id.toolbar)
        tvSettingsAuthEmail = findViewById(R.id.tvSettingsAuthEmail)
        btnAuthGoogle = findViewById(R.id.btnAuthGoogle)
        etExamId = findViewById(R.id.etExamId)
        etBackendUrl = findViewById(R.id.etBackendUrl)
        etDeviceId = findViewById(R.id.etDeviceId)
        rgTemplatePreset = findViewById(R.id.rgTemplatePreset)
        rbPreset20 = findViewById(R.id.rbPreset20)
        rbPreset40 = findViewById(R.id.rbPreset40)
        rbPreset40_5C = findViewById(R.id.rbPreset40_5C)
        rbPreset60 = findViewById(R.id.rbPreset60)
        rbPreset80 = findViewById(R.id.rbPreset80)
        rbPreset100 = findViewById(R.id.rbPreset100)
        rbPresetCustom = findViewById(R.id.rbPresetCustom)
        rbPresetJson = findViewById(R.id.rbPresetJson)
        llCustomLayoutBox = findViewById(R.id.llCustomLayoutBox)
        etCustomQuestions = findViewById(R.id.etCustomQuestions)
        etCustomChoices = findViewById(R.id.etCustomChoices)
        etCustomColumns = findViewById(R.id.etCustomColumns)
        llJsonImportBox = findViewById(R.id.llJsonImportBox)
        tvImportedJsonStatus = findViewById(R.id.tvImportedJsonStatus)
        btnImportTemplateJson = findViewById(R.id.btnImportTemplateJson)
        etAnswerKey = findViewById(R.id.etAnswerKey)
        switchSound = findViewById(R.id.switchSound)
        switchVibrate = findViewById(R.id.switchVibrate)
        switchDebugSnapshot = findViewById(R.id.switchDebugSnapshot)
        tvLogStatus = findViewById(R.id.tvLogStatus)
        btnViewLogs = findViewById(R.id.btnViewLogs)
        btnShareLogs = findViewById(R.id.btnShareLogs)
        btnViewSnapshot = findViewById(R.id.btnViewSnapshot)
        btnClearLogs = findViewById(R.id.btnClearLogs)
        btnSaveSettings = findViewById(R.id.btnSaveSettings)

        toolbar.setNavigationOnClickListener { finish() }

        rgTemplatePreset.setOnCheckedChangeListener { _, checkedId ->
            llCustomLayoutBox.visibility = if (checkedId == R.id.rbPresetCustom) View.VISIBLE else View.GONE
            llJsonImportBox.visibility = if (checkedId == R.id.rbPresetJson) View.VISIBLE else View.GONE
        }

        btnImportTemplateJson.setOnClickListener {
            openJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }

        loadSettings()

        switchDebugSnapshot.setOnCheckedChangeListener { _, isChecked ->
            AppLogger.setDebugSnapshotEnabled(this, isChecked)
        }

        btnViewLogs.setOnClickListener {
            showRecentLogsDialog()
        }

        btnShareLogs.setOnClickListener {
            shareLogsAndSnapshot()
        }

        btnViewSnapshot.setOnClickListener {
            showLatestSnapshotDialog()
        }

        btnClearLogs.setOnClickListener {
            AppLogger.clearLogsAndSnapshots(this)
            updateDiagnosticsStatus()
            Toast.makeText(this, "ล้าง Log และภาพ Debug เรียบร้อยแล้ว", Toast.LENGTH_SHORT).show()
        }

        btnAuthGoogle.setOnClickListener {
            if (!authProvider.isSignedIn()) {
                startActivity(authProvider.getSignInIntent())
            } else {
                Toast.makeText(this, "เข้าสู่ระบบแล้ว: ${authProvider.getCurrentAccountEmail()}", Toast.LENGTH_SHORT).show()
            }
        }

        btnSaveSettings.setOnClickListener {
            saveSettings()
        }
    }

    override fun onResume() {
        super.onResume()
        updateAuthDisplay()
        updateDiagnosticsStatus()
    }

    private fun updateAuthDisplay() {
        if (authProvider.isSignedIn()) {
            val email = authProvider.getCurrentAccountEmail() ?: "เชื่อมต่อแล้ว"
            tvSettingsAuthEmail.text = "เข้าสู่ระบบแล้ว: $email"
            btnAuthGoogle.text = "เปลี่ยนบัญชี Google"
        } else {
            tvSettingsAuthEmail.text = getString(R.string.status_not_signed_in)
            btnAuthGoogle.text = getString(R.string.btn_sign_in_google)
        }
    }

    companion object {
        const val DEFAULT_GAS_URL = "https://script.google.com/macros/s/AKfycbypQpkyNeEvPTIa2DvV_KbB-dVzkSGUdiPUCKADRsrbMIXUfjVTRpuQ5IGKfJ99bx_qiA/exec"
        private val LEGACY_GAS_URLS = setOf(
            "https://script.google.com/macros/s/AKfycbwOTILtFa1B5FHuaK7GtsQS6nQ0SaA1WBF627L0re3OZsWfOCdlcesDXlGRT7NjM21boA/exec",
            "https://script.google.com/macros/s/AKfycbzZZA0oQaQ7CWnclf9Hs4tK4h8SQTDUHhkzBYUTlGupEPBZLItCYxmOvuV4zyDrLBUIIg/exec",
            "https://script.google.com/macros/s/AKfycbz20oI_KB7Q8QW2g24Qmm3rIzSAHwpUphp6cvhfleJNL_-bXmwv9482Vu9Hks305VA3iA/exec"
        )

        fun resolveBackendUrl(context: Context): String {
            val prefs = context.getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
            val saved = prefs.getString("gas_backend_url", "")?.trim().orEmpty()
            return if (saved.isBlank() || saved in LEGACY_GAS_URLS) {
                prefs.edit().putString("gas_backend_url", DEFAULT_GAS_URL).apply()
                DEFAULT_GAS_URL
            } else {
                saved
            }
        }
    }

    private fun loadSettings() {
        val prefs = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
        val examId = prefs.getString("current_exam_id", "EXAM_001") ?: "EXAM_001"
        val preset = prefs.getString("template_preset", TemplateFactory.PRESET_40_Q) ?: TemplateFactory.PRESET_40_Q

        etExamId.setText(examId)
        etBackendUrl.setText(resolveBackendUrl(this))
        etDeviceId.setText(prefs.getString("device_id", "DEVICE_ANDROID_01"))

        etCustomQuestions.setText(prefs.getInt("custom_questions", 50).toString())
        etCustomChoices.setText(prefs.getInt("custom_choices", 4).toString())
        etCustomColumns.setText(prefs.getInt("custom_columns", 2).toString())

        updateImportedJsonStatusText()

        when (preset) {
            TemplateFactory.PRESET_20_Q -> rbPreset20.isChecked = true
            TemplateFactory.PRESET_40_Q_5C -> rbPreset40_5C.isChecked = true
            TemplateFactory.PRESET_60_Q -> rbPreset60.isChecked = true
            TemplateFactory.PRESET_80_Q -> rbPreset80.isChecked = true
            TemplateFactory.PRESET_100_Q -> rbPreset100.isChecked = true
            TemplateFactory.PRESET_CUSTOM -> rbPresetCustom.isChecked = true
            TemplateFactory.PRESET_JSON -> rbPresetJson.isChecked = true
            else -> rbPreset40.isChecked = true
        }

        llCustomLayoutBox.visibility = if (rbPresetCustom.isChecked) View.VISIBLE else View.GONE
        llJsonImportBox.visibility = if (rbPresetJson.isChecked) View.VISIBLE else View.GONE

        etAnswerKey.setText(AnswerKeyManager.getAnswerKey(this, examId))

        switchSound.isChecked = prefs.getBoolean("feedback_sound", true)
        switchVibrate.isChecked = prefs.getBoolean("feedback_vibrate", true)
        switchDebugSnapshot.isChecked = AppLogger.isDebugSnapshotEnabled(this)
        updateAuthDisplay()
        updateDiagnosticsStatus()
    }

    private fun updateDiagnosticsStatus() {
        val logKb = AppLogger.getLogSizeKb(this)
        val snapCount = DebugSnapshotSaver.getSnapshotCount(this)
        tvLogStatus.text = "ขนาดไฟล์ Log: $logKb KB | ภาพ Debug: $snapCount ภาพ"
    }

    private fun showRecentLogsDialog() {
        val logsText = AppLogger.readRecentLogs(this)
        val scroll = ScrollView(this).apply {
            setPadding(36, 24, 36, 24)
        }
        val tv = TextView(this).apply {
            text = logsText
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
        }
        scroll.addView(tv)

        AlertDialog.Builder(this)
            .setTitle("บันทึก Log ล่าสุด (Pom Grade)")
            .setView(scroll)
            .setPositiveButton("ปิด", null)
            .setNeutralButton("คัดลอก") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Pom Grade Logs", logsText))
                Toast.makeText(this, "คัดลอก Log ไปยังคลิปบอร์ดแล้ว", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("แชร์ไฟล์") { _, _ ->
                shareLogsAndSnapshot()
            }
            .show()
    }

    private fun showLatestSnapshotDialog() {
        val latest = DebugSnapshotSaver.getLatestSnapshotFile(this)
        if (latest == null) {
            Toast.makeText(this, "ยังไม่มีภาพ Debug Snapshot (เปิดสวิตช์ด้านบนแล้วลองสแกนก่อน)", Toast.LENGTH_LONG).show()
            return
        }

        val bmp = BitmapFactory.decodeFile(latest.absolutePath)
        if (bmp == null) {
            Toast.makeText(this, "ไม่สามารถเปิดไฟล์ภาพ Debug ได้", Toast.LENGTH_SHORT).show()
            return
        }

        val scroll = ScrollView(this).apply {
            setPadding(24, 16, 24, 16)
        }
        val iv = ImageView(this).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
        }
        scroll.addView(iv)

        val dialog = AlertDialog.Builder(this)
            .setTitle("ภาพ Debug ล่าสุด (${latest.length() / 1024} KB)")
            .setView(scroll)
            .setPositiveButton("ปิด", null)
            .setNegativeButton("แชร์ภาพนี้") { _, _ ->
                shareSingleFile(latest, "image/png", "แชร์ภาพ Debug Snapshot")
            }
            .create()
        dialog.setOnDismissListener {
            bmp.recycle()
        }
        dialog.show()
    }

    private fun shareLogsAndSnapshot() {
        val logFile = AppLogger.getLogFile(this).takeIf { it.exists() && it.length() > 0L }
        val snapFile = DebugSnapshotSaver.getLatestSnapshotFile(this)
        val filesToShare = listOfNotNull(logFile, snapFile)

        if (filesToShare.isEmpty()) {
            Toast.makeText(this, "ยังไม่มีไฟล์ Log หรือภาพ Debug", Toast.LENGTH_SHORT).show()
            return
        }

        if (filesToShare.size == 1) {
            val f = filesToShare.first()
            val mime = if (f.name.endsWith(".png")) "image/png" else "text/plain"
            shareSingleFile(f, mime, "ส่งออกบันทึก Pom Grade")
            return
        }

        val uris = ArrayList<Uri>()
        filesToShare.forEach { file ->
            uris.add(FileProvider.getUriForFile(this, "${packageName}.fileprovider", file))
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Pom Grade Diagnostic Logs & Debug Snapshot")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "แชร์ Log และภาพ Debug"))
    }

    private fun shareSingleFile(file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Pom Grade: ${file.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, chooserTitle))
    }

    private fun handleImportedJsonUri(uri: Uri) {
        try {
            val jsonText = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: run {
                Toast.makeText(this, "ไม่สามารถอ่านไฟล์ที่เลือกได้", Toast.LENGTH_SHORT).show()
                return
            }

            val parsedResult = TemplateFactory.parseAndNormalizeJson(jsonText)
            if (parsedResult.isFailure) {
                Toast.makeText(
                    this,
                    "ไฟล์ JSON ไม่ตรงตามมาตรฐาน v6: ${parsedResult.exceptionOrNull()?.message}",
                    Toast.LENGTH_LONG
                ).show()
                return
            }

            val model = parsedResult.getOrNull()!!
            val fileName = getDisplayName(uri) ?: model.templateId

            getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE).edit()
                .putString("imported_template_json", jsonText)
                .putString("imported_template_name", fileName)
                .putString("template_preset", TemplateFactory.PRESET_JSON)
                .apply()

            rbPresetJson.isChecked = true
            updateImportedJsonStatusText()

            val cCount = model.questions.firstOrNull()?.options?.size ?: 4
            Toast.makeText(
                this,
                "✓ นำเข้าแม่แบบ ${model.questions.size} ข้อ ($cCount ตัวเลือก) เรียบร้อย!",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "เกิดข้อผิดพลาดในการอ่าน JSON: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun getDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun updateImportedJsonStatusText() {
        val prefs = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)
        val json = prefs.getString("imported_template_json", null)
        val fileName = prefs.getString("imported_template_name", null)
        if (!json.isNullOrBlank()) {
            val parsed = TemplateFactory.parseAndNormalizeJson(json).getOrNull()
            if (parsed != null) {
                val cCount = parsed.questions.firstOrNull()?.options?.size ?: 4
                tvImportedJsonStatus.text = "✅ โหลดแล้ว: ${fileName ?: parsed.templateId} (${parsed.questions.size} ข้อ, $cCount ตัวเลือก)"
                return
            }
        }
        tvImportedJsonStatus.text = "ยังไม่ได้นำเข้าไฟล์ JSON"
    }

    private fun saveSettings() {
        val examId = etExamId.text.toString().trim().ifEmpty { "EXAM_001" }
        val preset = when (rgTemplatePreset.checkedRadioButtonId) {
            R.id.rbPreset20 -> TemplateFactory.PRESET_20_Q
            R.id.rbPreset40_5C -> TemplateFactory.PRESET_40_Q_5C
            R.id.rbPreset60 -> TemplateFactory.PRESET_60_Q
            R.id.rbPreset80 -> TemplateFactory.PRESET_80_Q
            R.id.rbPreset100 -> TemplateFactory.PRESET_100_Q
            R.id.rbPresetCustom -> TemplateFactory.PRESET_CUSTOM
            R.id.rbPresetJson -> TemplateFactory.PRESET_JSON
            else -> TemplateFactory.PRESET_40_Q
        }

        val prefs = getSharedPreferences("pom_grade_prefs", Context.MODE_PRIVATE)

        if (preset == TemplateFactory.PRESET_JSON) {
            val json = prefs.getString("imported_template_json", null)
            if (json.isNullOrBlank() || TemplateFactory.parseAndNormalizeJson(json).isFailure) {
                Toast.makeText(this, "กรุณาเลือกไฟล์ template_coords_*.json ก่อนบันทึก", Toast.LENGTH_LONG).show()
                return
            }
        }

        val customQ = (etCustomQuestions.text.toString().trim().toIntOrNull() ?: 50).coerceIn(1, 120)
        val customC = (etCustomChoices.text.toString().trim().toIntOrNull() ?: 4).coerceIn(2, 6)
        val customCol = (etCustomColumns.text.toString().trim().toIntOrNull() ?: 2).coerceIn(1, 4)

        val answerKey = etAnswerKey.text.toString().trim().uppercase()

        prefs.edit()
            .putString("current_exam_id", examId)
            .putString("gas_backend_url", etBackendUrl.text.toString().trim())
            .putString("device_id", etDeviceId.text.toString().trim())
            .putString("template_preset", preset)
            .putInt("custom_questions", customQ)
            .putInt("custom_choices", customC)
            .putInt("custom_columns", customCol)
            .putBoolean("feedback_sound", switchSound.isChecked)
            .putBoolean("feedback_vibrate", switchVibrate.isChecked)
            .apply()

        AppLogger.setDebugSnapshotEnabled(this, switchDebugSnapshot.isChecked)

        if (answerKey.isNotEmpty() && answerKey.all { it in 'A'..'F' || it.isDigit() }) {
            AnswerKeyManager.saveAnswerKeyLocally(this, examId, answerKey)
            btnSaveSettings.isEnabled = false
            btnSaveSettings.text = "กำลังบันทึกและซิงค์เฉลย…"
            lifecycleScope.launch {
                val res = AnswerKeyManager.pushKeyToServer(this@SettingsActivity, examId, answerKey)
                val msg = if (res.isSuccess) {
                    "✓ บันทึกการตั้งค่าและอัปเดตเฉลยขึ้น Sheet เรียบร้อย"
                } else {
                    "✓ บันทึกในเครื่องแล้ว (ส่งขึ้น Sheet ไม่สำเร็จ: ${res.exceptionOrNull()?.message ?: "unknown"})"
                }
                Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_LONG).show()
                finish()
            }
        } else {
            Toast.makeText(this, "บันทึกการตั้งค่าเรียบร้อยแล้ว", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
