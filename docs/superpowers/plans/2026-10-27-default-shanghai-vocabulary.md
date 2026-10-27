# Default Shanghai Vocabulary Deck Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `subagent-driven-development` (recommended) or `executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Bundle the reviewed Shanghai junior-high English vocabulary deck with AnkiDroid and install it automatically only when a user creates a new, empty local collection.

**Architecture:** A repeatable Python content tool turns the reviewed TSV, British IPA pronunciations, and locally rendered British audio into a normal `.apkg` in Android assets. An explicit extra from the **Get Started** path gates a small installer in `DeckPicker`; the installer checks collection emptiness and a persisted completion flag, then uses the existing backend package-import operation. Failure leaves the collection usable and offers a retry action.

**Tech Stack:** Kotlin, Android assets, Anki backend `ImportAnkiPackageRequest`, Robolectric/JUnit, Python 3, `genanki==0.13.1`, `piper-tts==1.4.2`, and the `en_GB-alba-medium` voice model for build-time audio rendering.

## Global Constraints

- The deck contains 840 reviewed entries, with one note and one card per word or phrase.
- Keep `English`, `IPA`, `Chinese`, `Unit`, and `Audio` as note fields; tag each note with `Unit::N`.
- Show English, British IPA, and a sound control on the front; show Chinese and Unit on the answer side.
- Bundle the generated `.apkg`, including static British audio, in `AnkiDroid/src/main/assets/`; do not add a runtime TTS engine or network dependency.
- Start installation only when **Get Started** is chosen for a new local collection, the collection is empty, and the deck has not already been installed.
- If this attempt was recorded as in progress, an explicit retry may continue on a collection containing notes from the failed attempt; the exact same package and stable GUIDs prevent duplicates.
- Never start a new installation during AnkiWeb sync, on an update, or into a non-empty collection.
- Keep generated note GUIDs stable so an interrupted retry of the same package does not duplicate notes.
- Preserve IPA and voice dataset attribution and applicable license notices with the content-generation sources.

---

## File Map

- `tools/starter-deck/vocabulary.tsv`: reviewed input copied from `/Users/duanhao.ling/Github/EnglishWords/上海初中英语词汇表_Anki导入.tsv`.
- `tools/starter-deck/ipa_en_UK.tsv`: the British IPA source subset for words covered by the vocabulary.
- `tools/starter-deck/ipa_overrides.tsv`: manually checked British IPA for phrases, missing entries, and ambiguous spellings.
- `tools/starter-deck/requirements.txt`: pinned dependencies for reproducible deck generation only; these are not Android runtime dependencies.
- `tools/starter-deck/generate_deck.py`: validates inputs, renders static audio, and creates the `.apkg`.
- `tools/starter-deck/test_generate_deck.py`: standard-library unit and package-content tests.
- `tools/starter-deck/NOTICE.md`: source revisions, voice model provenance, and redistribution notices.
- `AnkiDroid/src/main/assets/shanghai_junior_high_english.apkg`: generated deck package with all audio media.
- `AnkiDroid/src/main/java/com/ichi2/anki/IntroductionActivity.kt`: add a deck-install extra only for the local **Get Started** path.
- `AnkiDroid/src/main/java/com/ichi2/anki/DeckPicker.kt`: define the starter-deck extra, build setup-specific intents, run the installer after successful collection startup, and refresh the deck list afterward.
- `AnkiDroid/src/main/java/com/ichi2/anki/DefaultDeckInstaller.kt`: eligibility checks, asset copy, backend import, marker persistence, and temporary-file cleanup.
- `api/src/main/res/values/strings.xml`: user-facing import-failure message; use the existing `CommonString.retry` action.
- `AnkiDroid/src/test/java/com/ichi2/anki/IntroductionActivityTest.kt`: verify the onboarding intent flag.
- `AnkiDroid/src/test/java/com/ichi2/anki/DefaultDeckInstallerTest.kt`: verify collection gating, successful import, failure behavior, and duplicate-safe retry.
- `AnkiDroid/src/test/java/com/ichi2/anki/DeckPickerStartupTest.kt`: verify automatic startup integration and deck-list refresh.

## Task 1: Add the deterministic deck builder and unit tests

**Files:**
- Create: `tools/starter-deck/generate_deck.py`
- Create: `tools/starter-deck/requirements.txt`
- Create: `tools/starter-deck/test_generate_deck.py`

