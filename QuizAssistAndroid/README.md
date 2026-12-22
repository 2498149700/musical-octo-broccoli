# 题目速查 Pro（Android Kotlin 原生工程）

## 已集成能力
1. **三种识别方式**
   - **悬浮窗识题**（`OverlayService`）：可拖动悬浮窗，点击触发识题并秒显答案，支持 `FLAG_NOT_FOCUSABLE` 不抢焦点。
   - **无障碍读屏**（`QuizAccessibilityService`）：零 OCR 误差、毫秒级遍历 `rootInActiveWindow` 控件树自动匹配。
   - **录屏 OCR**（`ScreenCaptureService` + `MlKitChineseOcrEngine` + `FrameDiffChecker`）：Android 14+ `mediaProjection` 前台服务定时抽帧、5% 缩略图帧差防抖、端侧中文识别。
2. **Word `.docx` 试卷精准解析器（`ExamDocxParser`）**
   - 直接读取 `word/document.xml`，完整保留 `<w:br/>` 软换行（解决 300 题挤在同一段落导致解析失败的问题）。
   - 自动提取 `答案：____ 标准答案：__B__ 本题得分：__0分__`，多选自动将字母转选项文本（抗选项乱序），并适配 `17、3号线` 与 `EUMC、25` 等边界情况。
3. **Room + SQLite FTS5 三级匹配引擎（`QuestionMatcher`）**
   - L1：SHA-256 哈希精确匹配（<1ms）
   - L2：中文二元分词（Bigram）+ FTS5 `bm25()` 召回 Top 20
   - L3：编辑距离相似度精排

## 编译安装步骤（3 步出 APK）
1. 用 **Android Studio（Koala / Ladybug 或更新版本）** 打开解压后的 `QuizAssistAndroid` 文件夹，等待 Gradle 同步完成。
2. 手机开启「USB 调试」并连接电脑，点击右上角 **Run ▶**（或菜单 `Build → Build Bundle(s) / APK(s) → Build APK(s)`）。
3. 装好后在首页依次点 **「导入 .docx 题库」**、**「开启悬浮窗」**，按需开启 **「无障碍读屏」** 或 **「录屏 OCR」** 即可。

## 云端免费打包 APK（无需安装 Android Studio）
1. 在 GitHub 新建仓库，上传解压后的所有文件（确保 `.github/workflows/build-apk.yml` 在仓库根目录）。
2. 进入仓库顶部 **Actions** 标签页，等待 **Build Android APK** 变为绿色对勾（约 3–5 分钟）。
3. 点击该次运行记录，在底部 **Artifacts** 中点击 **app-debug-apk** 下载压缩包，解压得到 `app-debug.apk` 安装到安卓手机。
