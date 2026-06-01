package com.tabatafit.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark

/**
 * 骨架繪製 View
 *
 * 疊加在 CameraPreview 上方，用半透明的點和線
 * 繪製 ML Kit 偵測到的關節和骨骼，讓使用者能看到
 * 自己的骨架是否被正確偵測。
 *
 * 深蹲重點關節（髖、膝、踝）用亮色標示
 */
class PoseOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var pose: Pose? = null

    // 一般關節點（白色小圓）
    private val dotPaint = Paint().apply {
        color = Color.WHITE
        strokeWidth = 8f
        style = Paint.Style.FILL
        alpha = 180
    }

    // 重點關節點（綠色大圓：髖、膝、踝）
    private val keyDotPaint = Paint().apply {
        color = Color.parseColor("#2ECC71")
        strokeWidth = 12f
        style = Paint.Style.FILL
        alpha = 220
    }

    // 骨骼連線（白色半透明線）
    private val bonePaint = Paint().apply {
        color = Color.WHITE
        strokeWidth = 4f
        style = Paint.Style.STROKE
        alpha = 120
    }

    // 重點骨骼連線（綠色，髖-膝-踝）
    private val keyBonePaint = Paint().apply {
        color = Color.parseColor("#2ECC71")
        strokeWidth = 5f
        style = Paint.Style.STROKE
        alpha = 200
    }

    /** 接收新的 Pose，觸發重繪 */
    fun updatePose(newPose: Pose) {
        pose = newPose
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val currentPose = pose ?: return

        val scaleX = width.toFloat()
        val scaleY = height.toFloat()

        // 繪製所有骨骼連線
        drawBones(canvas, currentPose, scaleX, scaleY)

        // 繪製所有關節點
        drawLandmarks(canvas, currentPose, scaleX, scaleY)
    }

    private fun drawLandmarks(canvas: Canvas, pose: Pose, sx: Float, sy: Float) {
        val keyLandmarks = setOf(
            PoseLandmark.LEFT_HIP,   PoseLandmark.RIGHT_HIP,
            PoseLandmark.LEFT_KNEE,  PoseLandmark.RIGHT_KNEE,
            PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE
        )

        pose.allPoseLandmarks.forEach { landmark ->
            val x = landmark.position.x * sx
            val y = landmark.position.y * sy
            val confidence = landmark.inFrameLikelihood

            if (confidence < 0.5f) return@forEach  // 信心值太低不畫

            val paint = if (landmark.landmarkType in keyLandmarks) keyDotPaint else dotPaint
            val radius = if (landmark.landmarkType in keyLandmarks) 10f else 6f
            canvas.drawCircle(x, y, radius, paint)
        }
    }

    private fun drawBones(canvas: Canvas, pose: Pose, sx: Float, sy: Float) {
        // 定義骨骼連接關係（參考 ML Kit 官方 skeleton）
        val connections = listOf(
            // 軀幹
            Pair(PoseLandmark.LEFT_SHOULDER,  PoseLandmark.RIGHT_SHOULDER),
            Pair(PoseLandmark.LEFT_SHOULDER,  PoseLandmark.LEFT_HIP),
            Pair(PoseLandmark.RIGHT_SHOULDER, PoseLandmark.RIGHT_HIP),
            Pair(PoseLandmark.LEFT_HIP,       PoseLandmark.RIGHT_HIP),
            // 左腿（重點）
            Pair(PoseLandmark.LEFT_HIP,       PoseLandmark.LEFT_KNEE),
            Pair(PoseLandmark.LEFT_KNEE,      PoseLandmark.LEFT_ANKLE),
            // 右腿（重點）
            Pair(PoseLandmark.RIGHT_HIP,      PoseLandmark.RIGHT_KNEE),
            Pair(PoseLandmark.RIGHT_KNEE,     PoseLandmark.RIGHT_ANKLE),
            // 手臂
            Pair(PoseLandmark.LEFT_SHOULDER,  PoseLandmark.LEFT_ELBOW),
            Pair(PoseLandmark.LEFT_ELBOW,     PoseLandmark.LEFT_WRIST),
            Pair(PoseLandmark.RIGHT_SHOULDER, PoseLandmark.RIGHT_ELBOW),
            Pair(PoseLandmark.RIGHT_ELBOW,    PoseLandmark.RIGHT_WRIST),
        )

        val keyConnections = setOf(
            Pair(PoseLandmark.LEFT_HIP,   PoseLandmark.LEFT_KNEE),
            Pair(PoseLandmark.LEFT_KNEE,  PoseLandmark.LEFT_ANKLE),
            Pair(PoseLandmark.RIGHT_HIP,  PoseLandmark.RIGHT_KNEE),
            Pair(PoseLandmark.RIGHT_KNEE, PoseLandmark.RIGHT_ANKLE),
        )

        connections.forEach { (startType, endType) ->
            val start = pose.getPoseLandmark(startType) ?: return@forEach
            val end   = pose.getPoseLandmark(endType)   ?: return@forEach

            if (start.inFrameLikelihood < 0.5f || end.inFrameLikelihood < 0.5f) return@forEach

            val paint = if (Pair(startType, endType) in keyConnections) keyBonePaint else bonePaint

            canvas.drawLine(
                start.position.x * sx, start.position.y * sy,
                end.position.x   * sx, end.position.y   * sy,
                paint
            )
        }
    }
}
