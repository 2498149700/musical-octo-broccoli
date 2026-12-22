package com.example.quizassist.core.importer

import android.content.Context
import android.net.Uri
import com.example.quizassist.core.matcher.TextNormalizer
import com.example.quizassist.data.local.QuestionEntity
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 专门兼容：
 * 1. Word .docx 单段落软换行（<w:br/>）导致所有题目粘连成一行
 * 2. 考试系统导出卷格式：答案：____   标准答案：__B__   本题得分：__0分__
 * 3. 单选 / 多选（如 CD / AC 自动转选项文本）/ 判断（正确 错误 自动剥离）
 * 4. 题号后紧跟数字（如 "17、3号线..."）以及英文缩写紧贴选项字母（如 "EUMC、25"）
 */
object ExamDocxParser {

    fun importFromUri(context: Context, uri: Uri, bankName: String = "导入题库"): List<QuestionEntity> {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取所选文件")
        if (bytes.size >= 4 &&
            bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()
        ) {
            throw IllegalArgumentException("这是旧版 .doc 格式，请先另存为 .docx 再导入")
        }
        val isZip = bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        val rawText = if (isZip) {
            extractDocxText(ByteArrayInputStream(bytes))
        } else {
            bytes.toString(Charsets.UTF_8)
        }
        return parseExamText(rawText, bankName)
    }

