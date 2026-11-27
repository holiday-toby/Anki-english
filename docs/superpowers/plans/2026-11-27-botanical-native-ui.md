# Botanical native Android UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the approved yellow, botanical ink UI on `ldh`, preserving Unit study, offline British audio, and all learning records.

**Architecture:** Keep AnkiDroid native Views/Material components and its existing WebView content renderer. A native Unit path Activity and modal sheet call the existing UnitStudyViewModel/service/result-handler; Reviewer retains its engine, view IDs, scheduling and gestures. Scoped theme tokens and a static native botanical drawable connect the pages; shared template V3 updates presentation only.

**Tech Stack:** Kotlin, native Views, Material3 components already installed, Robolectric, existing Python generator; no new dependencies.

## Global Constraints

- Android 原生 Material 3；不使用 iOS 方案；PNG 仅作视觉参照，交互外壳使用真实原生组件；保留既有 Anki 内容渲染与卡片模板兼容，不将整屏图片作为界面。
- Main yellow #FFD84D / on-yellow #29251B; warm page #FFFCF5 / text #242219; secondary #625D51; selected outline #795900; utility #DCECF8 / #31566B; night #191813 / #F2EEDF / secondary #C2BCA9.
- 淡墨兰草、细叶与小野花仅在空白边角点缀。保持静态；装饰不进入无障碍阅读顺序，不拦截触摸。E-Ink uses monochrome and no decoration. Respect existing reduce-animation/background preferences where available.
- 单元学习独立于每日数量额度，评分计入复习计划。Only new/due cards; no borrowing future cards to fill units; all Unit numbers/counts/intervals come from real state.
- 点选单元是草稿状态，开始学习才提交。All Unit nodes selectable, no locks or invented mastery. Closing selector never starts or ends a session.
- 保留现有单元学习、离线英音、学习记录、撤销、标旗、手势、隐藏计数偏好、白板、麦克风、键盘和集合身份校验。No schema reset, no scheduler changes, no note/card/GUID/media identity changes, no reimport or migration of learning history.
- 英文、音标、朗读入口与正面保持同一位置；释义在预留的下方区域显现。Rating directly records and advances; existing duplicate-operation protection remains.
- Native Back, real insets, >=48dp touch targets, 200% font, narrow/landscape scrolling; night theme independent. Study has no bottom destination navigation.
- No network assets, new login, XP, hearts, locks, word examples, algorithms, or dependencies. Do not operate a connected phone or install this turn.
- Changes scoped to vocabulary/Unit/Reviewer UI; do not globally restyle all unrelated Anki screens or break math/other decks.

## Approved specification and references

Read `docs/design/botanical-native-ui/DESIGN.md` and view both PNGs there. It is the approved design; do not request approval again. Existing screen screenshots are not a basis to discard its hierarchy. Screens must be functional native components, not sketches.

## Environment and baseline

Worktree `/Users/duanhao.ling/.codex/worktrees/ldh-botanical-ui/Anki-Android`, branch `ldh`, starting source `bb0e4a8`. Read nearest `CLAUDE.md`. Use JDK21 at `/Users/duanhao.ling/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home`. Baseline 53 tests passed: UnitStudyServiceTest24, UnitStudyHostTest12, ReviewerAppearanceTest11, DefaultDeckTemplateUpdaterTest6. Gradle offline works; test task `:AnkiDroid:testFullDebugUnitTest`. No emulator/system image is present; do not claim device validation.

Structural source exploration uses installed codebase-memory skill; active graph project `Users-duanhao.ling-.codex-worktrees-ldh-botanical-ui-Anki-Android`. Controller verified core files at generation 2026-11-27T03:25:30Z; recheck each file you rely on and read gaps directly. Tools/starter-deck is excluded from index: direct read fallback there. Re-index between tasks because this project is not session auto-refresh root.

### Task 1: Native botanical Unit path and selector

**Owned files/responsibilities:**
- Create scoped `AnkiDroid/src/main/java/com/ichi2/anki/ui/botanical/` palette/theme and static Drawable (small focused files).
- Create `AnkiDroid/src/main/java/com/ichi2/anki/unitstudy/UnitStudyActivity.kt` and focused path View/layout helper as needed.
- Modify `unitstudy/UnitStudyDialog.kt`, `UnitStudyViewModel.kt` only for safe repeated presentation/session return.
- Modify `DeckPicker.kt`, `StudyOptionsFragment.kt`, manifest and scoped resources for path entry/launch only; focused helper for starter landing is allowed.
- Add focused Unit activity/selector/VM tests beside `AnkiDroid/src/test/java/com/ichi2/anki/unitstudy/`; retain service/host tests.