`requirements.txt` pins `genanki==0.13.1` and `piper-tts==1.4.2`.

**Interfaces:**
- `load_entries(tsv_path: Path, ipa_path: Path, overrides_path: Path) -> list[DeckEntry]` returns validated entries with English, IPA, Chinese, and Unit.
- `missing_pronunciations(entries: list[DeckEntry], ipa_path: Path, overrides_path: Path) -> list[str]` returns uncovered English entries for the content review report.
- `stable_guid(entry: DeckEntry) -> str` returns the same Anki GUID for the same English/Chinese/Unit source row across runs, while preserving homographs with distinct meanings or Units.
- `audio_filename(entry: DeckEntry) -> str` derives a repeatable, filesystem- and Anki-sound-safe WAV filename from the stable GUID (for example, `audio_<hex-guid>.wav`); keep the raw stable GUID as the note GUID.
- `render_audio(entries: list[DeckEntry], voice_model: Path, audio_dir: Path) -> dict[str, Path]` writes one WAV per entry using Piper.
- `write_package(entries: list[DeckEntry], audio_dir: Path, output_path: Path) -> None` writes the deck and the supplied sound media into a standard `.apkg`.
- The script CLI supports `--report-missing-ipa` with `--tsv`, `--ipa`, and `--overrides`, and package generation with those three inputs plus `--voice` and `--output`.

- [ ] **Step 1: Write parser and GUID tests**

```python
from dataclasses import dataclass
from pathlib import Path
import tempfile
import unittest

@dataclass(frozen=True)
class DeckEntry:
    english: str
    ipa: str
    chinese: str
    unit: str

class DeckBuilderTest(unittest.TestCase):
    def test_load_entries_keeps_unit_and_ipa(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            tsv = root / "words.tsv"
            tsv.write_text(
                "#separator:Tab\n#columns:English\tChinese\tUnit\nrelation\t关系\tUnit 1\n",
                encoding="utf-8",
            )
            ipa = root / "ipa.tsv"
            ipa.write_text("relation\t/rɪˈleɪʃən/\n", encoding="utf-8")
            overrides = root / "overrides.tsv"
            overrides.write_text("", encoding="utf-8")

            entries = load_entries(tsv, ipa, overrides)
            self.assertEqual((entries[0].english, entries[0].unit, entries[0].ipa),
                             ("relation", "Unit 1", "/rɪˈleɪʃən/"))

    def test_homographs_in_different_units_have_distinct_stable_guids(self):
        miss = DeckEntry("miss", "/mɪs/", "思念；错过", "Unit 21")
        title = DeckEntry("Miss", "/mɪs/", "小姐；老师", "Unit 29")
        self.assertEqual(stable_guid(miss), stable_guid(miss))
        self.assertNotEqual(stable_guid(miss), stable_guid(title))
```

- [ ] **Step 2: Run the tests and verify the missing implementation fails**

Run: `python3 -m unittest discover -s tools/starter-deck -p 'test_*.py' -v`
Expected: FAIL because the generator functions do not exist yet.

- [ ] **Step 3: Implement input validation and deterministic IDs**

Use Python's `csv` module with tab delimiters; skip the TSV's two Anki directive lines. Reject blank English, Chinese, or Unit fields, duplicate full source rows (`English`, `Chinese`, and `Unit`), missing IPA, and missing audio. Preserve homographs such as `miss` in Unit 21 and `Miss` in Unit 29 because they have different meanings and Units. Resolve phrases and ambiguous pronunciations through `ipa_overrides.tsv`. Use `genanki.guid_for("shanghai-junior-high", english.casefold(), chinese, unit)` for stable note GUIDs.

- [ ] **Step 4: Add package-generation tests with tiny local fixtures**

Create a two-entry fixture with short local WAV files, build a temporary package, open its `collection.anki2` with Python's `sqlite3`, and assert it contains two notes, two cards, both Unit tags, and sound references whose files exist in the package's media map.
Also assert `audio_filename()` is deterministic and contains only safe filename characters, even when the stable GUID contains characters such as `/` or `]`.

- [ ] **Step 5: Run the generator tests and confirm they pass**

