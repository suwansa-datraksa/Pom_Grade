package com.school.omrscanner

import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.school.omrscanner.data.AnswerKeyManager
import com.school.omrscanner.data.local.AppDatabase
import com.school.omrscanner.data.local.ScanEntity
import com.school.omrscanner.sync.SyncWorker
import com.school.omrscanner.template.TemplateFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ReviewActivity: Interactive teacher verification screen for ambiguous marks ('?', '*')
 * or missing/unrecognized student IDs. Updates Room database and triggers cloud synchronization.
 *
 * Pom Grade - จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class ReviewActivity : AppCompatActivity() {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var tvStudentIdLabel: TextView
    private lateinit var etStudentId: TextInputEditText
    private lateinit var tvScanMeta: TextView
    private lateinit var llQuestionsContainer: LinearLayout
    private lateinit var btnSaveAndSync: MaterialButton

    private var scanId: String = ""
    private var currentEntity: ScanEntity? = null
    private val questionAnswers = mutableMapOf<Int, Char>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_review)

        scanId = intent.getStringExtra("SCAN_ID") ?: ""

        toolbar = findViewById(R.id.toolbar)
        tvStudentIdLabel = findViewById(R.id.tvStudentIdLabel)
        etStudentId = findViewById(R.id.etStudentId)
        tvScanMeta = findViewById(R.id.tvScanMeta)
        llQuestionsContainer = findViewById(R.id.llQuestionsContainer)
        btnSaveAndSync = findViewById(R.id.btnSaveAndSync)

        toolbar.setNavigationOnClickListener { finish() }

        btnSaveAndSync.setOnClickListener {
            saveAndSync()
        }

        loadScanData()
    }

    private fun loadScanData() {
        if (scanId.isEmpty()) {
            Toast.makeText(this, "ไม่พบรหัสสแกน", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val db = AppDatabase.getInstance(this@ReviewActivity)
            val entity = db.scanDao().getScanById(scanId)

            withContext(Dispatchers.Main) {
                if (entity == null) {
                    Toast.makeText(this@ReviewActivity, "ไม่พบข้อมูลการสแกนในระบบ", Toast.LENGTH_SHORT).show()
                    finish()
                    return@withContext
                }

                currentEntity = entity
                val isNoIdMode = (entity.scanMode == ScanEntity.MODE_NO_ID)
                if (isNoIdMode) {
                    tvStudentIdLabel.text = "เลขแผ่นกำกับ (โหมดไม่ใช้ ID)"
                    etStudentId.inputType = InputType.TYPE_CLASS_TEXT
                    etStudentId.filters = arrayOf(InputFilter.LengthFilter(20))
                } else {
                    tvStudentIdLabel.text = "รหัสประจำตัวนักเรียน (5 หลัก)"
                    etStudentId.inputType = InputType.TYPE_CLASS_NUMBER
                    etStudentId.filters = arrayOf(InputFilter.LengthFilter(5))
                }
                etStudentId.setText(entity.studentCode)

                val template = TemplateFactory.getActiveTemplate(this@ReviewActivity, entity.examId)
                val choiceCount = template.questions.firstOrNull()?.options?.size?.coerceIn(2, 6) ?: 4
                val thaiLabels = listOf("ก", "ข", "ค", "ง", "จ", "ฉ")
                val legend = (0 until choiceCount).joinToString(", ") { idx -> "${('A'.code + idx).toChar()}=${thaiLabels[idx]}" }
                tvScanMeta.text = "รหัสข้อสอบ: ${entity.examId} ($choiceCount ตัวเลือก: $legend) | เวลาสแกน: ${entity.scannedAt}"

                populateQuestionList(entity.answers, entity.examId)
            }
        }
    }

    private fun populateQuestionList(answersRaw: String, examId: String) {
        llQuestionsContainer.removeAllViews()
        questionAnswers.clear()

        val template = TemplateFactory.getActiveTemplate(this, examId)
        val choiceCount = template.questions.firstOrNull()?.options?.size?.coerceIn(2, 6) ?: 4
        val choices = listOf('A', 'B', 'C', 'D', 'E', 'F').take(choiceCount) + '-'

        answersRaw.forEachIndexed { index, char ->
            val qNum = index + 1
            questionAnswers[qNum] = char

            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(12, 12, 12, 12)
            }

            val tvQNum = TextView(this).apply {
                text = "ข้อ $qNum:"
                textSize = 15f
                setPadding(0, 0, 16, 0)
                width = 160
            }
            rowView.addView(tvQNum)

            val radioGroup = RadioGroup(this).apply {
                orientation = RadioGroup.HORIZONTAL
            }

            choices.forEach { choiceChar ->
                val rb = RadioButton(this).apply {
                    text = choiceChar.toString()
                    isChecked = (char == choiceChar)
                    setOnCheckedChangeListener { _, isChecked ->
                        if (isChecked) {
                            questionAnswers[qNum] = choiceChar
                        }
                    }
                }
                radioGroup.addView(rb)
            }

            // Flag uncertain questions with amber or red highlight
            if (char == '?' || char == '*') {
                rowView.setBackgroundColor(android.graphics.Color.parseColor("#FEF3C7")) // light amber
            }

            rowView.addView(radioGroup)
            llQuestionsContainer.addView(rowView)
        }
    }

    private fun saveAndSync() {
        val studentId = etStudentId.text.toString().trim()
        val isNoIdMode = (currentEntity?.scanMode == ScanEntity.MODE_NO_ID)

        if (isNoIdMode) {
            if (studentId.isEmpty()) {
                Toast.makeText(this, "กรุณาระบุชื่อ/เลขแผ่นกำกับสำหรับโหมดไม่ใช้ ID", Toast.LENGTH_SHORT).show()
                return
            }
        } else {
            if (studentId.length != 5 || !studentId.all { it.isDigit() }) {
                Toast.makeText(this, "กรุณาระบุรหัสนักเรียนเป็นตัวเลข 5 หลัก", Toast.LENGTH_SHORT).show()
                return
            }
        }

        val updatedAnswers = (1..questionAnswers.size).map { q ->
            questionAnswers[q] ?: '-'
        }.joinToString("")

        // Check if any '?' or '*' remains
        val hasUncertain = updatedAnswers.contains('?') || updatedAnswers.contains('*')
        val statusFlag = when {
            hasUncertain -> "NEEDS_REVIEW"
            isNoIdMode -> "NO_ID_OK"
            else -> "OK"
        }
        val examId = currentEntity?.examId ?: "EXAM_001"
        val grade = AnswerKeyManager.gradeAnswers(this, examId, updatedAnswers, questionAnswers.size)

        lifecycleScope.launch(Dispatchers.IO) {
            val db = AppDatabase.getInstance(this@ReviewActivity)
            db.scanDao().updateReviewWithScore(
                scanId = scanId,
                studentCode = studentId,
                answers = updatedAnswers,
                score = grade.score,
                maxScore = grade.maxScore,
                status = statusFlag,
                syncStatus = if (hasUncertain) 3 else 0 // 0: pending sync, 3: review needed
            )

            if (!hasUncertain) {
                SyncWorker.enqueueImmediateSync(this@ReviewActivity)
            }

            withContext(Dispatchers.Main) {
                Toast.makeText(this@ReviewActivity, "บันทึกข้อมูลเรียบร้อยแล้ว", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }
}

