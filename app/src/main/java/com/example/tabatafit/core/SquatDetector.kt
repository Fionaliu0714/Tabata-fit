package com.tabatafit.core

import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseLandmark
import kotlin.math.acos
import kotlin.math.sqrt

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
    private val onPostureFeedback: (String) -> Unit = {}
) : ExerciseDetector {

    // ── 偵測閾值 ──────────────────────────────────────────
    companion object {
        const val SQUAT_DOWN_ANGLE  = 100f  // 低於此角度 = 蹲下
        const val SQUAT_UP_ANGLE    = 155f  // 高於此角度 = 站立
        const val MIN_CONFIDENCE    = 0.6f  // ML Kit 信心值門檻
    }

    // ── 狀態機 ────────────────────────────────────────────
    private enum class SquatPhase { STANDING, GOING_DOWN, SQUATTING, GOING_UP }
    private var currentPhase = SquatPhase.STANDING

    // ── 姿勢品質追蹤 ──────────────────────────────────────
    private var lastKneeAngle = 180f
    private var frameCount = 0

    /**
     * 每幀呼叫此函式，傳入 ML Kit 的 Pose 物件
     */
    override fun processFrame(pose: Pose) {
        frameCount++

        // 取得左腿三個關節
        val leftHip    = pose.getPoseLandmark(PoseLandmark.LEFT_HIP)
        val leftKnee   = pose.getPoseLandmark(PoseLandmark.LEFT_KNEE)
        val leftAnkle  = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE)

        // 取得右腿三個關節
        val rightHip   = pose.getPoseLandmark(PoseLandmark.RIGHT_HIP)
        val rightKnee  = pose.getPoseLandmark(PoseLandmark.RIGHT_KNEE)
        val rightAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE)

        // 信心值不足時忽略（遮蔽或超出畫面）
        val leftValid  = isConfident(leftHip, leftKnee, leftAnkle)
        val rightValid = isConfident(rightHip, rightKnee, rightAnkle)

        if (!leftValid && !rightValid) return

        // 計算膝蓋角度（取左右平均，若只有一側則用單側）
        val angles = mutableListOf<Float>()
        if (leftValid)  angles.add(calculateAngle(leftHip!!, leftKnee!!, leftAnkle!!))
        if (rightValid) angles.add(calculateAngle(rightHip!!, rightKnee!!, rightAnkle!!))
        val kneeAngle = angles.average().toFloat()

        lastKneeAngle = kneeAngle

        // 狀態機：偵測完整的「蹲下 → 站起」循環
        updateSquatPhase(kneeAngle, pose)
    }

    /**
     * 狀態機更新
     */
    private fun updateSquatPhase(kneeAngle: Float, pose: Pose) {
        when (currentPhase) {
            SquatPhase.STANDING -> {
                if (kneeAngle < SQUAT_DOWN_ANGLE) {
                    currentPhase = SquatPhase.SQUATTING
                    checkPosture(pose)          // 蹲下時檢查姿勢
                }
            }
            SquatPhase.SQUATTING -> {
                if (kneeAngle > SQUAT_UP_ANGLE) {
                    currentPhase = SquatPhase.STANDING
                    onSquatCompleted()           // ✅ 完成一次深蹲！
                }
            }
            // GOING_DOWN / GOING_UP 為未來平滑過渡用（目前簡化為直接判斷）
            else -> {}
        }
    }

    /**
     * 計算三點夾角（B 點為頂點）
     * 使用向量點積公式：cos(θ) = (BA · BC) / (|BA| × |BC|)
     */
    private fun calculateAngle(
        a: PoseLandmark,
        b: PoseLandmark,   // 頂點（膝蓋）
        c: PoseLandmark
    ): Float {
        val ax = a.position.x - b.position.x
        val ay = a.position.y - b.position.y
        val cx = c.position.x - b.position.x
        val cy = c.position.y - b.position.y

        val dot      = ax * cx + ay * cy
        val magA     = sqrt(ax * ax + ay * ay)
        val magC     = sqrt(cx * cx + cy * cy)

        if (magA == 0f || magC == 0f) return 180f

        val cosAngle = (dot / (magA * magC)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cosAngle.toDouble())).toFloat()
    }

    /**
     * 姿勢品質檢查（蹲下時呼叫）
     * 檢查膝蓋是否超過腳尖（前傾過多）
     */
    private fun checkPosture(pose: Pose) {
        val leftKnee   = pose.getPoseLandmark(PoseLandmark.LEFT_KNEE)
        val leftAnkle  = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE)
        val rightKnee  = pose.getPoseLandmark(PoseLandmark.RIGHT_KNEE)
        val rightAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE)

        // 若膝蓋 x 座標超過腳踝 x 超過 30px，提示膝蓋前傾
        val leftOvershoot  = leftKnee  != null && leftAnkle  != null &&
                (leftKnee.position.x - leftAnkle.position.x) > 30
        val rightOvershoot = rightKnee != null && rightAnkle != null &&
                (rightKnee.position.x - rightAnkle.position.x) > 30

        when {
            leftOvershoot || rightOvershoot ->
                onPostureFeedback("⚠️ 膝蓋不要超過腳尖！")
            lastKneeAngle > 80f ->
                onPostureFeedback("💪 蹲深一點，角度不夠！")
            else ->
                onPostureFeedback("✅ 姿勢良好！")
        }
    }

    /**
     * 確認三個關節的 ML Kit 信心值都達到門檻
     */
    private fun isConfident(vararg landmarks: PoseLandmark?): Boolean {
        return landmarks.all { it != null && it.inFrameLikelihood >= MIN_CONFIDENCE }
    }

    /** 重置偵測器狀態（切換回合時使用） */
    override fun reset() {
        currentPhase = SquatPhase.STANDING
        lastKneeAngle = 180f
        frameCount = 0
    }

    /** 取得目前膝蓋角度（供 UI 顯示） */
    fun getCurrentAngle(): Float = lastKneeAngle
}