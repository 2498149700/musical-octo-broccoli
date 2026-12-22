package com.example.quizassist.core.matcher

import com.example.quizassist.data.local.AppDatabase
import com.example.quizassist.data.local.QuestionDao
import com.example.quizassist.data.local.QuestionEntity
import kotlin.math.max
import kotlin.math.min

enum class MatchLevel { L1_HASH, L2_FTS_FUZZY, MISS }

data class MatchResult(
    val level: MatchLevel,
    val question: QuestionEntity?,
    val score: Float,
    val elapsedMs: Long
)

class QuestionMatcher(private val dao: QuestionDao) {

    suspend fun match(rawText: String, minScore: Float = 0.55f): MatchResult {
        val startNs = System.nanoTime()
        val clean = TextNormalizer.cleanStem(rawText)
        if (clean.length < 2) {
            return MatchResult(MatchLevel.MISS, null, 0f, elapsedMs(startNs))
        }

        // 第 1 级：SHA-256 哈希精确匹配 (<1ms)
        val hash = TextNormalizer.sha256(clean)
        dao.findByHash(hash)?.let { hit ->
            return MatchResult(MatchLevel.L1_HASH, hit, 1.0f, elapsedMs(startNs))
        }

        // 第 2 级：FTS5 BM25 召回 Top 20（若机型不支持 FTS5，自动回退 LIKE / 模糊召回）
        var candidates: List<QuestionEntity> = if (AppDatabase.fts5Available) {
            val ftsQuery = TextNormalizer.buildFtsQuery(clean)
            runCatching { dao.recallCandidates(ftsQuery, 20) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        if (candidates.isEmpty()) {
            val kw = clean.take(8)
            candidates = runCatching { dao.searchFallback(kw, 30) }.getOrDefault(emptyList())
        }
        if (candidates.isEmpty()) {
            candidates = runCatching { dao.getAllForMatch(500) }.getOrDefault(emptyList())
        }

        // 第 3 级：编辑距离相似度精排
        var best: QuestionEntity? = null
        var bestScore = 0f
        for (c in candidates) {
            val s = similarity(clean, c.stemClean)
            if (s > bestScore) {
                bestScore = s
                best = c
            }
        }

        return if (best != null && bestScore >= minScore) {
            MatchResult(MatchLevel.L2_FTS_FUZZY, best, bestScore, elapsedMs(startNs))
        } else {
            MatchResult(MatchLevel.MISS, best, bestScore, elapsedMs(startNs))
        }
    }

    private fun similarity(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        val dist = levenshtein(a, b)
        val maxLen = max(a.length, b.length)
        return (1f - dist.toFloat() / maxLen.toFloat()).coerceIn(0f, 1f)
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
