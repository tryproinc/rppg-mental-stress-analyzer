import com.android.build.api.variant.impl.VariantOutputImpl
import java.text.SimpleDateFormat
import java.util.Date

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("com.google.devtools.ksp") version "2.0.21-1.0.28"
}

/**
 * 「今開いているアプリが正しいビルドか分からない」問題への対処。
 * versionName/versionCodeは手動更新を忘れがちなため、ビルド時のgitコミットハッシュと
 * 日時を自動でBuildConfigに埋め込み、実機で確認できるようにする(HomeScreen/LicenseScreen)。
 * gitが使えない環境(配布物からの再ビルド等)でもビルド自体は失敗させない。
 */
fun gitShortHash(): String = try {
    val process = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
        .directory(rootProject.projectDir.parentFile) // android/ の親 = リポジトリルート
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().readText().trim()
    if (process.waitFor() == 0 && output.isNotEmpty()) output else "unknown"
} catch (e: Exception) {
    "unknown"
}

val buildTimeStr: String = SimpleDateFormat("yyyy-MM-dd HH:mm").format(Date())

android {
    namespace = "com.example.hrv"
    compileSdk = 35

    defaultConfig {
        // com.example.*はGoogle Playが公開を拒否するプレースホルダーIDのため実ドメイン由来に変更。
        // namespace(Kotlinパッケージ構造)は変更しない — applicationIdとnamespaceは独立した値であり、
        // 既存のcom.example.hrvパッケージ配下のソースを移動する必要はない。
        // 注意: applicationId変更によりAndroidからは「別アプリ」として扱われるため、
        // 旧ID(com.example.hrv)での既存インストール・Room DBとの互換性は無い(新規インストール扱い)。
        applicationId = "jp.co.trypro.rppgms"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        buildConfigField("String", "GIT_SHA", "\"${gitShortHash()}\"")
        buildConfigField("String", "BUILD_TIME", "\"$buildTimeStr\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Robolectric(AndroidViewModel/Room等Android依存コードの:appユニットテスト)が
    // マニフェスト・リソースを読むために必要。
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.15"
    }
}

// AppDatabaseのexportSchema=trueと対応。バージョン間の実際のRoomスキーマをJSONで
// app/schemas/に残し、将来のMigration追加時にtestMigration等で検証できるようにする。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// 出力APKのファイル名をrppg-msa.apkに固定する(既定のapp-debug.apk等から変更)。
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            if (output is VariantOutputImpl) {
                output.outputFileName.set("rppg-msa.apk")
            }
        }
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // CameraX
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)

    // MediaPipe Tasks
    implementation(libs.mediapipe.tasks.vision)

    // OpenCV
    implementation(libs.opencv)

    // Coroutines
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.core)

    // Lifecycle ViewModel Compose
    implementation(libs.lifecycle.viewmodel.compose)

    // Gson (AppSettings JSON serialization)
    implementation(libs.gson)

    // 研究送信用CSVのパスワード付きZip暗号化
    implementation(libs.zip4j)

    testImplementation(libs.junit)
    // Robolectric: AndroidViewModel/Room等Android依存コードをエミュレータ無しでJVM上検証する
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.coroutines.test)
}
