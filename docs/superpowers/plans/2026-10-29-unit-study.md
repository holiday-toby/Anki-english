# Unit Study Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let the user select one Unit of a vocabulary deck and study its new/due cards with normal recorded scheduling.

**Architecture:** A collection-backed service discovers Unit tags and manages one identifiable filtered session per source deck. A shared picker launches the existing Reviewer from DeckPicker and StudyOptions; normal-study entry returns managed borrowed cards before queue checks. Ownership metadata is persisted before borrowing, while switches use the backend's atomic update/rebuild.

**Tech Stack:** Existing Kotlin/Android fragments, Material views, coroutines, Anki protobuf backend, Robolectric/JUnit, Gradle offline build, ADB for the authorized Android phone.

**Delivery status:** Delivered under the user-revised scope. The phone has `a331980`; final source/APK `a3f5a1e` additionally fixes direct Reviewer startup notification ordering and was not reinstalled. The user ended remaining physical acceptance/comparison, so those unchecked steps are canceled rather than pending authorization. No more phone operations are scheduled.

## Global Constraints

- Work in `/private/tmp/Anki-Android-default-shanghai` on `feature/shanghai-vocabulary`; preserve prior features and existing local conventions.
- Use original notes/cards/media and normal recorded scheduling (`reschedule=true`); preserve existing history and future review dates outside eligible study.
- Include the selected source deck and descendants, exact positive-integer `Unit::N` tag, new OR due only; exclude suspended, buried, and foreign filtered-session cards.
- Due cards precede new cards; new cards retain original order. Counts and Unit ordering come from current collection data, never hardcode 30/28/840.
- Unit sessions bypass ordinary daily quotas; leave ordinary quota settings unchanged. Display “单元学习独立于每日数量额度，评分计入复习计划” near start.
- Opening the selector is read-only; continue preserves the current session's steps; switching atomically returns prior cards and rebuilds, with empty/error rollback.
- Persist immutable ownership in the deck before borrowing; never identify ownership by deck name. Validate source/type/canonical searches/orders/limits/rescheduling before reuse or emptying.
- All Units, explicit finish, and normal source/ancestor study return managed borrowed cards first. Managed-session review remains resumable. Do not affect user-owned filtered decks.
- Handle empty results, deleted/stale decks, externally modified sessions, collection changes, rotation, cancellation, and repeated actions without silent overwrite or duplicate review launch.
- Entry exists only for supported source decks or owned sessions; UI follows light/dark themes, scrolls, wraps text, and uses at least 48dp interaction targets.
- Phone target is the user-confirmed 25019PNF3C, serial `fe32f76`, package `com.ichi2.anki.debug`. Preserve all current user records; never grade real phone cards, reset app data, or alter daily limits to test.
- Run meaningful focused tests, report exact commands/results, keep scope to this feature. No push/merge/PR requested.

---

## File responsibilities

- `unitstudy/UnitStudyModels.kt`: immutable UI state, session identity, typed failures.
- `unitstudy/UnitStudyService.kt`: serialized collection queries, counts, search construction and session lifecycle; no Activity reference.
- `unitstudy/UnitStudySessionStore.kt`: deck marker parsing/validation/discovery only; created if it keeps the service focused rather than splitting a trivial helper.
- `unitstudy/UnitStudyDialog.kt`: shared themed single-select scrollable dialog, saved selection, loading/error/actions and one-shot fragment result.
- `unitstudy/UnitStudyViewModel.kt`: picker state/action lifecycle, selected Unit restoration and action deduplication.
- `unitstudy/UnitStudyResultHandler.kt`: lifecycle-aware pending host delivery, if split from the picker ViewModel during the active-host regression fix.
- `libanki/.../Collection.kt`: read-only database-session flow emitted by the existing `dbInternal` setter, for immediate stale-picker invalidation without polling.
- `dialogs/DeckPickerContextMenu.kt`, `contextmenu/DeckPickerMenuContentProvider.kt`, `DeckPicker.kt`: capability-based entry and normal-source preflight before due checks.
- `StudyOptionsFragment.kt`, `StudyOptionsActivity.kt`, `Reviewer.kt`: detail entry/result host and normal-study fallback before first card load.
- `res/values/10-unit-study.xml`, `res/values-zh-rCN/10-unit-study.xml`: feature copy; use existing binding/resource conventions for any layout.
- Focused tests live in the matching `src/test/java/com/ichi2/anki/unitstudy` package plus touched host test classes.