Run: `python3 -m unittest discover -s tools/starter-deck -p 'test_*.py' -v`
Expected: PASS without downloading the voice model; tests use local fixture audio. Add a focused CLI test that invokes `--report-missing-ipa` against fixture files and verifies the reported missing entries. The same-spelling `miss`/`Miss` rows remain separate because their Chinese meanings and Units differ.

- [ ] **Step 6: Commit the builder and tests**

```bash
git add tools/starter-deck/generate_deck.py tools/starter-deck/requirements.txt tools/starter-deck/test_generate_deck.py
git commit -m "build: add deterministic vocabulary deck generator"
```

## Task 2: Prepare the 840-note package and licensing record

**Files:**
- Create: `tools/starter-deck/vocabulary.tsv`
- Create: `tools/starter-deck/ipa_en_UK.tsv`
- Create: `tools/starter-deck/ipa_overrides.tsv`
- Create: `tools/starter-deck/NOTICE.md`
- Create: `AnkiDroid/src/main/assets/shanghai_junior_high_english.apkg`

- [ ] **Step 1: Copy the reviewed TSV and resolve the IPA source revision**

Copy the reviewed TSV into `tools/starter-deck/vocabulary.tsv`. Retrieve the `en_UK` file from `open-dict-data/ipa-dict` at a recorded commit SHA, retain only pronunciations used by the TSV, and record that SHA and the applicable GPL-3.0 attribution in `NOTICE.md`.

- [ ] **Step 2: Review the vocabulary-to-IPA match report**

Run:

```bash
python3 tools/starter-deck/generate_deck.py \
  --tsv tools/starter-deck/vocabulary.tsv \
  --ipa tools/starter-deck/ipa_en_UK.tsv \
  --overrides tools/starter-deck/ipa_overrides.tsv \
  --report-missing-ipa
```

Add checked phrase pronunciations and any missing or ambiguous entries to `ipa_overrides.tsv`. Repeat until all 840 rows have one or more British IPA forms and no unresolved missing or ambiguous pronunciations. Retain both `miss`/`Miss` rows as distinct entries.

- [ ] **Step 3: Install the pinned content-tool dependencies in a temporary environment**

Run:

```bash
python3 -m venv /private/tmp/anki-starter-deck-venv
/private/tmp/anki-starter-deck-venv/bin/pip install -r tools/starter-deck/requirements.txt
/private/tmp/anki-starter-deck-venv/bin/python -m piper.download_voices en_GB-alba-medium --data-dir /private/tmp/anki-starter-voice
```

Keep the voice model outside the repository. Record the model card revision, dataset license, and required attribution in `NOTICE.md`; the repository and APK contain the rendered recordings, not the model weights.

- [ ] **Step 4: Generate and inspect the package**

Run:

```bash
/private/tmp/anki-starter-deck-venv/bin/python tools/starter-deck/generate_deck.py \
  --tsv tools/starter-deck/vocabulary.tsv \
  --ipa tools/starter-deck/ipa_en_UK.tsv \
  --overrides tools/starter-deck/ipa_overrides.tsv \
  --voice /private/tmp/anki-starter-voice/en_GB-alba-medium.onnx \
  --output AnkiDroid/src/main/assets/shanghai_junior_high_english.apkg
```

The CLI invokes `missing_pronunciations()` for its `--report-missing-ipa` mode. For package generation it calls `render_audio()` (which loads Piper once), writes WAV files under a temporary directory, then calls `write_package()` to create one `genanki.Note` and one card per entry. Use the `English`, `IPA`, `Chinese`, `Unit`, and `Audio` fields, with `[sound:<audio_filename(entry)>]` in `Audio`; put tags such as `Unit::1` on notes. The card front renders English, IPA, and Audio; the answer side renders Chinese and Unit.

- [ ] **Step 5: Verify all package contents and rerun tests**

Run the Python test suite and a package audit that checks 840 notes, 840 cards, 840 sound references, all 840 media files, stable GUIDs, and all Unit tags. Confirm no model weights or raw generation cache are in the repository.

- [ ] **Step 6: Commit source data, notices, and the generated package**

```bash
git add tools/starter-deck/vocabulary.tsv tools/starter-deck/ipa_en_UK.tsv tools/starter-deck/ipa_overrides.tsv tools/starter-deck/NOTICE.md AnkiDroid/src/main/assets/shanghai_junior_high_english.apkg
git commit -m "feat: bundle Shanghai junior-high English deck"
```

## Task 3: Carry the local-setup intent from onboarding

