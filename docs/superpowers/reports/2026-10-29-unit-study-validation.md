# 按 Unit 学习：交付与验证

日期：2026-10-29。分支：`feature/shanghai-vocabulary`。手机已安装运行代码：`a331980`；最终源代码及新安装包：`a3f5a1e`。用户已选择结束手机检查，后者未再次安装。

## 实现与自动验证

服务实现 `7480969`，命名修正 `e2c343d`，界面实现 `63d7e40`，生命周期与数据库会话修正 `a331980`。Task 1/2 的功能、代码质量审查及限定复审通过；整项最终审查另行记录。

手机已安装版本 `a331980` 的实际验证命令：

```sh
./gradlew :AnkiDroid:testFullDebugUnitTest \
  --tests com.ichi2.anki.unitstudy.UnitStudyServiceTest \
  --tests com.ichi2.anki.unitstudy.UnitStudyDialogTest \
  --tests com.ichi2.anki.unitstudy.UnitStudyViewModelTest \
  --tests com.ichi2.anki.unitstudy.UnitStudyHostTest \
  --tests com.ichi2.anki.StudyOptionsFragmentTest \
  --tests com.ichi2.anki.StudyOptionsViewModelTest \
  --tests com.ichi2.anki.ReviewerTest \
  :AnkiDroid:ktlintCheck :libanki:ktlintCheck \
  --init-script /private/tmp/unit-study-ui-ktlint.init.gradle --offline --no-configuration-cache
```

结果：`BUILD SUCCESSFUL in 31s`；**110 项测试，108 通过、2 项既有跳过、0 失败、0 错误**。服务 24 项、选择器 4 项、选择器 ViewModel 13 项、宿主 12 项、StudyOptionsFragment 16 项、StudyOptionsViewModel 22 项、Reviewer 19 项（其中 2 项跳过）。跳过项为既有 `verifyNormalStartup`、`testUndoResetsCardCountsToCorrectValue`。两个限定范围格式检查通过。未变更的菜单套件此前通过 6/6，修正轮次未重复运行。

覆盖真实后端的精确 Unit 范围与顺序、新卡/到期筛选、暂停和搁置排除、每日额度独立、隔离测试集合中的实际 Good/Easy 评分、继续与原子切换、空结果回滚、显式及普通来源/祖先学习归还、不可变所有权、外部修改和集合替换。界面测试覆盖重复动作、取消、重建、窄屏 2 倍字体下的换行和至少 48dp 行高、浅深主题与滚动可达性。宿主修正另验证停止期间不导航、恢复后仅交付一次、旧数据库结果失效及选择器即时失效。

现有 Gradle 实验/弃用提示和 UI 测试中的 `Invalid ID 0x00000000.` 诊断仍存在；功能与布局断言通过，诊断确切资源来源未定位。本次验证不声明无警告，也未运行无关全量套件。

## APK 与授权设备安装

已安装版本的模块清理构建命令为 `./gradlew :AnkiDroid:clean :AnkiDroid:assembleFullDebug --offline`，ARM64 构建成功，日志 `/private/tmp/unit-study-assemble-final2.log`，耗时 30 秒。构建与打包审计由控制任务完成，设备验证阶段未重复构建或测试。

| 项目 | 实测结果 |
| --- | --- |
| APK | `AnkiDroid-full-arm64-v8a-debug.apk` |
| 大小 | 100926056 字节 |
| SHA-256 | `c0a4fedbdcfa2657a84ce9e6e85953d27667d23336bfb83f4ef02399989ef5b3` |
| 内置词库与模板 | 各出现一次，内容与来源文件一致 |
| ZIP 额外空间 | 4096 字节签名/对齐空间 |
| 授权目标 | `25019PNF3C`，序列号 `fe32f76`，ARM64 |
| 包名/版本 | `com.ichi2.anki.debug`，`2.26.0alpha8-debug`，`22600108` |

安装前重新确认设备、包版本和 APK 路径；没有使用历史 OnePlus 目标或其数据假设。

```sh
adb devices -l
adb -s fe32f76 shell getprop ro.product.model
adb -s fe32f76 shell pm path com.ichi2.anki.debug
adb -s fe32f76 install -r AnkiDroid/build/outputs/apk/full/debug/AnkiDroid-full-arm64-v8a-debug.apk
adb -s fe32f76 shell sha256sum <更新后重新查询的 base.apk 路径>
adb -s fe32f76 shell am start -n com.ichi2.anki.debug/com.ichi2.anki.IntentHandler
```

`install -r` 返回 `Success`；更新后设备上 `base.apk` 的 SHA-256 与上述产物完全一致。通过公开的 IntentHandler 启动成功。直接启动未导出的 DeckPicker 被系统拒绝，没有绕过访问限制。

## 实际数据基线与真机检查边界

安装前停止应用，在整个单次归档期间持续确认进程未运行，私下流式保存完整 collection 数据库、实际存在的 WAL/SHM 和媒体目录。主机从包含 WAL 的稳定副本通过 SQLite backup 生成检查数据库；未以 immutable 模式忽略 WAL。**实际基线为 840 条笔记、840 张卡片、7 条复习历史、840 个媒体文件、0 张借入卡片**，均为当时实测值。

