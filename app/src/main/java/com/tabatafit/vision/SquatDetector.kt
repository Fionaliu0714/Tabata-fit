package com.tabatafit.vision

import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.acos
import kotlin.math.sqrt

data class SquatDebugInfo(
    val frameCount: Int,
    val phase: String,
    val kneeAngle: Float?,
    val leftValid: Boolean,
    val rightValid: Boolean,
    val leftConfidence: Float,
    val rightConfidence: Float,
    val reason: String
)

/**
 * 深蹲偵測器
 *
 * 原理：
 *   1. 從 ML Kit 取得 33 個關節座標
 *   2. 計算 髖關節-膝關節-踝關節 的夾角
 *   3. 夾角 < 100° → 判定「蹲下」狀態
 *   4. 夾角 > 155° → 判定「站立」狀態
 *   5. 蹲下 → 站立 = 完成一次深蹲
 *
 * 使用左右腿的平均角度，提升準確度
 */
class SquatDetector(
    private val onSquatCompleted: () -> Unit,
    private val onPostureFeedback: (String) -> Unit = {},
    private val onDebugUpdate: (SquatDebugInfo) -> Unit = {}
) : ExerciseDetector {

    companion object {
        const val SQUAT_DOWN_ANGLE = 100f
        const val SQUAT_UP_ANGLE = 155f
        const val MIN_CONFIDENCE = 0.6f
    }

    private enum class SquatPhase { STANDING, SQUATTING }

    private var currentPhase = SquatPhase.STANDING
    private var lastKneeAngle = 180f
    private var frameCount = 0

    override fun processFrame(pose: Pose) {
        frameCount++

        val leftHip = pose.getPoseLandmark(PoseLandmark.LEFT_HIP)
        val leftKnee = pose.getPoseLandmark(PoseLandmark.LEFT_KNEE)
        val leftAnkle = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE)
        val rightHip = pose.getPoseLandmark(PoseLandmark.RIGHT_HIP)
        val rightKnee = pose.getPoseLandmark(PoseLandmark.RIGHT_KNEE)
        val rightAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE)

        val leftConfidence = averageConfidence(leftHip, leftKnee, leftAnkle)
        val rightConfidence = averageConfidence(rightHip, rightKnee, rightAnkle)
        val leftValid = isConfident(leftHip, leftKnee, leftAnkle)
        val rightValid = isConfident(rightHip, rightKnee, rightAnkle)

        if (!leftValid && !rightValid) {
            onDebugUpdate(
                SquatDebugInfo(
                    frameCount = frameCount,
                    phase = currentPhase.name,
                    kneeAngle = null,
                    leftValid = false,
                    rightValid = false,
                    leftConfidence = leftConfidence,
                    rightConfidence = rightConfidence,
                    reason = "髖/膝/踝信心值不足，請讓全身和腳踝完整入鏡"
                )
            )
            return
        }

        val angles = mutableListOf<Float>()
        if (leftValid) angles.add(calculateAngle(leftHip!!, leftKnee!!, leftAnkle!!))
        if (rightValid) angles.add(calculateAngle(rightHip!!, rightKnee!!, rightAnkle!!))
        val kneeAngle = angles.average().toFloat()
        lastKneeAngle = kneeAngle

        val reason = updateSquatPhase(kneeAngle, pose)
        onDebugUpdate(
            SquatDebugInfo(
                frameCount = frameCount,
                phase = currentPhase.name,
                kneeAngle = kneeAngle,
                leftValid = leftValid,
                rightValid = rightValid,
                leftConfidence = leftConfidence,
                rightConfidence = rightConfidence,
                reason = reason
            )
        )
    }

    private fun updateSquatPhase(kneeAngle: Float, pose: Pose): String {
        return when (currentPhase) {
            SquatPhase.STANDING -> {
                if (kneeAngle < SQUAT_DOWN_ANGLE) {
                    currentPhase = SquatPhase.SQUATTING
                    checkPosture(pose)
                    "已進入蹲下狀態，等待站起：角度需 > ${SQUAT_UP_ANGLE.toInt()}°"
                } else {
                    "等待蹲下：膝蓋角度需 < ${SQUAT_DOWN_ANGLE.toInt()}°"
                }
            }
            SquatPhase.SQUATTING -> {
                if (kneeAngle > SQUAT_UP_ANGLE) {
                    currentPhase = SquatPhase.STANDING
                    onSquatCompleted()
                    "完成一次深蹲"
                } else {
                    "等待站起：膝蓋角度需 > ${SQUAT_UP_ANGLE.toInt()}°"
                }
            }
        }
    }

    private fun calculateAngle(a: PoseLandmark, b: PoseLandmark, c: PoseLandmark): Float {
        val ax = a.position.x - b.position.x
        val ay = a.position.y - b.position.y
        val cx = c.position.x - b.position.x
        val cy = c.position.y - b.position.y

        val dot = ax * cx + ay * cy
        val magA = sqrt(ax * ax + ay * ay)
        val magC = sqrt(cx * cx + cy * cy)

        if (magA == 0f || magC == 0f) return 180f

        val cosAngle = (dot / (magA * magC)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cosAngle.toDouble())).toFloat()
    }

    private fun checkPosture(pose: Pose) {
        val leftKnee = pose.getPoseLandmark(PoseLandmark.LEFT_KNEE)
        val leftAnkle = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE)
        val rightKnee = pose.getPoseLandmark(PoseLandmark.RIGHT_KNEE)
        val rightAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE)

        val leftOvershoot = leftKnee != null && leftAnkle != null &&
            (leftKnee.position.x - leftAnkle.position.x) > 30
        val rightOvershoot = rightKnee != null && rightAnkle != null &&
            (rightKnee.position.x - rightAnkle.position.x) > 30

        when {
            leftOvershoot || rightOvershoot -> onPostureFeedback("膝蓋不要超過腳尖")
            lastKneeAngle > 80f -> onPostureFeedback("蹲深一點，角度不夠")
            else -> onPostureFeedback("姿勢良好")
        }
    }

    private fun isConfident(vararg landmarks: PoseLandmark?): Boolean {
        return landmarks.all { it != null && it.inFrameLikelihood >= MIN_CONFIDENCE }
    }

    private fun averageConfidence(vararg landmarks: PoseLandmark?): Float {
        val visible = landmarks.filterNotNull()
        if (visible.isEmpty()) return 0f
        return visible.map { it.inFrameLikelihood }.average().toFloat()
    }

    override fun reset() {
        currentPhase = SquatPhase.STANDING
        lastKneeAngle = 180f
        frameCount = 0
    }

    fun getCurrentAngle(): Float = lastKneeAngle
}