**Interfaces:**
- Consumes existing `UnitStudyState`, `UnitStudyUnit`, `UnitStudySession`, `UnitStudyViewModel`, `registerUnitStudyResultHandler`; service stays unchanged unless a real documented compatibility defect requires minimal fix.
- Produces `UnitStudyActivity.intent(context: Context, deckId: DeckId): Intent`.
- Produces `BotanicalTheme.colors(context: Context): BotanicalColors`; palette fields `page`, `text`, `secondary`, `accent`, `onAccent`, `outline`, `utility`, `onUtility`, `ink`, `night`, `eink`. Colors are Int, night/eink Boolean.
- Produces `BotanicalInkDrawable(backgroundColor: Int, inkColor: Int): Drawable`, static sparse corner grass/flowers. Task2 reuses these names. Optional theme wrap helper may remain private to Task1.

- [x] **Step 1: Prove new lifecycle behavior with failing regression tests.** Extend the real Robolectric host fixtures to exercise a native path launch and read-only selection, selection state saved through recreation, sheet cancel preserves active session, and repeat review-return does not permanently consume the Activity VM. Test selected Unit remains numeric/exact. Concrete assertions include:
```kotlin
assertThat(afterSelection.activeSession, equalTo(beforeSelection.activeSession))
assertThat(restored.selectedUnit, equalTo(selectedNumber))
assertThat(resultCount, equalTo(1)) // one explicit start, no duplicate from RESUMED replay
```
Run the targeted new tests first, record actual expected failure in task report. Presentation-only drawable changes do not need tautological tests.
- [x] **Step 2: Add scoped palette and native decorative drawable.** Implement tokens above, night/E-Ink switching, native Material shapes/ripple/disabled states and accessible selected semantics. No global theme swap. Drawable never intercepts events or contributes a11y nodes. Prefer native paths drawn only in margins; no raster screenshot extraction.
- [x] **Step 3: Implement native path home.** Compact top bar with source; quick selector; alternating winding path of stable real Unit items and 72dp nodes. Current selection yellow with visible selected marker. Restore selected/active Unit and scroll it into view once (not every state emission). Footer shows real selected totals/new/due, explicit 56dp start/continue; selection only is read-only. Native NavigationBar 学习/词库/统计 opens existing destinations, with no new records made by navigation. Preserve normal all-decks access/back. Use existing result handler and Reviewer launcher, validate collection/DB on return, safely re-arm only after actual Reviewer returns. Keep session resume/finish/retry/errors present and understandable. Avoid giant new Activity class by placing pure path drawing/layout in focused helper.
- [x] **Step 4: Replace selector presentation with native bottom sheet.** Keep public fragment key/newInstance contract. Header/source/close; all-units option; numeric grid 5 columns normally, adaptive fewer when width/font grows, >=48dp; grid is independently scrollable; fixed selected summary, notice and start/resume/finish footer. Native Back/close/outside cancel without mutation. Save draft across recreation, don't rebuild scroll on selection, disable duplicate start, expose busy/error/retry. Retain service result validity and cancellation rules.
- [x] **Step 5: Wire entry and initial landing.** Existing Unit entry opens Activity; quick chooser opens sheet. After DeckPicker successful startup + starter template update, recognized starter vocabulary can land in path once, only when safe for startup dialogs and selected source; preserve tablet/detail behavior and unrelated decks. Identify source by built-in model/deck identity, not a translated display name. Back/all-decks doesn't auto-loop into path. No automatic session start from landing. If startup chain requires a focused helper, test its gating and saved-once behavior rather than broad refactor.
- [x] **Step 6: Verify tests and layout constraints.** Run new tests plus `UnitStudyServiceTest`, `UnitStudyHostTest`. Include measured native layout checks at 360dp/normal, narrow200% font and landscape so footer targets remain reachable and grid never clips labels. Exercise night/E-Ink. Produce native Robolectric render previews if supported, clearly label them as such. Update report with exact commands and results. Run relevant Kotlin formatter/check; scope modifications.
- [x] **Step 7: Self-review and commit.** Commit only owned implementation/tests/resources. Full report includes diff summary, red/green evidence, preview paths, actual checks, limitations and palette/helper interfaces for Task2. Do not touch approval images or global constraints.

### Task 2: Immersive Reviewer and presentation-only template V3

**Owned files/responsibilities:**
- Modify `reviewer/ReviewerAppearance.kt`, `ReviewerAnswerLayout.kt`, `Reviewer.kt` UI-specific methods; preserve `ReviewerCardPalette.kt` identity semantics.
- Modify `res/layout/activity_reviewer_calm*.xml`, `include_calm_*.xml`, scoped `res/values/reviewer_appearance.xml`, night counterparts and strings.
- Modify `DefaultDeckTemplateUpdater.kt`, `assets/starter-deck/shanghai-template.json`, bundled `assets/shanghai_junior_high_english.apkg` presentation only.
- Modify `tools/starter-deck/generate_deck.py`/tests only as needed for shared version contract or safe offline presentation patching; direct reads because excluded graph.
- Extend `ReviewerAppearanceTest`, `DefaultDeckTemplateUpdaterTest`, real host ordering tests and focused new tests where needed.

