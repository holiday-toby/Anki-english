# Spacious Word Reviewer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the approved full legacy reviewer redesign, including comfortable cyclic card backgrounds, update existing Shanghai vocabulary templates safely, and deliver the updated APK to the connected phone.

**Architecture:** Keep native reviewer chrome, counters, scoring, insets and palette state in the legacy reviewer. Use one shared bundled template asset for Python package generation and a guarded Kotlin note type updater, so existing imported cards receive the new presentation without reimport. Native card surfaces cycle on card identity changes; transparent Shanghai card HTML exposes the surface on both sides.

**Tech Stack:** Kotlin, Android XML/theme resources, existing Anki backend note type APIs, HTML/CSS, Python/genanki, Robolectric/JUnit, Gradle, ADB.

## Global Constraints

- Work in `/private/tmp/Anki-Android-default-shanghai` on `feature/shanghai-vocabulary`; the approved UI baseline is `00eb87e`. Preserve existing local changes and the original repository checkout.
- Scope is the legacy Reviewer and Shanghai vocabulary templates. Preserve existing menus, undo, flagging, counters, timer, audio, answer input, whiteboard, gestures, accessibility and scoring behavior. Do not migrate to the experimental reviewer or restyle unrelated app screens.
- Counts represent new / learning / review remaining queues. Preserve active indication and `???` when counts are hidden. Do not invent progress percentages.
- Keep all 840 notes/cards, stable GUIDs, ordered fields `English`, `IPA`, `Chinese`, `Unit`, `Audio`, Unit tags and existing audio bytes. No runtime TTS or new network dependency.
- Existing notes/cards, scheduling, review history, tags and audio must survive template updates. Update only known unmodified built-in model `1761494401`, with five ordered fields and one ordinal-0 template; skip unknown/customized variants and tolerate updater failure.
- Light surface sequence: `#F0F5FF`, `#F1F8F3`, `#FFF9EF`, `#F5F1FA`, `#FFF3EE`, `#F7F8FC`. Dark sequence: `#1B273A`, `#1C2C28`, `#302A20`, `#292336`, `#322521`, `#242A34`. E-Ink stays monochrome.
- Start palette index 0 on the first card of a new session; advance on a different card, wrap after six; keep color on flip, audio, redraw, same-card editing return and Activity recreation. Returning to another card through Undo advances normally. Do not derive the sequence from arbitrary card IDs or change scheduling.
- Preserve existing answer button positions, full-screen modes, two-row layout, scaling and hidden-interval settings. Native card, touch and whiteboard coordinates must stay aligned; system icons must remain legible above new light/dark surfaces.
- Use at least 48dp touch targets. Long words, phrases, landscape, small screens and large text must remain readable without clipped content. Use the approved spec at `docs/superpowers/specs/2026-10-29-reviewer-ui-redesign-design.md` for all other visual details.
- Update-install the final debug APK on the authorized connected phone with existing data preserved. Do not clear app data, reimport the deck into the user's collection, or score real user cards merely to exercise UI.

---

## File responsibilities

- `AnkiDroid/src/main/assets/starter-deck/shanghai-template.json`: single source of current HTML/CSS and allowlisted legacy presentation for content generation and migration.
- `tools/starter-deck/generate_deck.py` and `test_generate_deck.py`: consume the shared asset, retain content/media identities, verify both card sides.
- `AnkiDroid/src/main/assets/shanghai_junior_high_english.apkg`: regenerated package using existing media bytes.
- `AnkiDroid/src/main/java/com/ichi2/anki/DefaultDeckTemplateUpdater.kt`: safe in-place note type presentation update.
- `DeckPicker.kt` and `Reviewer.kt`: run the update before normal first rendering, including direct reviewer entry.
- `reviewer/ReviewerCardPalette.kt`: focused session state for cyclic surfaces; no scheduler or persistence changes.
- Reviewer-specific layout, drawables, dimensions, colors, local theme overlay and Kotlin styling: native chrome, counters, card surface and answer dock. Keep shared toolbar and new reviewer unchanged.
- Focused tests: updater data preservation, palette transitions, legacy reviewer rendering/insets and scoring compatibility.

