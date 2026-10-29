# 复习页改版交付与验证

日期：2026-10-29（Asia/Shanghai）。分支：`feature/shanghai-vocabulary`。

实现提交：`37ded128e0899f144e2cb780b4eda511acc42d5c`。后续文档提交不改变 APK 中的运行代码。

## 已实现

- 旧版正式复习页采用独立布局：浅色/深色顶部、真实牌组名、带标签的队列计数、圆角阅读卡片和分隔的评分按钮。其他预览器继续使用原有布局。
- 阅读卡片按雾蓝、薄荷、暖米、淡紫、浅桃、灰白六种低饱和色循环，深色主题使用对应暗色，电子墨水保持黑白。
- 不同卡片推进颜色；同一卡片翻面、朗读、重绘保持原色，Activity 重建保存当前索引。
- 单词、音标、Unit、朗读及释义具有独立层级。新版共享模板用于新导入；已知未修改的旧内置模板可原位更新，用户自定义模板跳过。
- 评分名称与真实复习间隔随内容自适应：空间足够时四列，窄屏大字体时自动两行；既有手动双行、位置、隐藏间隔、缩放和评分绑定保留。

完整设计及精确配色见[设计说明](../specs/2026-10-29-reviewer-ui-redesign-design.md)。

## 构建和安装

最终构建命令：

```sh
./gradlew :AnkiDroid:clean :AnkiDroid:assembleFullDebug --offline
```

构建通过，耗时 35 秒。ARM64 APK：

```text
AnkiDroid/build/outputs/apk/full/debug/AnkiDroid-full-arm64-v8a-debug.apk
大小：100834768 bytes
SHA-256：5451940d02e10055cc1c621856a0f2a9968a610bde07370e08bb4230bcb46b1b
包名：com.ichi2.anki.debug
版本：2.26.0alpha8-debug / 22600108
```

已安装到用户确认的 OnePlus 8T（KB2000）。手机上安装的 `base.apk` SHA-256 与上述文件完全一致。APK 中恰好包含一份当前 APKG 和一份 V2 共享模板，字节与源文件一致。

## 已取得的验证结果

- 牌组生成 Python 测试 15 项通过。
- 模板更新/导入/启动任务阶段的 Android 测试 33 项通过。迁移测试比较完整笔记、卡片、调度和复习历史，并覆盖定制模板跳过、重复执行和直接进入复习页。
- 最终 UI 定向测试共 68 项：66 通过、2 项原有跳过、0 失败。覆盖颜色状态、主题、按下/聚焦对比度、窄屏两倍字体、评分重排与点击、系统安全区和恢复。
- 最终评分区的浅色、深色和电子墨水大字体原生截图 3 项通过；这些截图中的 WebView 是测试占位，不能作为真实卡片内容的证明。
- 使用共享模板和实际词条的本地 Chrome 渲染 24 个场景全部通过：短词/长词组、正反面、三种主题、320px 宽及 360/640px 高。无横向溢出，透明背景生效，朗读标签命中已有播放链接，播放目标高 50px。另检查了六种浅/深卡片底色。
- APKG 保留原有 840 个 GUID、笔记/卡片、Unit 标签和全部 840 个音频文件的名称及字节哈希；没有重新合成语音。
- 各实现任务、最终交叉审查及最后的限定复审均通过。格式检查和 `git diff --check` 通过。

最终 UI 定向测试命令：

```sh
./gradlew :AnkiDroid:testFullDebugUnitTest \
  --tests com.ichi2.anki.reviewer.ReviewerCardPaletteTest \
  --tests com.ichi2.anki.reviewer.AnswerButtonsTest \
  --tests com.ichi2.anki.ReviewerInsetsTest \
  --tests com.ichi2.anki.ReviewerTest \
  --tests com.ichi2.anki.DefaultDeckTemplateUpdaterTest \
  --tests com.ichi2.anki.ReviewerAppearanceTest --offline
```

## 实机数据和验证范围

目标 OnePlus 原先没有 AnkiDroid 或既有牌组。正常本地“开始”流程已导入 840 条笔记、840 张卡片和 840 个音频；设备模型题面、答案、CSS 与 V2 源模板一致，全部音频名称/字节哈希与最终 APKG 一致。

检查期间，用户自行完成了 20 条“简单”评分并确认保留。后续完整笔记、卡片、复习记录及媒体快照与确认后的 20 条记录基准完全一致：840 笔记、840 卡片、20 条复习记录、840 个音频，数据库完整性通过。检查过程没有代用户评分，也没有回滚记录或改变每日上限。应用最终正常打开至牌组页。

实机曾显示新版暗色词汇卡片，但抓图恰逢用户连续操作，为切换过程帧。今日 20 条上限用完后，稳定的正反面切换、音频播放、浅色/电子墨水/大字体/横屏、白板手势、全屏和 TalkBack 未逐一取得真机验收证据；没有作出听感验证声明。上述自动化和本地浏览器结果分别提供对应的有限证据，不替代这些真机检查。

## 临时资料

私人集合/偏好备份不属于交付物；验证完成后清理本次创建的临时备份和隔离浏览器配置。手机上的应用、牌组和用户记录保留。
