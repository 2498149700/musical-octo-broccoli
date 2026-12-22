package com.example.quizassist.data.local

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [QuestionEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun questionDao(): QuestionDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        @Volatile var fts5Available: Boolean = false
            private set

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "quiz_assist.db"
                )
                    .fallbackToDestructiveMigration()
                    .addCallback(Fts5Callback())
                    .build()
                    .also { INSTANCE = it }
            }

        private class Fts5Callback : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                try {
                    db.execSQL("""
                        CREATE VIRTUAL TABLE IF NOT EXISTS questions_fts USING fts5(
                            stem_bigram,
                            content='questions',
                            content_rowid='id',
                            tokenize='unicode61'
                        )
                    """.trimIndent())

                    db.execSQL("""
                        CREATE TRIGGER IF NOT EXISTS questions_ai AFTER INSERT ON questions BEGIN
                            INSERT INTO questions_fts(rowid, stem_bigram)
                            VALUES (new.id, new.stem_bigram);
                        END
                    """.trimIndent())

                    db.execSQL("""
                        CREATE TRIGGER IF NOT EXISTS questions_ad AFTER DELETE ON questions BEGIN
                            INSERT INTO questions_fts(questions_fts, rowid, stem_bigram)
                            VALUES ('delete', old.id, old.stem_bigram);
                        END
                    """.trimIndent())

                    db.execSQL("""
                        CREATE TRIGGER IF NOT EXISTS questions_au AFTER UPDATE ON questions BEGIN
                            INSERT INTO questions_fts(questions_fts, rowid, stem_bigram)
                            VALUES ('delete', old.id, old.stem_bigram);
                            INSERT INTO questions_fts(rowid, stem_bigram)
                            VALUES (new.id, new.stem_bigram);
                        END
                    """.trimIndent())
                    fts5Available = true
                } catch (t: Throwable) {
                    fts5Available = false
                    Log.w("QuizAssistDB", "FTS5 not supported on this device, falling back to LIKE search", t)
                }
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                fts5Available = try {
                    db.query("SELECT 1 FROM questions_fts LIMIT 1").use { true }
                } catch (_: Throwable) {
                    false
                }
            }
        }
    }
}