主机 Python SQLite 首次检查缺少 Anki 的 `unicase` 排序规则。随后使用缓存中与应用匹配的 `anki-android-backend` / `anki-android-backend-testing` **0.1.72-anki26.09.3 原生后端**，在第二份一次性 `.anki2` 副本上执行 `PRAGMA integrity_check`，返回 `[["ok"]]`。没有修复或重建索引，原始归档在验证期间未修改。私有材料临时存于权限 0700 的目录，已在用户结束检查及证据审查通过后清理，不含在仓库或本报告中。

实际界面初次读取到滚动至 Unit 20–30 的选择器，显示当时动态数量、规定的额度说明、开始按钮和取消按钮。一处针对先前取消按钮位置的输入返回退出码 255，未保留该次错误输出，因此不推断原因。下一次界面读取已进入 Unit 25 答案页；代理立即停止操作。用户确认自己在此期间选择并学习了 Unit 25，随后暂停。代理没有成功的评分操作，没有清理此用户会话，也没有回滚任何记录。只读限量日志未找到保留的输入权限错误，失败输入没有重放。

用户暂停后准备取得新的完整快照时，`adb devices -l` 已无连接设备，新的暂停快照尚未取得。因此，**没有最终前后数据比较，尚不能据此证明用户新增学习之后的全部记录、调度和媒体保持不变**。没有以原来的 7 条历史覆盖用户新增记录。

真机非评分的翻面、播放、继续、切换、结束、全部单元、普通来源归还及最终空会话/来源选中检查仍未完成；没有声称实际听到音频。自动化测试通过与 APK 安装成功均不替代这些未完成的真机步骤。用户明确选择结束手机验收、使用已安装版本；这些物理验收步骤已退出本次范围，仍不标记为通过。之后没有继续操作手机。

## 最终启动修正与独立安装包

最终整项代码审查发现：从来源牌组快捷方式直接进入复习时，归还卡片的变更通知可能让已恢复的 Reviewer 在模板与计时初始化前先刷新一次，随后又由正常启动流程刷新。修正 `a3f5a1e` 将 Reviewer 作为该操作的发起者，使用已有的通知身份判断抑制自身提前刷新，其他订阅者仍收到真实变化；评分及调度逻辑未改动。

回归测试先在真实 RESUMED 宿主中复现“旧模板/计时未初始化的首次加载，随后再次加载”，再验证修正后只有一次已初始化的加载和题面显示。最终覆盖命令：

```sh
./gradlew :AnkiDroid:testFullDebugUnitTest \
  --tests com.ichi2.anki.unitstudy.UnitStudyServiceTest \
  --tests com.ichi2.anki.unitstudy.UnitStudyHostTest \
  --tests com.ichi2.anki.ReviewerTest \
  --tests com.ichi2.anki.DefaultDeckTemplateUpdaterTest \
  --tests com.ichi2.anki.StudyOptionsFragmentTest \
  --tests com.ichi2.anki.StudyOptionsViewModelTest \
  :AnkiDroid:ktlintCheck \
  --init-script /private/tmp/unit-study-final-fix-ktlint.init.gradle \
  --offline --no-configuration-cache
```

结果：`BUILD SUCCESSFUL in 28s`；**99 项测试，97 通过、2 项既有跳过、0 失败、0 错误**。限定到四个修改文件的格式检查和 `git diff --check` 通过。最终独立代码复审确认该问题已解决，没有新的 Critical/Important 问题。

```sh
./gradlew :AnkiDroid:clean :AnkiDroid:assembleFullDebug --offline
```

最终构建通过，31 秒。新 ARM64 安装包在 `AnkiDroid/build/outputs/apk/full/debug/AnkiDroid-full-arm64-v8a-debug.apk`：

- 源代码运行提交：`a3f5a1e`。
- 大小：100926056 字节。
- SHA-256：`2b2e2c09c9a23d3b8d9c4e6c88c3ed027f4e8761dc95762008d174a7d5bd3ff3`。
- 内置 APKG 和共享模板各一份，与源文件字节一致；额外签名/对齐空间 4096 字节。
- 包名/版本与上表一致。**按用户结束手机操作的选择，此新包未安装；手机仍为 `a331980`。**

剩余非阻塞观察：既有构建/界面测试诊断仍存在；30 个 Unit 的操作按钮位于可滚动列表下方，使用前需滑到列表底部，后续可改善操作区的可见性。没有将这些观察描述成无法点击或已完成真机验收。

## 材料清理

已删除本任务的 `/private/tmp/anki-unit-study-private` 和 `/private/tmp/unit-study-native-check`，未更改手机数据或共享 Gradle 缓存。`/private/tmp/anki-unit-study-validation` 只保留不含用户私密行或实际媒体文件名的汇总哈希/数量、安装与原生完整性结果、最终安装包审计及测试证据。各阶段审查完成后清理本计划的临时执行记录，保留本公开记录、源代码分支及安装包。
