package com.tabatafit.game

import android.os.CountDownTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tabata 計時器
 *
 * 標準 Tabata 規則：
 *   - 動作階段：20 秒
 *   - 休息階段：10 秒
 *   - 總共 8 回合
 *
 * 使用 StateFlow 讓 UI 能響應式更新
 */
class TabataTimer {

    // ── 常數設定 ──────────────────────────────────────────
    companion object {
        const val WORK_DURATION_MS  = 60_000L   // 測試版：動作 60 秒
        const val REST_DURATION_MS  = 10_000L   // 休息 10 秒
        const val TOTAL_ROUNDS      = 8         // 8 回合
    }

    // ── 狀態定義 ──────────────────────────────────────────
    enum class Phase { IDLE, COUNTDOWN, WORK, REST, FINISHED }

    data class TimerState(
        val phase: Phase = Phase.IDLE,
        val currentRound: Int = 0,          // 目前第幾回合（1-based）
        val remainingMs: Long = 0L,         // 剩餘毫秒
        val totalSquats: Int = 0,           // 累計深蹲次數
        val roundSquats: Int = 0            // 本回合深蹲次數
    )

    // ── StateFlow（UI 訂閱用）────────────────────────────
    private val _state = MutableStateFlow(TimerState())
    val state: StateFlow<TimerState> = _state.asStateFlow()

    private var countDownTimer: CountDownTimer? = null
    private var squatCountThisRound = 0
    private var totalSquatCount = 0

    // ── 公開控制函式 ──────────────────────────────────────

    /** 開始 Tabata，先做 3 秒倒數準備 */
    fun start() {
        resetState()
        startCountdown()
    }

    /** 暫停計時器 */
    fun pause() {
        countDownTimer?.cancel()
    }

    /** 繼續目前階段 */
    fun resume() {
        val remaining = _state.value.remainingMs
        when (_state.value.phase) {
            Phase.WORK -> startPhaseTimer(remaining, Phase.WORK)
            Phase.REST -> startPhaseTimer(remaining, Phase.REST)
            else -> {}
        }
    }

    /** 停止並重置 */
    fun stop() {
        countDownTimer?.cancel()
        resetState()
    }

    /** 由 SquatDetector 呼叫：記錄一次深蹲完成 */
    fun onSquatCompleted() {
        if (_state.value.phase != Phase.WORK) return
        squatCountThisRound++
        totalSquatCount++
        _state.value = _state.value.copy(
            roundSquats = squatCountThisRound,
            totalSquats = totalSquatCount
        )
    }

    // ── 私有內部邏輯 ──────────────────────────────────────

    private fun resetState() {
        countDownTimer?.cancel()
        squatCountThisRound = 0
        totalSquatCount = 0
        _state.value = TimerState()
    }

    /** 3 秒準備倒數 */
    private fun startCountdown() {
        _state.value = _state.value.copy(
            phase = Phase.COUNTDOWN,
            currentRound = 0,
            remainingMs = 3_000L
        )
        startPhaseTimer(3_000L, Phase.COUNTDOWN)
    }

    /** 開始動作階段 */
    private fun startWork(round: Int) {
        squatCountThisRound = 0
        _state.value = _state.value.copy(
            phase = Phase.WORK,
            currentRound = round,
            remainingMs = WORK_DURATION_MS,
            roundSquats = 0
        )
        startPhaseTimer(WORK_DURATION_MS, Phase.WORK)
    }

    /** 開始休息階段 */
    private fun startRest(round: Int) {
        _state.value = _state.value.copy(
            phase = Phase.REST,
            currentRound = round,
            remainingMs = REST_DURATION_MS
        )
        startPhaseTimer(REST_DURATION_MS, Phase.REST)
    }

    /**
     * 通用計時器啟動
     * @param durationMs 持續毫秒
     * @param phase 當前階段（決定結束時的下一步）
     */
    private fun startPhaseTimer(durationMs: Long, phase: Phase) {
        countDownTimer?.cancel()
        countDownTimer = object : CountDownTimer(durationMs, 100L) {

            override fun onTick(millisUntilFinished: Long) {
                _state.value = _state.value.copy(remainingMs = millisUntilFinished)
            }

            override fun onFinish() {
                when (phase) {
                    Phase.COUNTDOWN -> {
                        // 準備結束 → 第 1 回合動作
                        startWork(round = 1)
                    }
                    Phase.WORK -> {
                        val round = _state.value.currentRound
                        if (round >= TOTAL_ROUNDS) {
                            // 最後一回合結束
                            _state.value = _state.value.copy(
                                phase = Phase.FINISHED,
                                remainingMs = 0L
                            )
                        } else {
                            startRest(round)
                        }
                    }
                    Phase.REST -> {
                        val nextRound = _state.value.currentRound + 1
                        startWork(nextRound)
                    }
                    else -> {}
                }
            }
        }.start()
    }
}
