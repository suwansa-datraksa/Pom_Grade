package com.school.omrscanner.template

import android.content.Context
import com.google.gson.Gson
import com.school.omrscanner.omr.TimingTrackDetector
import org.opencv.core.Point
import kotlin.math.ceil
import kotlin.math.round

/**
 * Factory providing standardized A4 OMR coordinate templates matching Web Console Phase 2:
 * - Fixed Presets (20, 40, 40-5C, 60, 80, 100 questions)
 * - Dynamic Custom Layout (1–120 questions, 2–6 choices, 1–4 columns) matching web-console/js/config.js
 * - JSON Import from exported template_coords_*.json files
 *
 * Choice options are normalized canonically to "A".."F" so Thai (ก-ฉ), English (A-F), and Numeric (1-6)
 * sheets interoperate seamlessly with Protected_Keys and AnswerEncoder.
 *
 * Pom Grade - จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
object TemplateFactory {

    private const val PREFS_NAME = "pom_grade_prefs"

    const val PRESET_20_Q = "20_Q"
    const val PRESET_40_Q = "40_Q"
    const val PRESET_40_Q_5C = "40_Q_5C"
    const val PRESET_60_Q = "60_Q"
    const val PRESET_80_Q = "80_Q"
    const val PRESET_100_Q = "100_Q"
    const val PRESET_CUSTOM = "CUSTOM"
    const val PRESET_JSON = "JSON_IMPORT"

    private const val LEFT_BAR_X_MM = 16.0
    private const val LEFT_BAR_W_MM = 5.0
    private const val RIGHT_BAR_X_MM = 191.0
    private const val RIGHT_BAR_W_MM = 3.0
    private const val LEFT_CENTER_X = LEFT_BAR_X_MM + (LEFT_BAR_W_MM / 2.0)   // 18.5
    private const val RIGHT_CENTER_X = RIGHT_BAR_X_MM + (RIGHT_BAR_W_MM / 2.0) // 192.5

    private val CANONICAL_CHOICES = listOf("A", "B", "C", "D", "E", "F")

    fun getActiveTemplate(context: Context, examId: String = "EXAM_001"): TemplateModel {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val presetKey = prefs.getString("template_preset", PRESET_40_Q) ?: PRESET_40_Q

        return when (presetKey) {
            PRESET_JSON -> {
                val json = prefs.getString("imported_template_json", null)
                if (!json.isNullOrBlank()) {
                    parseAndNormalizeJson(json).getOrNull()?.copy(examId = examId)
                        ?: getTemplate(PRESET_40_Q, examId)
                } else {
                    getTemplate(PRESET_40_Q, examId)
                }
            }
            PRESET_CUSTOM -> {
                val q = prefs.getInt("custom_questions", 50)
                val c = prefs.getInt("custom_choices", 4)
                val cols = prefs.getInt("custom_columns", 2)
                createCustomTemplate(q, c, cols, examId)
            }
            else -> getTemplate(presetKey, examId)
        }
    }

    fun getActiveTemplateLabel(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val presetKey = prefs.getString("template_preset", PRESET_40_Q) ?: PRESET_40_Q

        return when (presetKey) {
            PRESET_JSON -> {
                val json = prefs.getString("imported_template_json", null)
                val parsed = if (!json.isNullOrBlank()) parseAndNormalizeJson(json).getOrNull() else null
                if (parsed != null) {
                    val cCount = parsed.questions.firstOrNull()?.options?.size ?: 4
                    "JSON: ${parsed.questions.size} ข้อ ($cCount ตัวเลือก)"
                } else {
                    "JSON (ยังไม่ได้นำเข้า)"
                }
            }
            PRESET_CUSTOM -> {
                val q = prefs.getInt("custom_questions", 50).coerceIn(1, 120)
                val c = prefs.getInt("custom_choices", 4).coerceIn(2, 6)
                val cols = prefs.getInt("custom_columns", 2).coerceIn(1, 4)
                "กำหนดเอง: $q ข้อ ($c ตัวเลือก, $cols คอลัมน์)"
            }
            else -> getPresetLabel(presetKey)
        }
    }

    fun getPresetLabel(presetKey: String): String = when (presetKey) {
        PRESET_20_Q -> "20 ข้อ (1 คอลัมน์)"
        PRESET_40_Q_5C -> "40 ข้อ 5 ตัวเลือก (2 คอลัมน์)"
        PRESET_60_Q -> "60 ข้อ (2 คอลัมน์)"
        PRESET_80_Q -> "80 ข้อ (4 คอลัมน์)"
        PRESET_100_Q -> "100 ข้อ (4 คอลัมน์)"
        PRESET_CUSTOM -> "กำหนดเอง (Custom)"
        PRESET_JSON -> "นำเข้า JSON"
        else -> "40 ข้อ (2 คอลัมน์)"
    }

    fun getTemplate(presetKey: String, examId: String = "EXAM_001"): TemplateModel {
        return when (presetKey) {
            PRESET_20_Q -> buildTemplate(
                templateId = "pom_20q",
                examId = examId,
                examTitle = "Pom Grade 20Q Exam",
                totalQuestions = 20,
                choicesCount = 4,
                numCols = 1,
                startY = 112.0,
                rowHeight = 7.6,
                colStarts = listOf(28.0),
                firstBubbleOffset = 9.0,
                choiceSpacing = 9.0,
                bubbleRadius = 2.3
            )
            PRESET_40_Q_5C -> buildTemplate(
                templateId = "pom_40q_5c",
                examId = examId,
                examTitle = "Pom Grade 40Q 5-Choice Exam",
                totalQuestions = 40,
                choicesCount = 5,
                numCols = 2,
                startY = 112.0,
                rowHeight = 7.6,
                colStarts = listOf(26.0, 114.0),
                firstBubbleOffset = 9.0,
                choiceSpacing = 7.5,
                bubbleRadius = 2.3
            )
            PRESET_60_Q -> buildTemplate(
                templateId = "pom_60q",
                examId = examId,
                examTitle = "Pom Grade 60Q Exam",
                totalQuestions = 60,
                choicesCount = 4,
                numCols = 2,
                startY = 112.0,
                rowHeight = 5.35,
                colStarts = listOf(26.0, 114.0),
                firstBubbleOffset = 7.5,
                choiceSpacing = 7.5,
                bubbleRadius = 1.9
            )
            PRESET_80_Q -> buildTemplate(
                templateId = "pom_80q",
                examId = examId,
                examTitle = "Pom Grade 80Q Exam",
                totalQuestions = 80,
                choicesCount = 4,
                numCols = 4,
                startY = 112.0,
                rowHeight = 7.5,
                colStarts = listOf(24.0, 66.0, 108.0, 150.0),
                firstBubbleOffset = 6.5,
                choiceSpacing = 6.2,
                bubbleRadius = 1.9
            )
            PRESET_100_Q -> buildTemplate(
                templateId = "pom_100q",
                examId = examId,
                examTitle = "Pom Grade 100Q Exam",
                totalQuestions = 100,
                choicesCount = 4,
                numCols = 4,
                startY = 112.0,
                rowHeight = 6.2,
                colStarts = listOf(24.0, 66.0, 108.0, 150.0),
                firstBubbleOffset = 6.5,
                choiceSpacing = 6.2,
                bubbleRadius = 1.9
            )
            else -> buildTemplate(
                templateId = "pom_40q",
                examId = examId,
                examTitle = "Pom Grade 40Q Exam",
                totalQuestions = 40,
                choicesCount = 4,
                numCols = 2,
                startY = 112.0,
                rowHeight = 7.6,
                colStarts = listOf(26.0, 114.0),
                firstBubbleOffset = 9.0,
                choiceSpacing = 8.5,
                bubbleRadius = 2.3
            )
        }
    }

    /**
     * Generates a dynamic custom template matching web-console/js/config.js createCustomPreset()
     * and web-console/js/pdf-generator.js drawQuestionsAndTimingTracks() to exact mm coordinates.
     */
    fun createCustomTemplate(
        questions: Int,
        choicesCount: Int,
        columns: Int,
        examId: String = "EXAM_001"
    ): TemplateModel {
        val qCount = questions.coerceIn(1, 120)
        val cCount = choicesCount.coerceIn(2, 6)
        val colCount = columns.coerceIn(1, 4)

        val rowsPerCol = ceil(qCount.toDouble() / colCount).toInt()
        val availableHeightMm = if (colCount >= 4) 150.0 else 160.0
        val rawRowHeight = minOf(8.0, maxOf(4.8, availableHeightMm / (if (rowsPerCol > 1) rowsPerCol - 1 else 1)))
        val rowHeight = round(rawRowHeight * 100.0) / 100.0

        val colWidthMm = 168.0 / colCount
        val availableChoiceWidth = colWidthMm - (if (colCount >= 4) 12.0 else 14.0)
        val maxSpacing = when {
            colCount >= 4 -> 6.5
            colCount == 3 -> 7.8
            else -> 9.5
        }
        val rawChoiceSpacing = minOf(maxSpacing, maxOf(4.8, availableChoiceWidth / (if (cCount > 1) cCount - 1 else 1)))
        val choiceSpacing = round(rawChoiceSpacing * 100.0) / 100.0

        val colStarts = when (colCount) {
            1 -> listOf(28.0)
            2 -> listOf(26.0, 114.0)
            3 -> listOf(23.0, 81.0, 139.0)
            4 -> listOf(24.0, 66.0, 108.0, 150.0)
            else -> {
                val step = 168.0 / colCount
                (0 until colCount).map { i -> round((22.0 + i * step) * 10.0) / 10.0 }
            }
        }

        val bubbleRadius = if (rowHeight < 6.0 || colCount >= 4) 1.9 else 2.3
        val firstBubbleOffset = if (colCount >= 4) 6.5 else if (rowHeight < 6.0) 7.5 else 9.0

        return buildTemplate(
            templateId = "pom_custom_${qCount}q_${cCount}c_${colCount}col",
            examId = examId,
            examTitle = "Pom Grade Custom ${qCount}Q",
            totalQuestions = qCount,
            choicesCount = cCount,
            numCols = colCount,
            startY = 112.0,
            rowHeight = rowHeight,
            colStarts = colStarts,
            firstBubbleOffset = firstBubbleOffset,
            choiceSpacing = choiceSpacing,
            bubbleRadius = bubbleRadius
        )
    }

    /**
     * Parses and validates JSON exported by Web Template Generator (template_coords_*.json),
     * normalizing choice labels (ก-ฉ / 1-6 / A-F) to canonical "A".."F".
     */
    fun parseAndNormalizeJson(jsonText: String): Result<TemplateModel> {
        return try {
            val parsed = Gson().fromJson(jsonText, TemplateModel::class.java)
                ?: return Result.failure(IllegalArgumentException("ไฟล์ JSON ไม่ถูกต้องหรือว่างเปล่า"))

            val validation = TemplateValidator.validate(parsed)
            if (!validation.isValid) {
                return Result.failure(IllegalArgumentException(validation.errors.joinToString("; ")))
            }

            val normalizedQuestions = parsed.questions.map { q ->
                q.copy(
                    options = q.options.mapIndexed { idx, opt ->
                        val canonical = CANONICAL_CHOICES.getOrElse(idx) { opt.choice }
                        opt.copy(choice = canonical)
                    }
                )
            }

            Result.success(parsed.copy(questions = normalizedQuestions))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildTemplate(
        templateId: String,
        examId: String,
        examTitle: String,
        totalQuestions: Int,
        choicesCount: Int,
        numCols: Int,
        startY: Double,
        rowHeight: Double,
        colStarts: List<Double>,
        firstBubbleOffset: Double,
        choiceSpacing: Double,
        bubbleRadius: Double
    ): TemplateModel {
        val rowsPerCol = ceil(totalQuestions.toDouble() / numCols).toInt()

        val leftBars = (0 until rowsPerCol).map { r ->
            val centerY = startY + r * rowHeight
            TimingBarCoords(
                rowIndex = r,
                xMm = LEFT_BAR_X_MM,
                yMm = centerY - 0.8,
                widthMm = LEFT_BAR_W_MM,
                heightMm = 1.6,
                centerXmm = LEFT_CENTER_X,
                centerYmm = centerY
            )
        }

        val rightBars = (0 until rowsPerCol).map { r ->
            val centerY = startY + r * rowHeight
            TimingBarCoords(
                rowIndex = r,
                xMm = RIGHT_BAR_X_MM,
                yMm = centerY - 0.8,
                widthMm = RIGHT_BAR_W_MM,
                heightMm = 1.6,
                centerXmm = RIGHT_CENTER_X,
                centerYmm = centerY
            )
        }

        // Student ID Matrix matches config.js: START_X=32.0, START_Y=41.0 (+12.0 offset = 53.0), ROW_SPACING=4.8
        val studentIdMatrix = StudentIdMatrix(
            digits = 5,
            columns = (0 until 5).map { c ->
                (0..9).map { d ->
                    BubbleCoords(
                        digit = d,
                        xMm = 32.0 + c * 7.2,
                        yMm = 53.0 + d * 4.8,
                        radiusMm = 2.1
                    )
                }
            }
        )

        val choices = CANONICAL_CHOICES.take(choicesCount.coerceIn(2, 6))
        val questions = (1..totalQuestions).map { q ->
            val colIdx = (q - 1) / rowsPerCol
            val rowInCol = (q - 1) % rowsPerCol
            val rowCenterY = startY + rowInCol * rowHeight
            val colStartX = colStarts.getOrElse(colIdx) { 26.0 }

            QuestionTemplate(
                questionNumber = q,
                rowIndex = rowInCol,
                columnIndex = colIdx,
                options = choices.mapIndexed { cIdx, ch ->
                    val bubbleX = colStartX + firstBubbleOffset + (cIdx * choiceSpacing)
                    val tOffset = (bubbleX - LEFT_CENTER_X) / (RIGHT_CENTER_X - LEFT_CENTER_X)
                    OptionCoords(
                        choice = ch,
                        xMm = bubbleX,
                        yMm = rowCenterY,
                        radiusMm = bubbleRadius,
                        tOffset = tOffset
                    )
                }
            )
        }

        return TemplateModel(
            templateId = templateId,
            version = "6.0.0",
            examId = examId,
            examTitle = examTitle,
            pageSize = PageSize(210.0, 297.0),
            fiducials = FiducialsGroup(
                topLeft = MarkerCoords(12.0, 12.0, 14.0, 14.0),
                topRight = MarkerCoords(190.0, 12.0, 8.0, 8.0),
                bottomRight = MarkerCoords(190.0, 277.0, 8.0, 8.0),
                bottomLeft = MarkerCoords(12.0, 277.0, 8.0, 8.0)
            ),
            timingTracks = TimingTracksGroup(
                leftBars = leftBars,
                rightBars = rightBars
            ),
            studentIdMatrix = studentIdMatrix,
            questions = questions
        )
    }

    /**
     * Adjusts Student ID grid Y-coordinates linearly between TL fiducial center (alpha=0)
     * and Actual Row-0 timing bar Y (alpha=1), compensating for camera tilt/perspective sag.
     */
    fun computeAdjustedStudentIdColumns(
        template: TemplateModel,
        track0: TimingTrackDetector.RowTimingTrack?,
        scaleX: Double,
        scaleY: Double
    ): Pair<List<List<Point>>, Double> {
        val nomBar0 = template.timingTracks.leftBars.firstOrNull()
        val nominalRow0YMm = nomBar0?.centerYmm
            ?: nomBar0?.let { it.yMm + it.heightMm / 2.0 }
            ?: 112.0
        val tlCenterYMm = template.fiducials.topLeft.centerYmm
            ?: (template.fiducials.topLeft.yMm + template.fiducials.topLeft.heightMm / 2.0)

        val deltaRow0Px = if (track0 != null) {
            val actualRow0YPx = 0.80 * track0.pLeft.y + 0.20 * track0.pRight.y
            (actualRow0YPx - nominalRow0YMm * scaleY).coerceIn(-12.0 * scaleY, 12.0 * scaleY)
        } else {
            0.0
        }

        val ySpanMm = (nominalRow0YMm - tlCenterYMm).coerceAtLeast(1.0)
        val cols = template.studentIdMatrix.columns.map { col ->
            col.map { b ->
                val alpha = ((b.yMm - tlCenterYMm) / ySpanMm).coerceIn(0.0, 1.0)
                val adjustedY = (b.yMm * scaleY) + alpha * deltaRow0Px
                Point(b.xMm * scaleX, adjustedY)
            }
        }
        return Pair(cols, deltaRow0Px)
    }
}
