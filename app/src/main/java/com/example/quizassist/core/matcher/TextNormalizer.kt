package com.example.quizassist.core.matcher

import java.security.MessageDigest

object TextNormalizer {

    fun toHalfWidth(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when {
                ch == '\u200B' || ch == '\u200C' || ch == '\u200D' || ch == '\uFEFF' -> Unit
                ch == '\u00A0' || ch == '　' -> sb.append(' ')
                ch.code in 0xFF01..0xFF5E -> sb.append((ch.code - 0xFEE0).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** 清洗题干：去题号、去分值标签、统一标点大小写 */
    fun cleanStem(raw: String): String {
        return toHalfWidth(raw)
            .lowercase()
            .replace(Regex("^\\s*(?:第?\\d+[.、)）\\s]+|【[^】]+】|\\[[^\\]]+\\])"), "")
            .replace(Regex("\\(\\s*\\d+(?:\\.\\d+)?\\s*分\\s*\\)"), "")
            .replace(Regex("[^\u4e00-\u9fa5a-z0-9]"), "")
    }

    /** 中文二元切词（供 SQLite FTS5 索引与召回） */
    fun makeBigrams(cleanText: String): List<String> {
        if (cleanText.isEmpty()) return emptyList()
        if (cleanText.length == 1) return listOf(cleanText)
        val set = LinkedHashSet<String>()
        for (i in 0 until cleanText.length - 1) {
            set.add(cleanText.substring(i, i + 2))
        }
        return set.toList()
    }

    fun toBigramIndexString(cleanText: String): String =
        makeBigrams(cleanText).joinToString(" ")

    /** 构造 FTS5 OR 查询表达式（限制前 16 个关键 bigram 保证极速响应） */
    fun buildFtsQuery(cleanText: String): String {
        val grams = makeBigrams(cleanText).take(16)
        return grams.joinToString(" OR ") { "\"$it\"" }
    }

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