## Task 1: Collection service and safe managed sessions

**Files:**
- Create `AnkiDroid/src/main/java/com/ichi2/anki/unitstudy/UnitStudyModels.kt`.
- Create `AnkiDroid/src/main/java/com/ichi2/anki/unitstudy/UnitStudyService.kt` and, if needed for focused responsibilities, `UnitStudySessionStore.kt` in that directory.
- Create `AnkiDroid/src/test/java/com/ichi2/anki/unitstudy/UnitStudyServiceTest.kt`.

**Interfaces:**
- Consumes existing `CollectionManager.withCol`, `observability.undoableOp`, `Collection.findCards`, deck protobuf APIs, and `sched.addOrUpdateFilteredDeck`.
- Produces the following package-internal contracts for Task 2 (all IDs are `com.ichi2.anki.libanki.DeckId`, a Long):

```kotlin
internal data class UnitStudyUnit(val number: Int, val totalCards: Int, val newCards: Int, val dueCards: Int)
internal data class UnitStudySession(val sourceDeckId: DeckId, val filteredDeckId: DeckId, val unitNumber: Int, val remainingCards: Int)
internal data class UnitStudyState(val sourceDeckId: DeckId, val sourceDeckName: String, val units: List<UnitStudyUnit>, val activeSession: UnitStudySession?)
internal enum class UnitStudyFailure { INVALID_SOURCE, EMPTY, EXTERNALLY_MODIFIED }
internal class UnitStudyException(val reason: UnitStudyFailure) : Exception(reason.name)
internal class UnitStudyService {
    companion object { suspend fun forCurrentCollection(): UnitStudyService }
    suspend fun load(deckId: DeckId): UnitStudyState
    suspend fun start(sourceDeckId: DeckId, unitNumber: Int): DeckId
    suspend fun resume(sourceDeckId: DeckId): DeckId
    suspend fun finish(sourceDeckId: DeckId)
    suspend fun prepareNormalStudy(deckId: DeckId, handler: Any? = null)
}
```

`load` accepts a normal source or owned managed deck and resolves source. A normal no-Unit deck yields empty units and no entry. An unsupported filtered/missing source throws INVALID_SOURCE. `prepareNormalStudy` is a no-op for unmanaged decks and valid owned filtered decks; for a normal deck it finishes owned sessions whose source is that deck or a descendant. Every public operation obtains the current collection and validates within its serialized collection block; do not cache collection instances for operations across calls. `forCurrentCollection` binds weak Collection and DB references solely for identity checks inside every operation, rejecting INVALID_SOURCE if either changed or reopened; the default constructor intentionally targets the current collection for ordinary host actions. An application-local coroutine mutex can serialize multi-operation action sequences if necessary; collection mutations use existing notifier contracts, returning actual OpChanges rather than Unit through undoableOp.

- [x] **Step 1: Establish failing real-backend fixtures.** Extend `RobolectricTest`; build notes with tags via existing note helpers and move cards to source/child/foreign decks. Include Unit 1, Unit 2 and Unit 10, invalid Unit tags, a future review, due review, buried and suspended cards. Capture complete note/card/revlog rows before read-only load. Minimal intent:

```kotlin
@Test fun `units are exact numerically ordered and scoped`() = runTest {
    val state = UnitStudyService().load(source)
    assertEquals(listOf(1, 2, 10), state.units.map { it.number })
    assertEquals(unitOneIds.size, state.units.first().totalCards)
    assertEquals(beforeRows, snapshotRows())
}
```

Use helpers defined within this test class for fixture IDs/snapshots, not production-facing test seams. Add tests as each behavior is implemented rather than one large all-or-nothing fixture.

- [x] **Step 2: Run the focused test to obtain the expected red result.**

```sh
./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.unitstudy.UnitStudyServiceTest --offline
```

Record missing class/API failure before implementation, then use the focused suite while iterating.

- [x] **Step 3: Implement exact discovery/search/counts.** Parse only exact `^Unit::([1-9][0-9]*)$` tags with safe integer conversion. Scope using source deck ID search including descendants, avoiding deck-name escaping. Total counts use original deck ID (`odid` for borrowed cards) to include owned/foreign borrowed notes without duplication. Eligible counts include new/due home cards plus owned session cards; foreign borrowed cards are unavailable. Check backend search normalization and exact tag semantics with Unit1/Unit10 tests. Build two terms with all matching due cards first, then new cards in original due order; use `Int.MAX_VALUE` or verified count-derived limits that cannot truncate a selected Unit. Canonical configuration comparison must use the same backend-normalized search strings used for persisted config.

