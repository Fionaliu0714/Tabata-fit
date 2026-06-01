package com.tabatafit.music

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.tabatafit.game.TabataTimer.Phase

/**
 * 音樂管理器
 *
 * 根據 Tabata 階段自動切換：
 *   - COUNTDOWN → 準備音效
 *   - WORK      → 動作音樂（高 BPM）
 *   - REST      → 休息音效（輕柔提示）
 *   - FINISHED  → 完成音效
 *
 * 音檔放在 assets/music/ 資料夾：
 *   assets/music/work_music.mp3
 *   assets/music/rest_beep.mp3
 *   assets/music/countdown_beep.mp3
 *   assets/music/finish_fanfare.mp3
 */
class MusicManager(private val context: Context) {

    private var workPlayer: ExoPlayer? = null
    private var sfxPlayer: ExoPlayer? = null

    init {
        setupPlayers()
    }

    private fun setupPlayers() {
        // 動作音樂播放器（循環播放）
        workPlayer = ExoPlayer.Builder(context).build().apply {
            repeatMode = ExoPlayer.REPEAT_MODE_ONE
            volume = 0.8f
        }

        // 音效播放器（不循環）
        sfxPlayer = ExoPlayer.Builder(context).build().apply {
            volume = 1.0f
        }
    }

    /**
     * 根據 Tabata 階段切換音樂
     * 在 GameFragment 訂閱 TabataTimer.state 後呼叫
     */
    fun onPhaseChanged(phase: Phase) {
        when (phase) {
            Phase.COUNTDOWN -> {
                stopWorkMusic()
                playSfx("music/countdown_beep.mp3")
            }
            Phase.WORK -> {
                playWorkMusic("music/work_music.mp3")
            }
            Phase.REST -> {
                stopWorkMusic()
                playSfx("music/rest_beep.mp3")
            }
            Phase.FINISHED -> {
                stopWorkMusic()
                playSfx("music/finish_fanfare.mp3")
            }
            Phase.IDLE -> stopAll()
        }
    }

    /** 播放動作背景音樂（循環） */
    private fun playWorkMusic(assetPath: String) {
        try {
            workPlayer?.apply {
                setMediaItem(MediaItem.fromUri("asset:///$assetPath"))
                prepare()
                play()
            }
        } catch (e: Exception) {
            // 找不到音樂檔案時靜默失敗，不影響計時功能
        }
    }

    /** 停止動作音樂 */
    private fun stopWorkMusic() {
        workPlayer?.stop()
    }

    /** 播放一次性音效 */
    private fun playSfx(assetPath: String) {
        try {
            sfxPlayer?.apply {
                setMediaItem(MediaItem.fromUri("asset:///$assetPath"))
                prepare()
                play()
            }
        } catch (e: Exception) {
            // 靜默失敗
        }
    }

    /** 調整音量（0.0 ~ 1.0） */
    fun setVolume(volume: Float) {
        workPlayer?.volume = volume
        sfxPlayer?.volume = volume
    }

    /** 停止所有音樂 */
    fun stopAll() {
        workPlayer?.stop()
        sfxPlayer?.stop()
    }

    /** 釋放資源（在 onDestroy 呼叫） */
    fun release() {
        workPlayer?.release()
        sfxPlayer?.release()
        workPlayer = null
        sfxPlayer = null
    }
}
