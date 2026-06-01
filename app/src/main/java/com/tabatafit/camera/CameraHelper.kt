package com.tabatafit.camera

import android.annotation.SuppressLint
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions
import com.tabatafit.vision.ExerciseDetector
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 相機輔助類別
 *
 * 職責：
 *   1. 啟動 CameraX 前鏡頭（使用者面對螢幕做深蹲）
 *   2. 每幀影像送進 ML Kit PoseDetector
 *   3. 偵測結果交給 SquatDetector 處理
 *
 * 使用「STREAM_MODE」以降低延遲（vs 單張 SINGLE_IMAGE_MODE）
 */
class CameraHelper(
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val exerciseDetector: ExerciseDetector,
    private val onPoseOverlay: (com.google.mlkit.vision.pose.Pose) -> Unit = {},
    private val onCameraError: (String) -> Unit = {}
) {

    private lateinit var cameraExecutor: ExecutorService
    private var poseDetector: PoseDetector? = null

    fun startCamera() {
        if (!::cameraExecutor.isInitialized || cameraExecutor.isShutdown) {
            cameraExecutor = Executors.newSingleThreadExecutor()
        }

        // 設定 ML Kit：使用高精度模式（Accurate），適合慢速動作偵測
        val options = AccuratePoseDetectorOptions.Builder()
            .setDetectorMode(AccuratePoseDetectorOptions.STREAM_MODE)   // 影片流模式
            .build()
        poseDetector = PoseDetection.getClient(options)

        // 取得 CameraProvider
        val cameraProviderFuture = ProcessCameraProvider.getInstance(previewView.context)
        cameraProviderFuture.addListener({
            try {
                val cameraProvider = cameraProviderFuture.get()
                bindCamera(cameraProvider)
            } catch (e: Exception) {
                onCameraError("相機初始化失敗：${e.localizedMessage ?: "未知錯誤"}")
            }
        }, ContextCompat.getMainExecutor(previewView.context))
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun bindCamera(cameraProvider: ProcessCameraProvider) {
        // Preview：顯示在 PreviewView
        val preview = Preview.Builder()
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }

        // ImageAnalysis：逐幀送進 ML Kit
        val imageAnalysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)  // 只處理最新幀，避免積壓
            .build()
            .also { analysis ->
                analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                    processImageProxy(imageProxy)
                }
            }

        val selectors = listOf(
            CameraSelector.DEFAULT_FRONT_CAMERA to "前鏡頭",
            CameraSelector.DEFAULT_BACK_CAMERA to "後鏡頭"
        )

        try {
            cameraProvider.unbindAll()
            val availableCamera = selectors.firstOrNull { (selector, _) ->
                try {
                    cameraProvider.hasCamera(selector)
                } catch (_: Exception) {
                    false
                }
            }

            if (availableCamera == null) {
                onCameraError("找不到可用鏡頭，請檢查 emulator camera 設定或改用實體手機")
                return
            }

            val (cameraSelector, cameraName) = availableCamera
            cameraProvider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, imageAnalysis)

            if (cameraName != "前鏡頭") {
                onCameraError("前鏡頭不可用，已改用後鏡頭")
            }
        } catch (e: Exception) {
            onCameraError("相機啟動失敗：${e.localizedMessage ?: "未知錯誤"}")
        }
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun processImageProxy(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image ?: run {
            imageProxy.close()
            return
        }

        val inputImage = InputImage.fromMediaImage(
            mediaImage,
            imageProxy.imageInfo.rotationDegrees
        )

        poseDetector?.process(inputImage)
            ?.addOnSuccessListener { pose ->
                // 傳給 SquatDetector 分析角度
                exerciseDetector.processFrame(pose)
                // 傳給 UI 繪製骨架 overlay
                onPoseOverlay(pose)
            }
            ?.addOnCompleteListener {
                // 必須關閉，否則 CameraX 會停止輸入新幀
                imageProxy.close()
            }
    }

    /** 停止相機（在 onDestroy 呼叫） */
    fun shutdown() {
        poseDetector?.close()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
    }
}