```kotlin
// Shape only: use bundled protobuf enum names after inspecting generated APIs.
filteredDeckForUpdate {
    id = managedId
    name = uniqueReadableSessionName
    allowEmpty = false
    config = filtered {
        reschedule = true
        searchTerms.add(dueTerm)
        searchTerms.add(newTerm)
    }
}
```

- [x] **Step 4: Implement ownership and lifecycle, then add destructive-boundary tests.** Store immutable JSON key `ankidroidShanghaiUnitSession` in full deck `common.other`: schema 1, owner `shanghai-unit-study`, UUID instance, sourceDeckId. Preserve unrelated JSON. Create an empty full-proto filtered deck including canonical initial config and marker together with `decks.addDeck`; only then call `sched.addOrUpdateFilteredDeck(existingId)` to borrow. Scan marked decks for recovery (a collection config index is optional cache only; not needed for this small corpus). Do not store mutable Unit/fingerprint in immutable marker: derive Unit by exact canonical config matching. Backend update preserves common.other. Switching uses existing ID and atomic addOrUpdate, without separately emptying first. Reuse existing same-Unit nonempty session via resume without rebuilding/reordering. Names include source context, stay top-level, and use a unique suffix on collision; never select a same-name foreign deck. If any marker/config/source validation fails, reject management before any empty/rebuild operation. Multiple validated sessions for a source after sync/recovery must be handled safely: finish all validated sessions for normal cleanup; avoid creating another when valid candidates exist, prefer the selected matching session then deterministic ID order. Any invalid marked candidate must surface EXTERNALLY_MODIFIED for mutating operations, rather than quietly abandoning borrowed cards and opening incomplete normal study. Empty marked creation after a crash must be recoverable and safely reusable.

Use the backend's atomic `addOrUpdateFilteredDeck(... allowEmpty=false)` so empty/invalid new selection leaves the previous session and selected deck intact. Catch cancellation separately, never turn it into an ordinary success/error. Selecting source after finish and filtered after start/resume occurs only after successful mutation. `load` never repairs cache or writes selection.

- [x] **Step 5: Prove scheduling, rollback and lifecycle on isolated collections.** Test one actual Good/Easy answer through existing scheduler test idioms; assert original card ID/odid mapping, history increment only for selected Unit, future/unselected rows unchanged. Test quota-exhausted source still gathers new/due, without changing config; foreign filtered/buried/suspended excluded; load with owned borrowed cards reports stable totals. Verify start, resume preserves learning queue/steps, switch, empty rollback, explicit finish, normal-source and ancestor cleanup, owned-session no-op, read-only selector state, stale/deleted source, same-name foreign deck, externally altered config, marker recovery, two distinct test collections. After ending an ungraded session, compare scheduling/history/notes/media identities with baseline (allow only backend-documented administrative mod/usn changes if applicable and explain). For notification/error sequences, assertions must inspect real backend state rather than mock function calls.

- [x] **Step 6: Focused green, formatting and commit.** Run the focused service suite and the touched Kotlin formatting task (`:AnkiDroid:ktlintCheck` if present; scope existing formatter to changed files if needed). Record actual pass counts and warnings. Commit only Task 1 source/tests:

```sh
git add AnkiDroid/src/main/java/com/ichi2/anki/unitstudy AnkiDroid/src/test/java/com/ichi2/anki/unitstudy
git commit -m "feat: manage recorded vocabulary study by unit"
```

## Task 2: Picker UI and normal-study integration

**Files:**
- Create `AnkiDroid/src/main/java/com/ichi2/anki/unitstudy/UnitStudyDialog.kt`, `UnitStudyViewModel.kt` and focused tests `UnitStudyDialogTest.kt`, `UnitStudyViewModelTest.kt` in matching test package.
- Modify `AnkiDroid/src/main/java/com/ichi2/anki/dialogs/DeckPickerContextMenu.kt`, `contextmenu/DeckPickerMenuContentProvider.kt`, `DeckPicker.kt`.
- Modify `AnkiDroid/src/main/java/com/ichi2/anki/StudyOptionsFragment.kt`, `StudyOptionsActivity.kt`, `Reviewer.kt`.
- Modify `libanki/src/main/java/com/ichi2/anki/libanki/Collection.kt` only to expose database-session changes through a read-only StateFlow backed by the existing `dbInternal` setter; no manager/sync refactor or new dependency.
- Modify `AnkiDroid/src/main/res/layout/fragment_study_options.xml` and create feature layout resources only if needed by existing view binding conventions.
- Create `AnkiDroid/src/main/res/values/10-unit-study.xml`, `values-zh-rCN/10-unit-study.xml`.
- Extend `AnkiDroid/src/test/java/com/ichi2/anki/dialogs/DeckPickerContextMenuTest.kt`, `StudyOptionsFragmentTest.kt`, `ReviewerTest.kt`, or focused new host-integration tests where cleaner.

