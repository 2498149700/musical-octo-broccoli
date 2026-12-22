package com.example.quizassist.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Dao
interface QuestionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<QuestionEntity>)

    @Query("SELECT COUNT(*) FROM questions")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM questions ORDER BY id DESC LIMIT 50")
    fun observeRecent(): Flow<List<QuestionEntity>>

    @Query("DELETE FROM questions")
    suspend fun clearAll()

    /** 第 1 级：归一化哈希精确匹配 (<1ms) */
    @Query("SELECT * FROM questions WHERE stem_hash = :hash LIMIT 1")
    suspend fun findByHash(hash: String): QuestionEntity?

    /** 兜底检索：当手机系统 SQLite 不支持 FTS5 时自动切换 LIKE 召回 */
    @Query("SELECT * FROM questions WHERE stemClean LIKE '%' || :kw || '%' OR stemRaw LIKE '%' || :kw || '%' LIMIT :limit")
    suspend fun searchFallback(kw: String, limit: Int = 30): List<QuestionEntity>

    /** 全量小库兜底：用于模糊短句匹配 */
    @Query("SELECT * FROM questions LIMIT :limit")
    suspend fun getAllForMatch(limit: Int = 500): List<QuestionEntity>

    /** 第 2 级：FTS5 BM25 召回候选 */
    @RawQuery(observedEntities = [QuestionEntity::class])
    suspend fun searchByFtsRaw(query: SupportSQLiteQuery): List<QuestionEntity>

    suspend fun recallCandidates(ftsMatchQuery: String, limit: Int = 20): List<QuestionEntity> {
        if (ftsMatchQuery.isBlank()) return emptyList()
        val sql = """
            SELECT q.* FROM questions q
            INNER JOIN questions_fts f ON q.id = f.rowid
            WHERE questions_fts MATCH ?
            ORDER BY bm25(questions_fts)
            LIMIT ?
        """.trimIndent()
        return searchByFtsRaw(SimpleSQLiteQuery(sql, arrayOf(ftsMatchQuery, limit)))
    }
}
