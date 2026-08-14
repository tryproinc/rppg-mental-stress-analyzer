package com.example.hrv.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import java.util.concurrent.Executor

@Database(
    entities = [ProfileEntity::class, SessionEntity::class],
    version = 4,
    // Migration(1→2→3)をすでに2回行っており、将来のマイグレーションミスを
    // testMigration等で検証できるよう各バージョンのスキーマをJSONで残す
    // (app/schemas/、build.gradle.ktsのksp room.schemaLocation参照)。
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun sessionDao(): SessionDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "hrv_stress_monitor.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
                .also { INSTANCE = it }
        }

        /**
         * テスト専用。RobolectricはJVMクラスローダーを複数テストメソッド間で使い回すことがあり、
         * このシングルトンが前のテストのDBを握ったままになる(テスト間汚染)ため、各テストの
         * @Beforeで呼んで確実にリセットする。本番コードパスからは呼ばない。
         */
        fun resetForTest() {
            synchronized(this) {
                INSTANCE?.close()
                INSTANCE = null
            }
        }

        /**
         * テスト専用。クエリ/トランザクションを呼び出しスレッドで同期実行するインスタンスを
         * 作ってシングルトンにセットする。既定のRoomは内部の別スレッドプールに処理を投げるため、
         * TestDispatcher(仮想時間)と実スレッドの完了待ちが噛み合わずテストがフレーキーに
         * なる(実際に本移植作業中に踏んだ)。同期実行にすることで[UnconfinedTestDispatcher]
         * との組み合わせで確実に完了してから次のアサーションに進めるようにする。
         */
        fun createSynchronousForTest(context: Context): AppDatabase {
            val immediate = Executor { it.run() }
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "hrv_stress_monitor.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .setQueryExecutor(immediate)
                .setTransactionExecutor(immediate)
                // 同期実行executorだと、Robolectricの単一スレッド上では呼び出しスレッド=
                // メインスレッド扱いになりRoomのメインスレッドガードに引っかかるため許可する
                // (JVMユニットテストでの標準的な回避策)。
                .allowMainThreadQueries()
                .build()
                .also { INSTANCE = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // head_motion フィールド追加 (storage.py の _SESSIONS_MIGRATIONS と同等)。
                // 列名はcamelCase(SessionEntityのプロパティ名そのまま)にすること。
                // Roomはデフォルトでプロパティ名をそのまま列名にする(@ColumnInfo(name=)未指定のため)。
                // 過去にsnake_caseで追加しており、schema v1の既存DBを更新する経路でRoomの
                // スキーマ検証がSessionEntityの期待列名(camelCase)と一致せず失敗する不具合があった
                // (新規インストールはRoomがonCreateで正しい列を直接作るため影響なし)。
                val cols = listOf(
                    "pitchJitterDeg REAL NOT NULL DEFAULT 0",
                    "yawJitterDeg REAL NOT NULL DEFAULT 0",
                    "rollJitterDeg REAL NOT NULL DEFAULT 0",
                    "pitchDriftDeg REAL NOT NULL DEFAULT 0",
                    "yawDriftDeg REAL NOT NULL DEFAULT 0",
                    "rollDriftDeg REAL NOT NULL DEFAULT 0",
                    "stabilityScore REAL NOT NULL DEFAULT 0",
                    "stabilityLevel INTEGER NOT NULL DEFAULT 0",
                    "stabilityLabel TEXT NOT NULL DEFAULT ''",
                )
                cols.forEach { db.execSQL("ALTER TABLE sessions ADD COLUMN $it") }
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // VitalsFusion実機検証済みの信頼度指標(pulseSnr/win_std)を追加。
                db.execSQL("ALTER TABLE sessions ADD COLUMN pulseSnr REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sessions ADD COLUMN hrStdBpm REAL NOT NULL DEFAULT -1")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // 測定前VAS自己評価(元気度/ストレス度/覚醒度)を追加。-1=このバージョンより前の
                // 記録で未記録(SessionEntityのKDoc参照。既定値3と実際の選択"3"を区別するため)。
                db.execSQL("ALTER TABLE sessions ADD COLUMN energyVas INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE sessions ADD COLUMN stressVas INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE sessions ADD COLUMN alertnessVas INTEGER NOT NULL DEFAULT -1")
            }
        }
    }
}
