package com.example.quizassist.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "questions",
    indices = [Index(value = ["stem_hash"], unique = true)]
)
data class QuestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,                       // 单选题 / 多选题 / 判断题 / 填空题
    val stemRaw: String,
    val stemClean: String,
    @ColumnInfo(name = "stem_hash")
    val stemHash: String,
    @ColumnInfo(name = "stem_bigram")
    val stemBigram: String,
    val optionsJson: String,                // JSON 数组文本（用 
 分隔或标准 JSON）
    val answerText: String,                 // 正确答案文本（抗选项乱序）
    val explanation: String = "",
    val bankName: String = "默认题库"
)