## Task 1: Shared vocabulary template, safe update and packaged content

**Files:**
- Create: `AnkiDroid/src/main/assets/starter-deck/shanghai-template.json`
- Create: `AnkiDroid/src/main/java/com/ichi2/anki/DefaultDeckTemplateUpdater.kt`
- Create: `AnkiDroid/src/test/java/com/ichi2/anki/DefaultDeckTemplateUpdaterTest.kt`
- Modify: `tools/starter-deck/generate_deck.py`, `tools/starter-deck/test_generate_deck.py`
- Modify: `AnkiDroid/src/main/java/com/ichi2/anki/DeckPicker.kt`, `AnkiDroid/src/main/java/com/ichi2/anki/Reviewer.kt`
- Regenerate: `AnkiDroid/src/main/assets/shanghai_junior_high_english.apkg`

**Interfaces:**
- `internal class DefaultDeckTemplateUpdater(context: Context)` with `suspend fun updateIfEligible(): Boolean`, returning true only when an eligible legacy presentation was updated. Log and return false on failure so startup/review remains usable.
- Asset JSON defines version 2, model ID 1761494401, current `qfmt`, `afmt`, `css`, and exact legacy `qfmt`, `afmt`, `css` as `legacy`. The generator reads the asset relative to its repository path; the updater reads the same bundled asset via `Context.assets`.
- Template classes include `shanghai-card`, `shanghai-unit`, `shanghai-word`, `shanghai-ipa`, `shanghai-audio`, `shanghai-answer`. CSS comment marker: `/* shanghai-vocabulary-template:v2 */`. The HTML body is transparent so the native card surface is visible; retain a readable standalone light/dark appearance.

- [ ] **Step 1: Add meaningful template and updater regression coverage.**

Python package tests should extract model HTML/CSS and assert semantic wrappers, Unit on front, answer-only Chinese, a transparent surface, dark/long-content rules, one template and the exact fields. Keep existing tests that open SQLite/media map and verify cardinality.

Updater tests use the existing `RobolectricTest`/`runTest` pattern. Import the bundled deck, replace only its presentation with exact V1 literals from `generate_deck.py`, record the existing note/card/scheduling/revlog rows and media names, call updater, and compare before/after data. Add separate cases for repeated execution, customized qfmt/CSS, wrong fields/model/template structure, absent model and malformed asset failure. Preserve template name and ordinal.

```kotlin
@Test
fun `known legacy presentation updates without changing learning data`() = runTest {
    // Fixture imports the package and writes the allowlisted V1 qfmt/afmt/CSS through notetypes.updateDict.
    val before = snapshotLearningData()
    assertTrue(DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
    assertEquals(before, snapshotLearningData())
    assertFalse(DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
}
```

Implement `snapshotLearningData()` in the test fixture using stable ordered snapshots of notes/cards/revlog and media fields, excluding note type presentation metadata that intentionally changes. Seed a real scheduled/reviewed fixture card so unchanged scheduling and revlog are actually exercised.

- [ ] **Step 2: Run focused regressions and inspect the intended failures.**

Run Python with `/private/tmp/anki-starter-deck-venv/bin/python -m unittest discover -s tools/starter-deck -p 'test_*.py' -v`. Run Gradle `:AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.DefaultDeckTemplateUpdaterTest` against available implementation. Distinguish dependency/compilation errors from behavior failures.

- [ ] **Step 3: Implement shared presentation and exact guarded backend update.**

Use semantic HTML rather than raw `<br>` layout. Present Unit, English, smaller IPA and one native replay control with “英音 · 朗读”; keep Chinese/its label in the answer only. Use responsive typography, wrapping and a compact short-height layout. Avoid a second nested card surface. Style the generated replay anchor itself so its visible label is clickable. Keep sound references unchanged.

Use the existing idiom from `CardTemplateNotetype.saveToDatabase()`:

```kotlin
val updated = existing.deepClone()
updated.templates[0].put("qfmt", newQfmt)
updated.templates[0].put("afmt", newAfmt)
updated.put("css", newCss)
notetypes.updateDict(updated)
```

