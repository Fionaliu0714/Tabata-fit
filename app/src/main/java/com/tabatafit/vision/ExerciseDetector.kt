package com.tabatafit.vision

import com.google.mlkit.vision.pose.Pose

/**
 * 所有動作偵測器共用介面。
 *
 * 先以深蹲為主，之後新增開合跳、弓箭步等動作時可沿用同一條相機分析管線。
 */
interface ExerciseDetector {
    fun processFrame(pose: Pose)
    fun reset()
}
