package com.tabatafit.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.tabatafit.camera.CameraHelper
import com.tabatafit.databinding.FragmentGameBinding
import com.tabatafit.game.TabataTimer
import com.tabatafit.game.TabataTimer.Phase
import com.tabatafit.music.MusicManager
import com.tabatafit.vision.ExerciseDetector
import com.tabatafit.vision.SquatDebugInfo
import com.tabatafit.vision.SquatDetector
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 遊戲主畫面
 *
 * 負責：
 *   1. 請求相機權限
 *   2. 啟動 CameraHelper（相機 + ML Kit）
 *   3. 訂閱 TabataTimer.state 更新 UI
 *   4. 根據階段切換 MusicManager
 */
class GameFragment : Fragment() {

    companion object {
        private const val TAG = "SquatDebug"
    }

    private var _binding: FragmentGameBinding? = null
    private val binding get() = _binding!!

    // 核心元件
    private lateinit var tabataTimer: TabataTimer
    private lateinit var musicManager: MusicManager
    private lateinit var exerciseDetector: ExerciseDetector
    private lateinit var cameraHelper: CameraHelper
    private var latestPostureFeedback = "等待姿勢資料"
    private var lastDebugUiUpdateMs = 0L

    // ── 相機權限請求 ──────────────────────────────────────
    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) initCamera()
        else Toast.makeText(context, "需要相機權限才能偵測動作", Toast.LENGTH_LONG).show()
    }

    // ── Fragment 生命週期 ──────────────────────────────────

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGameBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // 初始化核心物件
        tabataTimer  = TabataTimer()
        musicManager = MusicManager(requireContext())

        exerciseDetector = SquatDetector(
            onSquatCompleted = {
                // 深蹲完成：通知 Timer 計次
                tabataTimer.onSquatCompleted()
                // UI 動畫反饋（主執行緒）
                requireActivity().runOnUiThread {
                    binding.squatCountText.animate().scaleX(1.3f).scaleY(1.3f)
                        .setDuration(100)
                        .withEndAction {
                            binding.squatCountText.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                        }.start()
                }
            },
            onPostureFeedback = { feedback ->
                latestPostureFeedback = feedback
            },
            onDebugUpdate = { debugInfo ->
                updateSquatDebug(debugInfo)
            }
        )

        setupButtons()
        observeTimerState()
        checkCameraPermission()
    }

    // ── UI 綁定 ───────────────────────────────────────────

    private fun setupButtons() {
        binding.btnStart.setOnClickListener {
            tabataTimer.start()
            binding.btnStart.visibility  = View.GONE
            binding.btnPause.visibility  = View.VISIBLE
            binding.btnStop.visibility   = View.VISIBLE
        }

        binding.btnPause.setOnClickListener {
            if (binding.btnPause.text == "暫停") {
                tabataTimer.pause()
                musicManager.stopAll()
                binding.btnPause.text = "繼續"
            } else {
                tabataTimer.resume()
                binding.btnPause.text = "暫停"
            }
        }

        binding.btnStop.setOnClickListener {
            tabataTimer.stop()
            musicManager.stopAll()
            resetUI()
        }
    }

    /**
     * 訂閱 TabataTimer 狀態流，更新所有 UI 元素
     */
    private fun observeTimerState() {
        viewLifecycleOwner.lifecycleScope.launch {
            tabataTimer.state.collect { state ->
                updateTimerUI(state)
            }
        }

        // 只在 Phase 改變時切換音樂（避免每幀都觸發）
        viewLifecycleOwner.lifecycleScope.launch {
            tabataTimer.state
                .map { it.phase }
                .distinctUntilChanged()
                .collect { phase ->
                    musicManager.onPhaseChanged(phase)
                    updatePhaseUI(phase)
                }
        }
    }

    private fun updateTimerUI(state: TabataTimer.TimerState) {
        val seconds = (state.remainingMs / 1000L).toInt()

        // 倒數數字
        binding.timerText.text = seconds.toString()

        // 回合進度
        binding.roundText.text = when (state.phase) {
            Phase.COUNTDOWN -> "準備中"
            Phase.FINISHED  -> "完成！"
            else -> "第 ${state.currentRound} / ${TabataTimer.TOTAL_ROUNDS} 回合"
        }

        // 深蹲次數
        binding.squatCountText.text = "本回合：${state.roundSquats} 下"
        binding.totalSquatText.text  = "總計：${state.totalSquats} 下"

        // 完成畫面
        if (state.phase == Phase.FINISHED) showFinishScreen(state)
    }

    private fun updatePhaseUI(phase: Phase) {
        val (bg, label) = when (phase) {
            Phase.WORK      -> Pair(0xFF2ECC71.toInt(), "動作！")
            Phase.REST      -> Pair(0xFF3498DB.toInt(), "休息")
            Phase.COUNTDOWN -> Pair(0xFFF39C12.toInt(), "準備！")
            Phase.FINISHED  -> Pair(0xFF9B59B6.toInt(), "完成！")
            Phase.IDLE      -> Pair(0xFF2C3E50.toInt(), "")
        }
        binding.phaseBackground.setBackgroundColor(bg)
        binding.phaseLabel.text = label
    }

    private fun showFinishScreen(state: TabataTimer.TimerState) {
        binding.btnStart.visibility  = View.VISIBLE
        binding.btnStart.text        = "再來一次"
        binding.btnPause.visibility  = View.GONE
        binding.btnStop.visibility   = View.GONE
        binding.finishOverlay.visibility = View.VISIBLE
        binding.finishScoreText.text = "本次完成 ${state.totalSquats} 下深蹲 🎉"
    }

    private fun resetUI() {
        binding.btnStart.visibility   = View.VISIBLE
        binding.btnStart.text         = "開始"
        binding.btnPause.visibility   = View.GONE
        binding.btnStop.visibility    = View.GONE
        binding.finishOverlay.visibility = View.GONE
        binding.timerText.text        = "20"
        binding.roundText.text        = "第 0 / 8 回合"
        binding.squatCountText.text   = "本回合：0 下"
        binding.totalSquatText.text   = "總計：0 下"
        binding.phaseLabel.text       = ""
    }

    private fun updateSquatDebug(info: SquatDebugInfo) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDebugUiUpdateMs < 250L) return
        lastDebugUiUpdateMs = now

        val angleText = info.kneeAngle?.let { "%.1f°".format(it) } ?: "--"
        val debugText = """
            $latestPostureFeedback
            angle=$angleText phase=${info.phase}
            L=${info.leftValid}(${formatConfidence(info.leftConfidence)}) R=${info.rightValid}(${formatConfidence(info.rightConfidence)})
            ${info.reason}
        """.trimIndent()

        Log.d(TAG, "frame=${info.frameCount} $debugText")
        requireActivity().runOnUiThread {
            binding.postureText.text = debugText
        }
    }

    private fun formatConfidence(value: Float): String {
        return "%.2f".format(value)
    }

    // ── 相機初始化 ────────────────────────────────────────

    private fun checkCameraPermission() {
        when {
            ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED -> initCamera()
            else -> cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun initCamera() {
        binding.postureText.text = "相機啟動中..."
        cameraHelper = CameraHelper(
            lifecycleOwner = viewLifecycleOwner,
            previewView    = binding.cameraPreview,
            exerciseDetector = exerciseDetector,
            onPoseOverlay  = { pose ->
                // 將骨架傳給 OverlayView 繪製（需搭配 PoseOverlayView）
                requireActivity().runOnUiThread {
                    binding.poseOverlay.updatePose(pose)
                }
            },
            onCameraError = { message ->
                requireActivity().runOnUiThread {
                    binding.postureText.text = message
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
                }
            }
        )
        cameraHelper.startCamera()
    }

    // ── 生命週期清理 ──────────────────────────────────────

    override fun onDestroyView() {
        super.onDestroyView()
        tabataTimer.stop()
        musicManager.release()
        if (::cameraHelper.isInitialized) cameraHelper.shutdown()
        _binding = null
    }
}