Fingerprint eligibility and the write must happen in one serialized collection operation. The enclosing operation must return proper `OpChanges` when notifying observers; an ineligible branch cannot return `Unit` through `undoableOp`. Preserve field/template identity and all unrelated model settings. Check standard model type, five ordered field names, exactly one template with ordinal 0 and the exact legacy presentation. Current/custom/unknown presentations skip. Do not identify ownership by note type name or global app preference alone.

Invoke updater after any starter import and before `finishStartup()` on the successful DeckPicker path, preserving lifecycle deferral. Also invoke before the legacy Reviewer's first card render to cover direct shortcuts. Repeated calls are no-ops. Do not route through `DefaultDeckInstaller` eligibility and do not clear undo history.

- [ ] **Step 4: Regenerate package from existing audio and audit it.**

Save the previous package outside tracked source before replacing it. Extract media entries using its media JSON mapping into a temporary directory with original WAV names; load the unchanged TSV/IPA inputs and call `write_package` using those WAVs. Do not rerender voice or download anything.

Audit old/new packages: exact same 840 stable GUIDs, 840 notes/cards, required fields/tags/sound references, one current template, and identical SHA-256 for every mapped WAV. Run the Python suite and focused updater, installer and startup tests.

- [ ] **Step 5: Commit this task and write its report.**

Report paths, exact validation commands/results, old/new package audit, hook behavior and any concern. Commit with `feat: refresh built-in vocabulary templates safely`.

## Task 2: Native full-page reviewer design and cyclic surfaces

**Files:**
- Create: `AnkiDroid/src/main/java/com/ichi2/anki/reviewer/ReviewerCardPalette.kt`
- Create: `AnkiDroid/src/test/java/com/ichi2/anki/reviewer/ReviewerCardPaletteTest.kt`
- Modify: `AnkiDroid/src/main/java/com/ichi2/anki/Reviewer.kt`
- Modify as needed for legacy-only integration: `AbstractFlashcardViewer.kt`, `reviewer/EaseButton.kt`
- Modify: `AnkiDroid/src/main/res/layout/activity_reviewer.xml`, full-screen variants, `include_reviewer_topbar.xml`, `include_reviewer_answer_buttons.xml`
- Add reviewer-specific toolbar include, palette/surface resources, rounded drawables and scoped styles; use `api/src/main/res/values/strings.xml` for new UI copy.
- Modify focused tests: `ReviewerInsetsTest.kt`, `reviewer/AnswerButtonsTest.kt`; add a focused legacy reviewer appearance test if needed.

**Interfaces:**
- Task 1's Shanghai body is transparent, with no second card background. Set the native `flashcard` surface to the current palette color; arbitrary user templates keep their own HTML backgrounds.
- Keep `RelativeLayout` roots, existing binding IDs and `LinearLayout` answer containers expected by legacy reviewer code. Avoid broad shared theme changes.
- A small pure palette state object stores last card ID and index. Its owner saves/restores those values through Activity saved state.

```kotlin
data class ReviewerPaletteState(val cardId: Long? = null, val index: Int = -1)

class ReviewerCardPalette(initial: ReviewerPaletteState = ReviewerPaletteState()) {
    var state = when {
        initial.cardId == null -> ReviewerPaletteState()
        initial.index in 0..5 -> initial
        else -> initial.copy(index = 0)
    }
        private set

    fun onCard(cardId: Long): Int {
        if (state.cardId != cardId) {
            state = ReviewerPaletteState(cardId, (state.index + 1) % 6)
        }
        return state.index
    }
}
```

- [ ] **Step 1: Cover palette and native invariants before implementing appearance.**

Test first card index 0, six-card wrap, same card on front/back/re-render unchanged, a later different card advancing, Undo to a different ID advancing and restored state preserving the current index. Invalid restored indices normalize to 0 for a non-null card; a null card restores the unstarted state. These are state-transition tests, not copies of implementation math.

```kotlin
@Test
fun `same card retains its surface and next cards cycle`() {
    val palette = ReviewerCardPalette()
    assertEquals(0, palette.onCard(10))
    assertEquals(0, palette.onCard(10))
    assertEquals(listOf(1, 2, 3, 4, 5, 0), (11L..16L).map(palette::onCard))
    val restored = ReviewerCardPalette(palette.state)
    assertEquals(0, restored.onCard(16))
}
```