**Interfaces:**
- Consumes Task 1 contracts verbatim.
- Produces shared `UnitStudyDialog.newInstance(deckId: DeckId)` and fragment-result registration helper on the Activity's supportFragmentManager. Result contains resolved deckId and action enum `STUDY` or `REFRESH`; both DeckPicker and StudyOptionsActivity handle it using their existing ReviewLauncher/refresh paths. The dialog must not hold an Activity/View in its ViewModel. Use SavedStateHandle for selected source/Unit and consumed action state, with a one-shot result so rotation cannot launch twice.

- [x] **Step 1: Add failing entry/action tests.** Prove source deck has entry, no-Unit math deck and foreign filtered deck do not, owned session entry resolves source. Test numeric Unit rows, selected state on recreation, explicit disabled/loading state, cancellation before load causes no result or deck selection. Assert read-only picker and exact user copy; add integration fixture proving ordinary source initially appears empty while cards are borrowed and normal start returns them before readiness check.

```kotlin
@Test fun `normal start restores borrowed cards before due check`() = runTest {
    val filtered = UnitStudyService().start(source, 2)
    assertTrue(col.findCards("did:$filtered").isNotEmpty())
    startNormalSourceThroughHost(source)
    assertEquals(0, col.findCards("did:$filtered").size)
    assertTrue(col.findCards("did:$source is:new").isNotEmpty())
}
```

Define the host helper with existing Robolectric UI/test APIs. Add a separate same-managed-session resume case asserting it is not emptied.

- [x] **Step 2: Run the new focused suites and record red.**

```sh
./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.unitstudy.UnitStudyDialogTest --tests com.ichi2.anki.unitstudy.UnitStudyViewModelTest --offline
```

- [x] **Step 3: Implement the shared picker.** The title is “按单元学习”; show source name and scrollable radio rows: “Unit N”, total, new and due counts. Provide “全部单元（按原计划）”, “开始学习”, active-session “继续 Unit N” and “结束本次单元学习”. Empty/no-eligible states explain that only new/due are available; errors preserve selection and allow retry. Start revalidates backend, stays open on EMPTY/EXTERNALLY_MODIFIED; no duplicate mutation while busy. Cancel/dismiss while loading causes no late selection/navigation. Complete already-started atomic mutations safely but deliver a launch result only once to an active host. Refresh on collection/deck changes and verify action still targets the collection loaded by the picker. Use existing collection lifecycle callbacks; do not let numeric IDs silently target a different collection. Large text wraps and rows grow with >=48dp height; controls remain reachable by scrolling. Themes come from existing Material attributes.

```xml
<string name="unit_study_title">Study by unit</string>
<string name="unit_study_quota_notice">Unit study is independent of daily limits. Ratings update your review schedule.</string>
```

Chinese resources use the exact global-constraint quota notice. Keep strings localized, count plurals correct, and technical session/SQL details out of UI.

- [x] **Step 4: Wire both entries and source cleanup.** Add UNIT_STUDY enum/menu option gated by a current read-only service capability result. Include mouse popup provider so desktop/tablet paths match long press. Add visible secondary StudyOptions button only for supported deck; refresh capability when deck changes without reserving blank space when hidden. Both entries open same dialog via Activity fragment manager. STUDY result launches existing Reviewer for selected session/source, REFRESH result updates source/details/list after finish. Before an actual normal source study (not merely viewing details), call `prepareNormalStudy` before DeckPicker due-tree decision; StudyOptions start similarly restores borrowed cards before choosing Congrats/custom-study vs review. Preserve details-only behavior on tablet and counter taps. Reviewer direct shortcuts select intent deck first then call preflight before queue/timebox/first-card loading; skip owned filtered session so it resumes. Handle errors visibly with no launch of incomplete source queues. Existing `DefaultDeckTemplateUpdater`, palette/answer/navigation paths remain intact.