**Interfaces:**
- Consumes Task1 `BotanicalTheme.colors(context)` and `BotanicalInkDrawable(backgroundColor,inkColor)` plus fields documented above.
- Consumes existing Anki view IDs/events, native audio renderer and duplicate-grading protection.
- Produces template asset version3 with built-in modelId1761494401; preserves strict legacy V1 and exact V2 snapshots so updater recognizes both; custom variants remain untouched. No API to scheduler/service is changed.

- [x] **Step 1: Write failing tests for V2→V3 and record preservation.** Existing V1 fingerprint tests must continue; add V2 exact accepted, one-character custom rejected, current V3 idempotent, custom field/template structure rejected. In real DB save note/card rows, scheduling and revlog before update; assert unchanged after, including audio fields/GUIDs and media. Preserve actual RESUMED startup regression. Add default 2×2 rating layout assertions and long interval/200% font cases. Run new targeted tests, record actual red failure before implementation.
- [x] **Step 2: Implement calm native shell.** Use shared yellow/warm/night tokens with readable on-yellow. Compact toolbar native back arrow, Unit title and overflow; retain existing drawer/undo/flag/keyboard/gesture/whiteboard/mic access through native existing affordances. Reduce counters to subdued one-row text, preserving visibility preferences/flags/time. Replace giant outlined content frame with calm page, sparse botanical only corners and existing6-color progression subtle; front/back/audio keep same color. E-Ink remains monochrome/no decorations. Keep IDs, overlays, coordinates and WindowInsets across all three layout variants. Native background switching must not flash white.
- [x] **Step 3: Default rating layout 2×2 on phones.** Equal 64dp targets, text plus genuine intervals, muted coral/amber/sage/blue; show-answer clear yellow. Honor explicit layout prefs and adaptive small/landscape/large-font fallback; preserve listeners, enable/disable and interval semantics. No extra Continue, no new scheduling action or extra button handler.
- [x] **Step 4: Implement shared V3 front/back.** English approx48sp, IPA20sp, meaning32sp, responsive max-width and scroll. Unit visible without intrusive repetition, audio >=48dp in utility blue, real existing audio action preserved. Reserve answer space while hidden on front so front/back word/IPA/audio coordinates match. Night CSS appropriate. Respect existing card font scaling, reduced animation; no new runtime network/fonts/TTS. Example qfmt structure:
```html
<main class="shanghai-card"><header class="unit-badge">{{Unit}}</header><section class="word-focus"><div class="word">{{English}}</div><div class="ipa">{{IPA}}</div><div class="audio">{{Audio}}</div></section></main>
```
Back keeps same FrontSide/header/focus geometry and reveals meaning in reserved lower area. Implement reservation with CSS, not fake content or new note fields. Preserve exact five field names/order.
- [x] **Step 5: Presentation-only migration and bundle.** V3 updater accepts exact known V1/V2 only; custom skipped, cancellation propagated, own notification suppressed via existing handler. Make fresh bundle presentation match asset without rebuilding voice/media or notes. A safe stdlib ZIP/SQLite patch is allowed: update only col.models qfmt/afmt/css/name/version metadata as needed; compare every note/card/revlog row and media payload hash before/after. Preserve ZIP member names and genanki generator source contract. Add reproducible local patch option/script only if needed, no binary utility dependency or downloads.
- [x] **Step 6: Verify.** Run changed tests plus baseline Unit/host/appearance/updater tests; Python starter-deck tests if changed; relevant ktlint/XML validation. Render native Reviewer layouts in day/night and large font, and HTML V3 in installed headless Chrome for front/back geometry/audio hit target (clearly distinguish browser HTML rendering from native app running). Confirm no live phone interaction. Report real command outputs, package audit and limitations.
- [x] **Step 7: Self-review and commit.** Commit owned files with full report, red/green evidence and preview paths. Leave unrelated APIs/themes/settings untouched.

## Controller final acceptance

After task gates, run integrated focused tests and `:AnkiDroid:assembleFullDebug --offline` using JDK21. Run `:AnkiDroid:ktlintCheck` scoped/appropriate existing check, report unrelated baseline failures accurately. Check XML and bundled template/model/media consistency. Write `docs/design/botanical-native-ui/IMPLEMENTATION.md` with commits, commands/results, previews and unverified device/TalkBack/actual audio playback. Copy APK and actual rendered previews into persistent EnglishWords deliverables folder. Review whole feature diff from bb0e4a8, fix serious findings through one fix agent and scoped re-review, keep work on ldh. No automatic merge/push. Do not claim phone testing or installation.

## Execution result · 2026-11-27

Both tasks and final integration fixes completed on `ldh`, code head `50d50ae`. Final review approved all four integration fixes. Android204 discovered/202passed/2existingignored; Python15, browseraudio24, geometry6 andscroll9 passed. ARM64 APK signed and source assets audited. Physical-device, spoken TalkBack and acoustic playback remain unverified. See `docs/design/botanical-native-ui/IMPLEMENTATION.md` for actual commands, artifacts and nonblocking follow-ups.