Preserve real button event binding and inset behavior with existing `ReviewerInsetsTest`/`AnswerButtonsTest`. Add assertions that decorated buttons retain correct rating IDs/click behavior, spacing doesn't cover system bars and flip keeps the selected surface. Cover night/E-Ink rendering through theme resources and actual runtime style application rather than testing constants only.

- [ ] **Step 2: Implement local native surfaces and palette ownership.**

Use approved palette values verbatim in theme-specific resources. Call palette advancement only when a different current card is presented, never in page-finished/audio callbacks. Restore ID/index before initial display. Do not change note/card data to store colors.

Give legacy reviewer a scoped neutral toolbar and readable action icon tint, a real deck title and labelled new/learning/review chip groups. Preserve existing count value IDs, timer/mark/flag and active queue rendering; keep `???` behavior.

Apply outer card margins, rounded clipping and subtle boundaries without breaking native card/touch/whiteboard alignment. Keep content scrollable. Use page-colored navigation area and select dark or light system icons according to the actual reviewer surfaces, including full-screen/top/no-answer configurations.

Replace full-bleed answer blocks with four spaced rounded, softly tinted controls, score name above the real interval. Keep default order and existing two-row/scaling/hide behavior. Ensure runtime `EaseButton.setup()`/`setColor()` does not discard the rounded styling. The show-answer control becomes one clear blue button. All touch targets are at least 48dp; margin changes must preserve edge touch delegation.

- [ ] **Step 3: Run focused validation and inspect actual layout.**

Run `./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.reviewer.ReviewerCardPaletteTest --tests com.ichi2.anki.reviewer.AnswerButtonsTest --tests com.ichi2.anki.ReviewerInsetsTest --tests com.ichi2.anki.ReviewerTest --tests com.ichi2.anki.DefaultDeckTemplateUpdaterTest`. Resolve failures caused by this change, and report unrelated failures with evidence. Run scoped ktlint for changed Kotlin files and `git diff --check`.

- [ ] **Step 4: Commit this task and write its report.**

Report behavior, state restoration, theme/inset compatibility, exact commands/results and remaining visual checks. Commit with `feat: redesign reviewer with calm cycling card surfaces`.

## Task 3: Final validation, APK and phone upgrade

**Files:** Validation artifacts belong to this plan's ignored SDD workspace or `/private/tmp`; no speculative production changes.

- [ ] **Step 1: Check final test evidence and build Full Debug.**

Run the Python suite and the relevant final Android suites if the final sources changed after their recorded run. Build `./gradlew :AnkiDroid:assembleFullDebug`. Verify the selected ABI APK contains exactly one current APKG and the shared template asset. Record exact commit, commands and outcomes.

- [ ] **Step 2: Check device and preserve existing data during upgrade.**

Use `adb devices -l` to identify the authorized connected phone and query its ABI/package version. Use the matching APK and `adb install -r`; do not uninstall or clear data. If a signature or downgrade conflict occurs, report it without wiping. Verify installed version/build and launch `com.ichi2.anki.debug/com.ichi2.anki.IntentHandler`.

- [ ] **Step 3: Inspect real reviewer content.**

Read current app UI state before acting. Capture the final actual reviewer (not only an empty mocked WebView) and inspect word/IPA/meaning/Unit/audio, label hierarchy, margins and bottom scoring controls. Inspect front/back color stability and audio using reversible UI actions. Do not rate real user cards to test the palette; use the state tests for the six-step cycle unless an isolated disposable collection is available. Preserve user data and report exactly what was/wasn't exercised on device.

Check short/long content and light/dark locally with focused rendering evidence when possible; report unavailable device modes honestly. Any visual bug found returns to the owning task implementer for a scoped repair/review. Keep build outputs in the worktree for delivery.

- [ ] **Step 4: Report clean state and deliverable.**

Run `git diff --check`, `git status --short --branch`, summarize actual validation and APK/phone outcome, and retain screenshots outside private app data. Whole-branch review follows this task; any review fix requires appropriate revalidation and APK upgrade before final delivery.
