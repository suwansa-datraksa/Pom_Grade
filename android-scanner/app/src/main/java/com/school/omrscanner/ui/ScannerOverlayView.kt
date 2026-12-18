package com.school.omrscanner.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

/**
 * Custom overlay HUD view for OMR sheet scanning.
 * Draws guide frame, live detected 4-corner fiducial quadrilateral when locked,
 * and scanning status prompts.
 *
 * Pom Grade - จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class ScannerOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class State {
        SEARCHING,
        FIDUCIALS_FOUND,
        PROCESSING,
        SUCCESS
    }

    private var currentState: State = State.SEARCHING
    private var detectedQuadNorm: List<PointF>? = null
    private var detectedImgW: Int = 0
    private var detectedImgH: Int = 0

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#94A3B8")
    }

    private val tlMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#F59E0B")
    }

    private val liveQuadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#22C55E")
    }

    private val liveTlDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#22C55E")
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 34f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(4f, 2f, 2f, Color.BLACK)
    }

    fun setState(state: State) {
        if (currentState != state) {
            currentState = state
            when (state) {
                State.SEARCHING -> {
                    guidePaint.color = Color.parseColor("#94A3B8")
                    tlMarkerPaint.color = Color.parseColor("#F59E0B")
                }
                State.FIDUCIALS_FOUND -> {
                    guidePaint.color = Color.parseColor("#22C55E")
                    tlMarkerPaint.color = Color.parseColor("#22C55E")
                }
                State.PROCESSING -> {
                    guidePaint.color = Color.parseColor("#8B5CF6")
                }
                State.SUCCESS -> {
                    guidePaint.color = Color.parseColor("#10B981")
                    tlMarkerPaint.color = Color.parseColor("#10B981")
                }
            }
            invalidate()
        }
    }

    fun setDetectedQuad(
        normalizedCorners: List<org.opencv.core.Point>?,
        imageWidth: Int = 0,
        imageHeight: Int = 0
    ) {
        if (normalizedCorners != null && normalizedCorners.size == 4) {
            detectedQuadNorm = normalizedCorners.map { p -> PointF(p.x.toFloat(), p.y.toFloat()) }
            detectedImgW = imageWidth
            detectedImgH = imageHeight
        } else {
            detectedQuadNorm = null
            detectedImgW = 0
            detectedImgH = 0
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        // Compute outer target guide box
        val marginH = w * 0.08f
        val sheetW = w - (marginH * 2f)
        val sheetH = (sheetW * 1.414f).coerceAtMost(h * 0.72f)

        val top = ((h - sheetH) / 2f).coerceAtLeast(110f)
        val bottom = top + sheetH
        val left = marginH
        val right = left + sheetW

        // 1. Draw outer guide frame
        canvas.drawRect(left, top, right, bottom, guidePaint)

        // 2. Draw Corner Marker guide brackets
        val tlSize = 54f
        val cornerSize = 38f
        canvas.drawRect(left, top, left + tlSize, top + tlSize, tlMarkerPaint)
        canvas.drawText("TL", left + tlSize / 2f, top + tlSize - 12f, textPaint)
        canvas.drawRect(right - cornerSize, top, right, top + cornerSize, guidePaint)
        canvas.drawRect(right - cornerSize, bottom - cornerSize, right, bottom, guidePaint)
        canvas.drawRect(left, bottom - cornerSize, left + cornerSize, bottom, guidePaint)

        // 3. Draw live detected fiducial quadrilateral if locked (mapped via PreviewView fillCenter math)
        val quad = detectedQuadNorm
        if (quad != null && quad.size == 4 && currentState != State.SEARCHING) {
            val imgW = if (detectedImgW > 0) detectedImgW.toFloat() else w
            val imgH = if (detectedImgH > 0) detectedImgH.toFloat() else h
            val scale = maxOf(w / imgW, h / imgH)
            val offsetX = (w - imgW * scale) / 2f
            val offsetY = (h - imgH * scale) / 2f
            fun mapX(nx: Float): Float = (nx * imgW) * scale + offsetX
            fun mapY(ny: Float): Float = (ny * imgH) * scale + offsetY

            val path = Path().apply {
                moveTo(mapX(quad[0].x), mapY(quad[0].y))
                lineTo(mapX(quad[1].x), mapY(quad[1].y))
                lineTo(mapX(quad[2].x), mapY(quad[2].y))
                lineTo(mapX(quad[3].x), mapY(quad[3].y))
                close()
            }
            canvas.drawPath(path, liveQuadPaint)
            canvas.drawCircle(mapX(quad[0].x), mapY(quad[0].y), 16f, liveTlDotPaint)
            canvas.drawCircle(mapX(quad[1].x), mapY(quad[1].y), 10f, liveTlDotPaint)
            canvas.drawCircle(mapX(quad[2].x), mapY(quad[2].y), 10f, liveTlDotPaint)
            canvas.drawCircle(mapX(quad[3].x), mapY(quad[3].y), 10f, liveTlDotPaint)
        }

        // 4. Draw hint above guide frame
        val hint = when (currentState) {
            State.SEARCHING -> "วางกระดาษให้เห็นสี่เหลี่ยมดำทั้ง 4 มุม (เอียงได้) แล้วกดถ่าย"
            State.FIDUCIALS_FOUND -> "✓ พบจุดมุมครบ 4 จุด — กดปุ่มถ่ายด้านล่างได้เลย!"
            State.PROCESSING -> "กำลังวิเคราะห์แถบ Timing Tracks และคำนวณคะแนน…"
            State.SUCCESS -> "✓ ตรวจและบันทึกคะแนนเรียบร้อย!"
        }
        canvas.drawText(hint, w / 2f, (top - 20f).coerceAtLeast(140f), textPaint)
    }
}