**Files:**
- Modify: `AnkiDroid/src/main/java/com/ichi2/anki/IntroductionActivity.kt`
- Modify: `AnkiDroid/src/main/java/com/ichi2/anki/DeckPicker.kt`
- Test: `AnkiDroid/src/test/java/com/ichi2/anki/IntroductionActivityTest.kt`

**Interfaces:**
- Add `DeckPicker.EXTRA_INSTALL_STARTER_DECK` and an `installStarterDeck: Boolean = false` parameter to `DeckPicker.getIntent()`. `IntroductionActivity.startDeckPicker()` passes true only when `result == RESULT_START_NEW`.
- The `RESULT_SYNC_PROFILE` intent sets `autoSync = true` and leaves `installStarterDeck` false. The default `installStarterDeck = false` keeps every other caller unchanged.

- [ ] **Step 1: Extend the Get Started test to assert the new extra**

```kotlin
assertThat(
    intent.getBooleanExtra(DeckPicker.EXTRA_INSTALL_STARTER_DECK, false),
    equalTo(true),
)
```

Add an intent-builder assertion that `DeckPicker.getIntent(context, autoSync = true)` carries `EXTRA_SYNC_FROM_LOGIN` and leaves `EXTRA_INSTALL_STARTER_DECK` false.

- [ ] **Step 2: Run the focused test and verify the new assertion fails**

Run: `./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.IntroductionActivityTest`
Expected: FAIL because the extra is not defined or attached yet.

- [ ] **Step 3: Add the explicit intent extra for local setup only**

Define `EXTRA_INSTALL_STARTER_DECK` in `DeckPicker` and set it in `IntroductionActivity.startDeckPicker()` only when `result == RESULT_START_NEW`. Keep `EXTRA_SYNC_FROM_LOGIN` behavior unchanged.

- [ ] **Step 4: Run the focused onboarding tests**

Run: `./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.IntroductionActivityTest`
Expected: PASS for Get Started and sync behavior.

- [ ] **Step 5: Commit the onboarding intent change**

```bash
git add AnkiDroid/src/main/java/com/ichi2/anki/IntroductionActivity.kt AnkiDroid/src/main/java/com/ichi2/anki/DeckPicker.kt AnkiDroid/src/test/java/com/ichi2/anki/IntroductionActivityTest.kt
git commit -m "feat: mark new local setup for starter deck"
```

## Task 4: Implement the guarded, duplicate-safe package installer

**Files:**
- Create: `AnkiDroid/src/main/java/com/ichi2/anki/DefaultDeckInstaller.kt`
- Test: `AnkiDroid/src/test/java/com/ichi2/anki/DefaultDeckInstallerTest.kt`

**Interfaces:**
- `internal class DefaultDeckInstaller(context: Context, packageAsset: String = ASSET_NAME)`
- `suspend fun installIfEligible(requestedByLocalSetup: Boolean): InstallResult`
- `InstallResult` has `Installed`, `AlreadyInstalled`, and `SkippedNonEmptyCollection` outcomes; import exceptions are propagated for the activity to display and retry.

- [ ] **Step 1: Write installer eligibility tests**

Cover: no intent request skips; an already-installed preference skips; a non-empty collection skips; a fresh empty local collection imports. Use the existing Robolectric collection test fixture and the packaged asset.

- [ ] **Step 2: Run the focused installer test and verify it fails**

Run: `./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.DefaultDeckInstallerTest`
Expected: FAIL because the installer does not exist.

- [ ] **Step 3: Implement eligibility, temporary asset copying, and backend import**

Check the explicit request and success preference first. Require `withCol { isEmpty }` for a first attempt; if `PREF_DEFAULT_DECK_IMPORT_STARTED` is true, allow the explicit retry to continue after a prior partial import. Copy `shanghai_junior_high_english.apkg` from `context.assets` to `cacheDir`, mark the attempt started, construct `ImportAnkiPackageRequest` for that path, call the existing undoable backend package-import operation, and delete the temporary file in `finally`. On success, synchronously save `PREF_DEFAULT_DECK_IMPORTED` and clear the in-progress preference.

- [ ] **Step 4: Add retry/idempotency and failure tests**

Import the same package once, simulate an exception before saving the success marker, then explicitly retry with the in-progress marker set; assert note/card counts stay at 840 and the completion marker is saved. Use a missing asset name to force an early read failure; assert no success marker is saved and a later valid retry from the still-empty collection can import.

