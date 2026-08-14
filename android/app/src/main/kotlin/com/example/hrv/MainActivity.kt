package com.example.hrv

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.hrv.core.MeasurementConfig
import com.example.hrv.data.SettingsStore
import com.example.hrv.ui.disclaimer.DisclaimerScreen
import com.example.hrv.ui.history.HistoryScreen
import com.example.hrv.ui.home.HomeScreen
import com.example.hrv.ui.license.LicenseScreen
import com.example.hrv.ui.measure.MeasureScreen
import com.example.hrv.ui.result.ResultScreen
import com.example.hrv.ui.settings.SettingsScreen
import kotlinx.coroutines.launch

enum class AppScreen { HOME, MEASURE, RESULT, HISTORY, LICENSE, SETTINGS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface { HrvApp() }
            }
        }
    }
}

@Composable
fun HrvApp() {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val settingsStore = remember { SettingsStore(context) }
    // null = 未読み込み。同期load()はメインスレッドをブロックするため使わないが、
    // 単純にfalseで初期化してLaunchedEffectで上書きすると、既に同意済みの
    // ユーザーでも起動のたびに一瞬だけ免責事項画面がちらつく(読み込み前はfalse
    // 扱いになるため)。この一瞬のちらつきを避けるため、読み込み完了までは
    // 何も描画しない3値状態にする。
    var agreedToDisclaimer by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        agreedToDisclaimer = settingsStore.loadAsync().hasAgreedToDisclaimer
    }

    // 初回起動の免責事項に同意するまで、他のどの画面にも進ませない
    // (医療機器でない旨・研究用参考値である旨・診断への使用禁止を必ず確認させる)。
    when (agreedToDisclaimer) {
        null -> return // 読み込み中は何も描画しない(誤った初期値による画面ちらつき防止)
        false -> {
            DisclaimerScreen(
                onAgree = {
                    agreedToDisclaimer = true
                    scope.launch {
                        settingsStore.saveAsync(settingsStore.loadAsync().copy(hasAgreedToDisclaimer = true))
                    }
                },
                onDecline = { activity?.finish() },
            )
            return
        }
        true -> Unit
    }

    var screen by remember { mutableStateOf(AppScreen.HOME) }
    var orientationLandscape by remember { mutableStateOf(false) }
    val vm: MeasurementViewModel = viewModel()

    // 画面遷移時の向きロック:
    //   HOME → 縦（HomeScreen内でラジオ選択時に即時反映される）
    //   MEASURE → 設定値で固定
    //   RESULT → 変更しない（測定画面と同じ向きを維持）
    LaunchedEffect(screen) {
        when (screen) {
            AppScreen.HOME -> activity?.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            AppScreen.MEASURE -> activity?.requestedOrientation =
                if (orientationLandscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            AppScreen.RESULT -> { /* 現在の向きを維持 */ }
            AppScreen.HISTORY, AppScreen.LICENSE, AppScreen.SETTINGS -> activity?.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    when (screen) {
        AppScreen.HOME -> HomeScreen(
            onStart = { cfg, landscape ->
                orientationLandscape = landscape
                vm.setConfig(cfg)
                screen = AppScreen.MEASURE
            },
            onHistory = { screen = AppScreen.HISTORY },
            onSettings = { screen = AppScreen.SETTINGS },
            onAbout = { screen = AppScreen.LICENSE },
        )
        AppScreen.HISTORY -> HistoryScreen(onBack = { screen = AppScreen.HOME })
        AppScreen.LICENSE -> LicenseScreen(onBack = { screen = AppScreen.HOME })
        AppScreen.SETTINGS -> SettingsScreen(onBack = { screen = AppScreen.HOME })
        AppScreen.MEASURE -> MeasureScreen(
            config = vm.config ?: MeasurementConfig("simple", 60.0, true),
            onDone = { signal, pose ->
                vm.analyze(signal, pose)
                screen = AppScreen.RESULT
            },
            onAbort = {
                vm.reset()
                screen = AppScreen.HOME
            }
        )
        AppScreen.RESULT -> ResultScreen(
            measureState = vm.state,
            onBack = {
                vm.reset()
                screen = AppScreen.HOME
            }
        )
    }
}
