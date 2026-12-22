package com.example.quizassist.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.quizassist.QuizAssistApp
import com.example.quizassist.core.importer.ExamDocxParser
import com.example.quizassist.data.local.QuestionEntity
import com.example.quizassist.service.OverlayService
import com.example.quizassist.service.QuizAccessibilityService
import com.example.quizassist.service.ScreenCaptureService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as QuizAssistApp
        val dao = app.database.questionDao()

        setContent {
            MaterialTheme {
                val count by dao.observeCount().collectAsState(initial = 0)
                val recent by dao.observeRecent().collectAsState(initial = emptyList())
                val overlayRunning by OverlayService.isRunning.collectAsState()
                var searchText by remember { mutableStateOf("") }
                var searchAnswer by remember { mutableStateOf("") }

                // 导入 .docx / .txt 题库
                val filePicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    if (uri != null) {
                        lifecycleScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { ExamDocxParser.importFromUri(this@MainActivity, uri) }
                            }
                            result.onSuccess { items ->
                                if (items.isNotEmpty()) {
                                    withContext(Dispatchers.IO) { dao.insertAll(items) }
                                    Toast.makeText(this@MainActivity, "成功导入 ${items.size} 道题目！", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(this@MainActivity, "未解析到题目，请确认是 .docx 或 .txt 文本题库", Toast.LENGTH_LONG).show()
                                }
                            }.onFailure { err ->
                                Toast.makeText(this@MainActivity, "导入失败：${err.message ?: "请确认是 .docx 文件"}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }

                // 录屏 OCR 授权
                val mediaProjLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { res ->
                    if (res.resultCode == Activity.RESULT_OK && res.data != null) {
                        val intent = Intent(this@MainActivity, ScreenCaptureService::class.java).apply {
                            putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, res.resultCode)
                            putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, res.data)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
                        else startService(intent)
                        Toast.makeText(this@MainActivity, "录屏 OCR 服务已启动", Toast.LENGTH_SHORT).show()
                    }
                }

                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "题目速查 Pro",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "本地 FTS5 题库：$count 题 · 无障碍读屏：${if (QuizAccessibilityService.instance != null) "已开启" else "未开启"}",
                            style = MaterialTheme.typography.bodySmall
                        )

                        // 核心操作按钮
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    filePicker.launch(arrayOf("*/*"))
                                }
                            ) { Text("导入 .docx 题库") }

                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (overlayRunning) {
                                        stopService(Intent(this@MainActivity, OverlayService::class.java))
                                        Toast.makeText(this@MainActivity, "悬浮窗已关闭", Toast.LENGTH_SHORT).show()
                                    } else if (!Settings.canDrawOverlays(this@MainActivity)) {
                                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                    } else {
                                        val i = Intent(this@MainActivity, OverlayService::class.java)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i)
                                        else startService(i)
                                        Toast.makeText(this@MainActivity, "悬浮窗已启动", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            ) { Text(if (overlayRunning) "关闭悬浮窗" else "开启悬浮窗") }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                            ) { Text("开启无障碍读屏") }

                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    mediaProjLauncher.launch(mpm.createScreenCaptureIntent())
                                }
                            ) { Text("开启录屏 OCR") }
                        }

                        // 快速检索测试
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { q ->
                                searchText = q
                                lifecycleScope.launch {
                                    if (q.length >= 2) {
                                        val r = app.matcher.match(q)
                                        searchAnswer = r.question?.let {
                                            "[${(r.score * 100).toInt()}% · ${r.elapsedMs}ms] ${it.answerText}"
                                        } ?: "未命中"
                                    } else {
                                        searchAnswer = ""
                                    }
                                }
                            },
                            label = { Text("输入题干关键词秒测匹配") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        if (searchAnswer.isNotEmpty()) {
                            Text(
                                text = searchAnswer,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        HorizontalDivider()
                        Text("最近导入题目", style = MaterialTheme.typography.titleSmall)

                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(recent) { q: QuestionEntity ->
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("${q.type} · 答案：${q.answerText}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.height(4.dp))
                                        Text(q.stemRaw, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