- [x] **Step 5: Green UI/integration regression checks.** Run service/picker/ViewModel and relevant context menu, StudyOptionsFragment/ViewModel, Reviewer tests on final code. Test double taps and recreation launch once; source changed while loading; light/dark, narrow portrait at 2x font and tablet host. Regression checks also delay host validation across stop/resume and require one launch only after becoming active; saved pending delivery and error presentation follow the same lifecycle gate. A continuously active picker observes database-session changes and invalidates immediately; same-Collection replacement tests preserve the same deck/card IDs while changing DB identity, so rejection is not a missing-ID false positive. Use one or two focused rendered/layout tests with actual min-height/wrapping bounds, not just screenshots with no assertions. Do not rerun unrelated corpus/build suites. Capture exact test counts and failures/skips. Run formatting and `git diff --check`; commit scoped changes:

```sh
git add AnkiDroid/src/main AnkiDroid/src/test
git commit -m "feat: select and resume vocabulary units from study screens"
```

## Task 3: Build, authorized device validation and public record

**2026-10-29 范围调整：** 用户在成功安装 `a331980` 后明确选择结束手机检查、使用当前安装版本。Task 3 已完成实际基线、原生完整性检查、构建及安装哈希验证；未完成的物理验收和用户新增学习之后的最终数据比较不标记完成，不继续手机操作。用户确认自己学习了 Unit 25，未回滚记录或清理手机会话。私有临时材料已在证据审查后按授权清理。最终代码审查的启动通知问题已通过 `a3f5a1e`、真实恢复宿主回归及限定复审解决，新包已构建，未再次安装。

**Files:**
- Create `docs/superpowers/reports/2026-10-29-unit-study-validation.md`.
- No production changes in this task; report any defect to controller for a scoped fix task and review.

**Interfaces:**
- Consumes Task 1/2 tested service/UI and existing authorized Android installation.
- Produces an update-installed APK, hashes and evidence, non-grading phone acceptance, exact data-preservation comparison and public validation record.

- [x] **Step 1: Record pre-update device identity and private baseline.** Confirm adb serial/model/package and current app version/path. Ask for reconnection only if authorized serial missing. Briefly tell user not to interact during the bounded check. Safely stop the app to obtain consistent collection/WAL backup using existing readable external collection location; capture DB integrity, complete notes/cards/revlog and media-name/hash inventory in `/private/tmp/anki-unit-study-private`, never in repo/report. Baseline may exceed 20 reviews if user has since studied; preserve actual current data, not an assumed count. Do not expose private card contents in public output.

- [x] **Step 2: Build final APK.**

```sh
./gradlew :AnkiDroid:assembleFullDebug --offline
```

Check ARM64 APK structure, assets and hash. If incremental ZIP holes recur, preserve test artifacts and use bounded module clean/assemble rather than deleting unrelated files.

- [ ] **Step 3: Update install and non-grading acceptance — remaining acceptance canceled by user; installation itself passed.**

```sh
adb -s fe32f76 install -r AnkiDroid/build/outputs/apk/full/debug/AnkiDroid-full-arm64-v8a-debug.apk
```

Verify installed base.apk hash equals artifact. Open deck menu, select an eligible Unit, check counts, enter Reviewer, verify shown Unit, flip/play without grading, return and resume, switch to another eligible Unit, end/All Units. Inspect actual current UI before tapping; never score a real card. Test at least one ordinary-source return path and verify no owned borrowed cards remain. Keep source selected and ordinary limits unchanged at finish. Phone audio command/visual playback is not audible-verification evidence; distinguish explicitly.

- [ ] **Step 4: Compare final data and document limits — final comparison canceled by user; limits documented and private materials cleaned with authorization.** Capture consistent after-state. Require original note/card IDs, fields/tags/media and revlog rows/counts preserved; no scheduling change for ungraded phone check. Explain any backend administrative mod/usn changes rather than claiming byte equality. Assert no cards left borrowed by this test. If unexpected reviews appear, stop mutations and ask user before modifying records. Write exact tested commands/results, APK/runtime commit/hash, phone checks and remaining unverified behavior to public report without personal vocabulary/history contents. Commit report. Remove only this task's private collection backup after preservation established; keep reviewable nonprivate screenshots/logs.

- [x] **Step 5: Final review handoff.** Controller runs broad final review of this feature from `37ded128` (prior whole-branch review already completed; prior features are regression context), handles one fix wave/scoped rereview if required, records result publicly, deletes this plan's SDD scratch only, and leaves branch/worktree intact.
