package com.example.hrv

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.hrv.core.MeasurementConfig
import com.example.hrv.core.MeasurementRecord
import com.example.hrv.core.runMeasurement
import com.example.hrv.data.AppDatabase
import com.example.hrv.data.SessionRepository
import com.example.hrv.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class MeasureState {
    object Idle : MeasureState()
    object Analyzing : MeasureState()
    data class Done(val record: MeasurementRecord) : MeasureState()
    data class Error(val message: String) : MeasureState()
}

class MeasurementViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    private val repo = SessionRepository(db)
    private val settingsStore = SettingsStore(app)

    private val _state = MutableStateFlow<MeasureState>(MeasureState.Idle)
    val state: StateFlow<MeasureState> = _state

    var config: MeasurementConfig? = null
        private set

    fun setConfig(cfg: MeasurementConfig) {
        config = cfg
        _state.value = MeasureState.Idle
    }

    fun analyze(signal: List<DoubleArray>, poseSignal: List<DoubleArray>) {
        val cfg = config ?: return
        _state.value = MeasureState.Analyzing
        viewModelScope.launch {
            try {
                val history = if (!cfg.isGuest && cfg.driverId != null)
                    repo.getHistory(cfg.driverId!!)
                else emptyList()

                val record = withContext(Dispatchers.Default) {
                    runMeasurement(signal, cfg, poseSignal, history)
                }

                // 生データ診断: FFTピークが心拍か体動ノイズかをオフライン解析するため
                // 生RGB信号・pose信号・解析結果を外部ファイルに書き出す。
                // 既定OFFの設定でゲートする(生体由来のデータを無条件に端末へ残さないため、
                // 設定画面でONにした場合のみ書き出す)。
                if (settingsStore.loadAsync().saveDebugCsv) {
                    withContext(Dispatchers.IO) { exportDebug(signal, poseSignal, record) }
                }

                if (!cfg.isGuest) {
                    repo.saveSession(record)
                }
                _state.value = MeasureState.Done(record)
            } catch (e: Exception) {
                _state.value = MeasureState.Error(e.message ?: "解析エラー")
            }
        }
    }

    fun reset() {
        _state.value = MeasureState.Idle
        config = null
    }

    /**
     * 生データ診断出力。<外部ストレージ>/Android/data/com.example.hrv/files/hrv_debug/ に
     * session_<日時>.csv を書き出す。生RGB信号（リサンプル前）と解析結果ヘッダを含む。
     * これをPC側で解析し、FFTピークが真の心拍か低周波アーティファクトかを特定する。
     */
    private fun exportDebug(
        signal: List<DoubleArray>,
        poseSignal: List<DoubleArray>,
        record: MeasurementRecord,
    ) {
        try {
            val dir = File(getApplication<Application>().getExternalFilesDir(null), "hrv_debug")
            dir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val f = File(dir, "session_$stamp.csv")
            f.bufferedWriter().use { w ->
                w.write("# HRV-Stress-Monitor debug dump\n")
                w.write("# mode=${record.mode} used_sec=${record.usedSec} fps_eff=${record.fpsEffective}\n")
                w.write("# hr_bpm=${record.hrBpm} snr_db=${record.snrDb} beat_count=${record.beatCount}\n")
                w.write("# rmssd_ms=${record.rmssdMs} sdnn_ms=${record.sdnnMs} pnn50=${record.pnn50Pct} lf_hf=${record.lfHf}\n")
                w.write("# notes=${record.notes}\n")
                w.write("# --- SIGNAL (raw, pre-resample): t,r,g,b,roi_valid ---\n")
                w.write("SIGNAL,t,r,g,b,roi_valid\n")
                for (row in signal) {
                    w.write("SIGNAL," + row.joinToString(",") + "\n")
                }
                w.write("# --- POSE: t,noseX,noseY,pitch,yaw,roll,pose_valid ---\n")
                w.write("POSE,t,noseX,noseY,pitch,yaw,roll,pose_valid\n")
                for (row in poseSignal) {
                    w.write("POSE," + row.joinToString(",") + "\n")
                }
            }
            Log.i("HrvDebug", "生データ出力: ${f.absolutePath} (signal=${signal.size}行)")
        } catch (e: Exception) {
            Log.w("HrvDebug", "生データ出力に失敗: ${e.message}")
        }
    }
}
