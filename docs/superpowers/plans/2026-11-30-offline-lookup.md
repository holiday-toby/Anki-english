# Offline vocabulary lookup implementation plan

> **For agentic workers:** Use focused task verification and work only in the assigned files.

**Goal:** Open the native lookup home on normal launch, search a bundled vocabulary index and save or reuse an Anki card in one tap.

**Architecture:** A versioned read-only SQLite dictionary keeps lookup separate from the Anki collection. A collection service saves notes or marks existing notes using the existing serialized Anki operations. A native Activity and lifecycle-aware state expose search, the saved-card browser and the existing Unit path.

**Tech stack:** Android Views and Material components, SQLite, Kotlin coroutines, existing Anki collection and media APIs. The dictionary builder uses Python stdlib.

## Global constraints

- Keep work on `ldh` and retain the supplied design drafts. Use the revised search-home design with a yellow 「选单元」 FAB opening the original Unit path. The path retains its numeric picker.
- Search works offline with exact, prefix and known inflection matches. Include every existing curated Unit entry. Supplemental dictionary source and license are included in the app assets. Only show English part-of-speech abbreviations. Preserve existing IPA and audio for original notes.
- Save only on 「加入词库」. Preserve existing note identities, card scheduling, Unit tags, source decks and review history. Distinguish different meanings such as `miss` and `Miss`. Create one card for each new saved entry. Keep duplicate checking and save in the same collection operation.
- Verify user-facing state in a collection fixture, offline lookup with bundled bytes, the Unit navigation, and an APK build.

## Shared interfaces

Kotlin package `com.ichi2.anki.lookup` contains `internal data class LookupEntry(val id: String, val word: String, val ipa: String, val meaning: String, val unit: Int?, val audio: String)` and `internal data class LookupSaveResult(val noteId: NoteId, val studyDeckId: DeckId?)`. Starter IDs are `starter:<Anki note GUID>`. Supplement IDs are stable namespaced lexicon keys. `meaning` is plain text with optional abbreviated word class at the start of a sense line, and `audio` is the existing bare media filename or empty.

### Task 1: Compile the offline index

- [x] Create `tools/starter-deck/build_lookup_index.py` and its focused test. Input is the repo's existing APKG and a pinned public ECDICT CSV release or commit. Read existing entries by GUID from the package rather than regenerating them.
- [x] Write `AnkiDroid/src/main/assets/lookup/dictionary-v1.sqlite.gz`, `entries(id TEXT PRIMARY KEY, word TEXT NOT NULL, search_key TEXT NOT NULL, ipa TEXT NOT NULL, meaning TEXT NOT NULL, unit INTEGER, audio TEXT NOT NULL, rank INTEGER NOT NULL)` and `aliases(search_key TEXT NOT NULL, entry_id TEXT NOT NULL)`. Index `entries(search_key, rank, id)` and `aliases(search_key, entry_id)`. Normalize by NFKC, folding straight/curly apostrophes, casefolding and collapsing whitespace. Bundle license/provenance. Select about 20k useful common terms, include `play` and `go`, and preserve aliases such as `went`.
- [x] Verify every original GUID, meaning, Unit, audio lookup and both forms of `miss`; verify `play`, `went` and prefix data.

### Task 2: Save and reuse cards

- [x] Create `LookupLibrary.kt` and `LookupLibraryTest.kt` in the `lookup` package. Expose `LookupLibrary.save(entry: LookupEntry): LookupSaveResult`, `LookupLibrary.saved(entries: List<LookupEntry>): Map<String, LookupSaveResult>` as suspend functions, plus a constant saved-tag search for the browser. Persist saved status as Anki tags. Anchor existing starter cards by GUID; safely reuse other exact equivalent cards where the fields can be identified. Distinct meanings remain distinct.
- [x] Reuse serialized collection operations and Anki note insertion for one new card with a dedicated note type in the `查词词库` deck. Render abbreviated terms on answer, use optional offline media when available. Return study deck only when the saved card belongs to the lookup deck. Tests cover previously reviewed starter card, different senses, and repeated save of a supplemental entry.

### Task 3: Native home and navigation

- [x] Create `LookupDictionary.kt`, `LookupActivity.kt` and source-scoped resources. Ship indexed exact, prefix and alias search. Keep recent queries local and render all available details with save feedback. Wire Wordbook to the saved tag and Statistics to the existing screen. An explicit review action opens the lookup deck when available.
- [x] Wire the normal launcher to the lookup home after existing initialization. Retain the original Unit path and its picker. Resolve the actual built-in deck independent of the currently selected deck, and keep the search state across Back and recreation. Preserve normal import, reviewer and shortcut navigation.
- [x] Run focused dictionary, save, startup, Unit history and reviewer checks. Assemble and inspect the APK for the bundled dictionary, then verify the resulting tree.

## Verification

- `:AnkiDroid:testFullDebugUnitTest` passed 157 tests across 16 selected suites, covering startup, import, offline lookup, saving and reuse, Unit study and the reviewer. The UI test enters an actual query and saves through the visible action. The reuse test compares card rows and review log rows before and after tagging.
- `PYTHONDONTWRITEBYTECODE=1 /private/tmp/ldh-botanical-python/bin/python -m unittest discover -s tools/starter-deck` passed 19 tests.
- Scoped Kotlin style checks, `:AnkiDroid:assembleFullDebug` and Android APK signature verification passed. The APK contains 20,840 local entries and 22,997 inflection links. The embedded starter deck matches the original archive by SHA-256.
- Build and test output is in `build/outputs/lookup/validation.log`. A real phone and acoustic playback are pending device verification. The starter audio is reused from the original deck. The 20,000 supplemental entries use the dictionary data and have no bundled audio.

Command used for Android validation from the worktree root, with the scoped style script renamed below to its archived location.

```sh
JAVA_HOME=/Users/duanhao.ling/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home ./gradlew --offline --no-configuration-cache -I build/outputs/lookup/scoped-ktlint.gradle --max-workers=3 -x :AnkiDroid:installGitHook :AnkiDroid:ktlintMainSourceSetCheck :AnkiDroid:ktlintTestSourceSetCheck :AnkiDroid:testFullDebugUnitTest --tests 'com.ichi2.anki.lookup.*' --tests 'com.ichi2.anki.unitstudy.*' --tests com.ichi2.anki.DeckPickerStartupTest --tests com.ichi2.anki.IntroductionActivityTest --tests com.ichi2.anki.IntentHandlerTest --tests com.ichi2.anki.IntentHandlerImportTest --tests com.ichi2.anki.DefaultDeckTemplateUpdaterTest --tests com.ichi2.anki.DefaultDeckInstallerTest --tests com.ichi2.anki.ReviewerAppearanceTest :AnkiDroid:assembleFullDebug
```