- [ ] **Step 5: Run the installer test suite**

Run: `./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.DefaultDeckInstallerTest`
Expected: PASS, including the re-import case.

- [ ] **Step 6: Commit the installer and tests**

```bash
git add AnkiDroid/src/main/java/com/ichi2/anki/DefaultDeckInstaller.kt AnkiDroid/src/test/java/com/ichi2/anki/DefaultDeckInstallerTest.kt
git commit -m "feat: import bundled deck into empty local collections"
```

## Task 5: Connect startup, refresh, and retry feedback

**Files:**
- Modify: `AnkiDroid/src/main/java/com/ichi2/anki/DeckPicker.kt`
- Modify: `api/src/main/res/values/strings.xml`
- Test: `AnkiDroid/src/test/java/com/ichi2/anki/DeckPickerStartupTest.kt`

**Interfaces:**
- `DeckPicker` invokes `DefaultDeckInstaller.installIfEligible()` only after `StartupResponse.Success` and only when `EXTRA_INSTALL_STARTER_DECK` is true.
- For the requested local setup, run the installer in a lifecycle coroutine before `showStartupScreensAndDialogs()` can start automatic sync. Continue normal startup whether installation succeeds or fails. On success, refresh the deck list. On import failure, keep the activity available, show a localized failure snackbar, and attach the existing `CommonString.retry` action to run the same guarded installer again.

- [ ] **Step 1: Add startup integration tests**

Verify that an empty local collection launched with the extra receives the 840-card deck, a launch without the extra does not, and a collection containing a note remains unchanged. Verify a failed package import leaves the collection open and exposes a retry action.

- [ ] **Step 2: Run the focused startup test and verify the new cases fail**

Run: `./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.DeckPickerStartupTest`
Expected: FAIL for starter-deck cases before the startup hook exists.

- [ ] **Step 3: Add the localized failure text and startup hook**

Use the app's API resource string file for the failure message. Call the installer after successful startup, refresh the deck list after a successful import, and show a retry snackbar on failure without letting the exception escape startup handling.

- [ ] **Step 4: Run focused startup and onboarding tests**

Run: `./gradlew :AnkiDroid:testFullDebugUnitTest --tests com.ichi2.anki.DeckPickerStartupTest --tests com.ichi2.anki.IntroductionActivityTest`
Expected: PASS for import gating, refresh, and sync isolation.

- [ ] **Step 5: Commit startup integration and failure feedback**

```bash
git add AnkiDroid/src/main/java/com/ichi2/anki/DeckPicker.kt api/src/main/res/values/strings.xml AnkiDroid/src/test/java/com/ichi2/anki/DeckPickerStartupTest.kt
git commit -m "feat: install starter deck during local startup"
```

## Task 6: Run project validation and verify APK packaging

**Files:**
- No new source files; generated APK output remains under `AnkiDroid/build/outputs/`.

- [ ] **Step 1: Run Python deck-generation tests**

Run: `python3 -m unittest discover -s tools/starter-deck -p 'test_*.py' -v`
Expected: PASS.

- [ ] **Step 2: Run the complete AnkiDroid unit-test task**

Run: `./gradlew :AnkiDroid:testFullDebugUnitTest`
Expected: PASS, including the new startup and package-import tests.

- [ ] **Step 3: Build the full debug APK**

Run: `./gradlew :AnkiDroid:assembleFullDebug`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Confirm the deck asset is inside the APK**

Run:

```bash
FULL_DEBUG_APK="$(find AnkiDroid/build/outputs/apk -path '*full/debug*' -name '*.apk' -print -quit)"
test -n "$FULL_DEBUG_APK"
unzip -l "$FULL_DEBUG_APK" | rg 'shanghai_junior_high_english\.apkg'
```

Expected: the Full Debug APK contains exactly one bundled package asset.

- [ ] **Step 5: Verify offline media availability and review repository state**

With a connected Android emulator, install the Full Debug APK, disable network access, complete **Get Started**, open a vocabulary card, and play its sound. Confirm the pronunciation plays. Then run `git diff --check` and `git status --short --branch`; confirm no Piper model, temporary WAV directory, or unrelated source files were added. If no emulator is available, record the offline playback check as unverified and rely on the package-import test confirming that each sound file is present in the collection media store.