    /** 直接解析 .docx zip 内的 word/document.xml，显式保留 <w:br/> 与 <w:p> 换行 */
    fun extractDocxText(inputStream: InputStream): String {
        val sb = StringBuilder()
        ZipInputStream(inputStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val factory = XmlPullParserFactory.newInstance()
                    val parser = factory.newPullParser()
                    parser.setInput(zis, "UTF-8")
                    var event = parser.eventType
                    var inText = false
                    while (event != XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            XmlPullParser.START_TAG -> when (parser.name) {
                                "w:t", "t" -> inText = true
                                "w:br", "br", "w:cr", "cr" -> sb.append('\n')
                            }
                            XmlPullParser.TEXT -> if (inText) sb.append(parser.text)
                            XmlPullParser.END_TAG -> when (parser.name) {
                                "w:t", "t" -> inText = false
                                "w:p", "p" -> sb.append('\n')
                            }
                        }
                        event = parser.next()
                    }
                    break
                }
                entry = zis.nextEntry
            }
        }
        return sb.toString()
    }

    private fun preSegment(raw: String): String {
        var s = TextNormalizer.toHalfWidth(raw).replace(Regex("\r\n?"), "\n")
        s = s.replace(Regex("([一二三四五六七八九十]+\\s*[、.．]\\s*(?:单选|多选|判断|填空|简答|不定项)[^\n]{0,30}?[）)])"), "\n$1\n")
        s = s.replace(Regex("(答案\\s*:\\s*[_\\s]*标准答案\\s*:\\s*_*[^_\\s\n]+_*\\s*(?:本题得分\\s*:\\s*_*[^_\n]+_*)?)"), "\n$1\n")
        s = s.replace(Regex("(正确\\s{1,8}错误)(?=\\s*(?:\n|答案|标准答案))"), "\n$1\n")
        s = s.replace(Regex("([^\n\\d])(\\d{1,4}\\s*[、.．]\\s*(?=[\u4e00-\u9fa5A-Za-z(“\"《（\\[]))")) { m ->
            val prev = m.groupValues[1]
            val head = m.groupValues[2]
            if (prev.matches(Regex("[)_\n分。?!；;”\"错误正确]$"))) "$prev\n$head" else m.value
        }
        s = s.replace(Regex("(\\(\\s*\\d+(?:\\.\\d+)?\\s*分\\s*\\))"), "$1\n")
        s = s.replace(Regex("([^\nA-Za-z])([A-F]\\s*[、.．:：](?=\\s*[^\\s\n]))"), "$1\n$2")
        s = s.replace(Regex("([A-Z]{2,})([B-F]、)"), "$1\n$2")
        return s
    }

    fun parseExamText(raw: String, bankName: String = "导入题库"): List<QuestionEntity> {
        val segmented = preSegment(raw).trim()
        if (segmented.isEmpty()) return emptyList()

        val startRegex = Regex("(?:^|\n)(?:[一二三四五六七八九十]+\\s*[、.．]\\s*(?:单选|多选|判断|填空)|1\\s*[、.．])")
        val body = startRegex.find(segmented)?.let { segmented.substring(it.range.first).trim() } ?: segmented

        val qStartRe = Regex("^(?:【\\s*(?:单选|多选|判断|填空|简答)[^】]*】\\s*)?(?:第\\s*\\d+\\s*题|\\(\\s*\\d+\\s*\\)|Q\\s*\\d+|\\d{1,4}\\s*(?:[、)）]|[.](?!\\d)))\\s*", RegexOption.IGNORE_CASE)
        val sectionRe = Regex("^[一二三四五六七八九十]+\\s*[、.．]\\s*(单选|多选|判断|填空|简答|不定项)")

        data class Block(val text: String, val sectionType: String)
        val blocks = mutableListOf<Block>()
        val current = mutableListOf<String>()
        var currentSection = ""

        for (rawLine in body.split('\n')) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val sec = sectionRe.find(line)
            if (sec != null && line.length <= 40) {
                if (current.isNotEmpty()) {
                    blocks.add(Block(current.joinToString("\n"), currentSection))
                    current.clear()
                }
                currentSection = when (sec.groupValues[1]) {
                    "单选" -> "单选题"
                    "多选" -> "多选题"
                    "判断" -> "判断题"
                    "填空" -> "填空题"
                    else -> ""
                }
                continue
            }
            if (qStartRe.containsMatchIn(line) && current.isNotEmpty()) {
                blocks.add(Block(current.joinToString("\n"), currentSection))
                current.clear()
            }
            current.add(line)
        }
        if (current.isNotEmpty()) blocks.add(Block(current.joinToString("\n"), currentSection))

        val out = mutableListOf<QuestionEntity>()
        for (blk in blocks) {
            var type = blk.sectionType
            val stemLines = mutableListOf<String>()
            val options = mutableListOf<String>()
            val optMap = LinkedHashMap<String, String>()
            var answerRaw = ""
            var explanation = ""

            for (line in blk.text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }) {
                if (line.matches(Regex("^正确\\s+错误$")) || line.matches(Regex("^错误\\s+正确$"))) {
                    if (type.isEmpty()) type = "判断题"
                    continue
                }
                if (line.matches(Regex("^\\(\\s*\\d+(?:\\.\\d+)?\\s*分\\s*\\)$"))) continue

                val stdAns = Regex("标准答案\\s*:\\s*_*\\s*([A-Fa-f]{1,6}|正确|错误|对|错|√|×|[^_\\s]+)\\s*_*", RegexOption.IGNORE_CASE).find(line)
                if (stdAns != null) {
                    answerRaw = stdAns.groupValues[1].trim()
                    continue
                }

                val ansMatch = Regex("^(?:【|\\[)?\\s*(?:参考答案|正确答案|答案)\\s*(?:】|\\]|:|：)\\s*(.*)$", RegexOption.IGNORE_CASE).find(line)
                if (ansMatch != null) {
                    val v = ansMatch.groupValues[1].replace(Regex("本题得分.*$"), "").replace("_", "").trim()
                    if (v.isNotEmpty()) answerRaw = v
                    continue
                }

                val expMatch = Regex("^(?:【|\\[)?\\s*(?:题目解析|答案解析|解析)\\s*(?:】|\\]|:|：)\\s*(.*)$", RegexOption.IGNORE_CASE).find(line)
                if (expMatch != null) {
                    explanation = expMatch.groupValues[1].trim()
                    continue
                }

                val optMatch = Regex("^([A-Fa-f])[.、．:：)）]\\s*(.+)$").find(line)
                if (optMatch != null) {
                    val key = optMatch.groupValues[1].uppercase()
                    val text = optMatch.groupValues[2].trim()
                    if (text.isNotEmpty()) {
                        optMap[key] = text
                        options.add(text)
                    }
                    continue
                }

                val stemPart = line.replace(qStartRe, "")
                    .replace(Regex("^【[^】]*(?:单选|多选|判断|填空)[^】]*】\\s*"), "")
                    .replace(Regex("\\(\\s*\\d+(?:\\.\\d+)?\\s*分\\s*\\)\\s*$"), "")
                    .trim()
                if (stemPart.isNotEmpty()) stemLines.add(stemPart)
            }

            val stemRaw = stemLines.joinToString(" ").replace(Regex("\\(\\s*\\d+(?:\\.\\d+)?\\s*分\\s*\\)"), "").trim()
            if (stemRaw.isEmpty()) continue

            if (type.isEmpty()) {
                type = when {
                    options.isEmpty() && answerRaw.matches(Regex("^(对|错|正确|错误|√|×|T|F)$", RegexOption.IGNORE_CASE)) -> "判断题"
                    answerRaw.replace(Regex("[,，、\\s]+"), "").matches(Regex("^[A-F]{2,6}$", RegexOption.IGNORE_CASE)) -> "多选题"
                    options.isEmpty() -> "填空题"
                    else -> "单选题"
                }
            }
            if (type == "判断题" && options.isEmpty()) {
                options.add("正确")
                options.add("错误")
            }

            val answerText = resolveAnswer(answerRaw, optMap)
            val clean = TextNormalizer.cleanStem(stemRaw)
            if (clean.isEmpty() || answerText.isEmpty()) continue

            out.add(
                QuestionEntity(
                    type = type,
                    stemRaw = stemRaw,
                    stemClean = clean,
                    stemHash = TextNormalizer.sha256(clean),
                    stemBigram = TextNormalizer.toBigramIndexString(clean),
                    optionsJson = options.joinToString("\n"),
                    answerText = answerText,
                    explanation = explanation,
                    bankName = bankName
                )
            )
        }
        return out
    }

    private fun resolveAnswer(raw: String, optMap: Map<String, String>): String {
        val c = TextNormalizer.toHalfWidth(raw).trim()
        if (c.matches(Regex("^(对|正确|true|t|√|✓|是)$", RegexOption.IGNORE_CASE))) return "正确"
        if (c.matches(Regex("^(错|错误|false|f|×|✗|否)$", RegexOption.IGNORE_CASE))) return "错误"
        val compact = c.replace(Regex("[,，、;；\\s|｜]+"), "").uppercase()
        if (compact.matches(Regex("^[A-F]{1,6}$")) && optMap.isNotEmpty()) {
            val mapped = compact.toCharArray().distinct().mapNotNull { optMap[it.toString()] }
            if (mapped.isNotEmpty()) return mapped.joinToString(" | ")
        }
        return c
    }
}
