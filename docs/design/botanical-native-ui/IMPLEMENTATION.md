# 花草水墨 Android 界面实现与验证

2026-11-27，开发分支 `ldh`。实现代码提交至 `50d50ae`，已完成两项开发任务、分项审查和最终集中复审。源码基线为 `bb0e4a8`；本次保持原生 Android Views / Material 组件与既有 Anki 内容渲染方式。

已实现黄色主色、暖白与夜间画布、静态水墨花草边角、单元路径、数字单元底部面板及沉浸复习页。单元点击只修改草稿；开始或继续才进入原有调度。单元面板关闭后，已提交操作会刷新路径状态。复习标题以经过验证的托管单元会话为准，普通词汇复习保留词条 Unit。

单词、音标、英音入口翻面位置稳定；大字号滚动翻面会一次性保留阅读位置。评分默认为两列，间隔来自原调度，保留键盘、长按、撤销、标旗、白板与更多菜单。路径节点、显示答案与评分暴露原生按钮语义。英音入口沿用原离线目标，提供键盘操作，以及来自原生播放器的加载、朗读、结束、失败重试和取消反馈；旧请求不能更新新文档。

V3 只升级精确匹配的原始 V1/V2 模板。自定义模板和词条内容保持。运行时测试保留实际评分日志、用户编辑字段、笔记与卡片排程。打包词库的 840 条笔记、840 张卡片、全部 841 个音频/映射条目及集合元数据与原包逐项一致；没有重新生成语音或引入联网素材。

最终验证：

| 项目 | 结果 |
| --- | --- |
| Android 15 套相关测试 | 204 项，202 通过、2 项原有忽略、0 失败/错误 |
| 生成器 | 15/15 通过 |
| 浏览器英音角色、键盘及状态几何 | 24/24 通过 |
| 正反面几何 / 实际滚动翻面 | 6 组 / 9 项通过 |
| Kotlin、JS 格式与语法、XML | 通过；保留既有 Gradle/AGP 提示 |
| 离线 APK 构建、签名和包内资源核对 | 通过 |

原有忽略为 `ReviewerTest.verifyNormalStartup` 与 `ReviewerTest.testUndoResetsCardCountsToCorrectValue`，本次未新增忽略。最终修正的完整实际命令、逐套统计、RED/GREEN、原始日志和浏览器驱动保存在 `/Users/duanhao.ling/Github/EnglishWords/builds/ldh-botanical-native-2026-11-27/verification/final-fixes/`，其中 REPORT.md 与 REVIEW.md 为验证及复审记录。

最终 Android 检查使用 JDK 21 与 `:AnkiDroid:testFullDebugUnitTest`，明确选择了 15 套测试。构建实际执行：

```sh
JAVA_HOME=/Users/duanhao.ling/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home ./gradlew --offline --max-workers=3 :AnkiDroid:assembleFullDebug
```

最终生成器实际执行：

```sh
PYTHONDONTWRITEBYTECODE=1 /private/tmp/ldh-botanical-python/bin/python -m unittest discover -s tools/starter-deck -q
```

APK：`/Users/duanhao.ling/Github/EnglishWords/builds/ldh-botanical-native-2026-11-27/AnkiDroid-ldh-botanical-arm64-debug.apk`，ARM64 调试版，101,994,768 字节，包名 `com.ichi2.anki.debug`，最低 API 24、目标 API 36，v2 签名验证通过。SHA-256：`a317bd1af370671abac407c82b48e567aaed9db3a68f9b2c16efab55df3ff935`。APK 中的词库、共享模板及 card.js 与已验证源码字节一致。

预览位于 `/Users/duanhao.ling/Github/EnglishWords/builds/ldh-botanical-native-2026-11-27/previews/`。`unit-*.png` 和原生 Reviewer 图是 Robolectric 原生 View 实绘，使用测试集合；Robolectric 未绘制 WebView 内容。`reviewer-html-*.png` 是真实 Reviewer 导出文档的 Chrome 渲染，包含模拟原生播放状态的截图。这些图片没有拼成真机截图。

本轮没有连接或操作手机，也未安装 APK。实际 Android WebView 键盘、音响英音和 TalkBack 语音仍待真机验收。两项非阻塞后续优化：200% 极短窗口的导航选中图标可能裁切；很长的牌组名可能让面板副标题中的单元总数省略。数字单元和主要操作仍可达。

分支与开发目录保留，未合并或推送。
