package com.example.hrv.ui.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.hrv.data.AppDatabase
import com.example.hrv.data.CsvExporter
import com.example.hrv.data.ProfileEntity
import com.example.hrv.data.ResearchExporter
import com.example.hrv.data.SessionEntity
import com.example.hrv.data.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HistoryViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    private val repo = SessionRepository(db)

    private val _profiles = MutableStateFlow<List<ProfileEntity>>(emptyList())
    val profiles: StateFlow<List<ProfileEntity>> = _profiles

    private val _selectedDriverId = MutableStateFlow<String?>(null)
    val selectedDriverId: StateFlow<String?> = _selectedDriverId

    private val _sessions = MutableStateFlow<List<SessionEntity>>(emptyList())
    val sessions: StateFlow<List<SessionEntity>> = _sessions

    init {
        viewModelScope.launch {
            val list = repo.getAllProfiles()
            _profiles.value = list
            list.firstOrNull()?.let { selectDriver(it.driverId) }
        }
    }

    fun selectDriver(driverId: String) {
        _selectedDriverId.value = driverId
        viewModelScope.launch {
            _sessions.value = repo.getRecentSessions(driverId, limit = 200)
        }
    }

    /** 履歴1件を削除し、表示中の一覧を更新する。 */
    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            repo.deleteSession(sessionId)
            _selectedDriverId.value?.let { selectDriver(it) }
        }
    }

    /**
     * 選択中ドライバーの記録を全削除する。プロフィールごと消えるため、
     * ドライバー一覧・選択状態も再取得して整合させる。
     */
    fun deleteAllForSelectedDriver() {
        val driverId = _selectedDriverId.value ?: return
        viewModelScope.launch {
            repo.deleteAllForDriver(driverId)
            val list = repo.getAllProfiles()
            _profiles.value = list
            val next = list.firstOrNull()?.driverId
            _selectedDriverId.value = next
            _sessions.value = if (next != null) repo.getRecentSessions(next, limit = 200) else emptyList()
        }
    }

    /** 現在表示中のセッション一覧をCSVに書き出す。完了後[onReady]をメインスレッドで呼ぶ。 */
    fun exportCsv(onReady: (File) -> Unit) {
        val toExport = _sessions.value
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                CsvExporter.writeSessions(getApplication(), toExport)
            }
            onReady(file)
        }
    }

    /**
     * 現在表示中のセッション一覧を、年齢・性別・コメントを付加したパスワード付きZip
     * (研究送信用)に書き出す。完了後[onReady]をメインスレッドで呼ぶ。
     */
    fun exportResearchZip(
        ageText: String,
        genderLabel: String,
        commentText: String,
        onReady: (File) -> Unit,
    ) {
        val toExport = _sessions.value
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                ResearchExporter.writeEncryptedCsv(getApplication(), toExport, ageText, genderLabel, commentText)
            }
            onReady(file)
        }
    }
}
