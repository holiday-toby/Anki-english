# Default Shanghai Junior High English Deck

**Status:** Proposed design for user review
**Date:** 2026-10-27

## Goal

On a fresh local setup, AnkiDroid automatically adds a useful English vocabulary deck so the user can begin studying without importing a file manually. The deck works offline and remains a normal Anki deck that users can study, edit, export, or delete.

## Scope

- Package the Shanghai junior-high vocabulary deck in the AnkiDroid APK as a standard `.apkg` asset.
- The current reviewed TSV has 840 entries and preserves the `Unit` field. Each entry becomes one note and one card in a single deck.
- Include British English IPA and pre-rendered British English audio as media in the package. The app must not need a network connection or a separately installed Android speech voice to display IPA or play these recordings.
- Preserve attribution and license notices for IPA data and the selected speech voice in the source project and package-generation materials.
- Begin automatic import only when the user selects **Get Started** for a local collection, that collection is empty, and the starter deck has not already been installed.
- If that same import attempt started but did not complete, an explicit retry may continue even if the failed attempt already added notes. Retry the same package with stable note GUIDs so the backend recognizes notes from the earlier attempt.
- Do not start a new import in an AnkiWeb-synced collection, a non-empty collection, or an existing collection opened after an app update.

## User experience

The deck is named **上海初中英语词汇表**. The front shows the English word or phrase, British IPA, and an audio playback control. The answer side shows the Chinese meaning and Unit. `Unit` remains a note field and is also represented with tags such as `Unit::1` so users can filter or create filtered decks by unit. The spelling and Chinese meaning come from the reviewed TSV; pronunciations are matched against the British IPA source and checked for missing or ambiguous entries before packaging.

If automatic import fails, the collection remains usable. AnkiDroid reports that the starter deck could not be installed and offers a retry. The app records installation as complete only after a successful import. Keep the generated package note GUIDs stable across builds. The Anki package importer recognizes notes already imported from that package, so retrying after an interrupted completion-marker write must not create duplicate notes.

## Architecture and data flow

1. Keep the reviewed TSV, pronunciation source, generation script, and attribution notices under `tools/starter-deck/`. Add a repeatable generation step that enriches entries with IPA and audio references, then builds a standard `.apkg` with its media. Keep note GUIDs stable across generated package revisions.
2. Store the generated package under `AnkiDroid/src/main/assets/` so the normal Android asset packaging includes it in APK/AAB builds. Do not bundle a speech model or rely on runtime TTS; only the rendered word recordings and the IPA text are shipped.
3. When the user chooses **Get Started**, pass an explicit starter-deck intent to `DeckPicker`. After the new collection is open, check the one-time installation marker and collection emptiness before the first attempt. Persist an in-progress marker before invoking the backend. A retry of that recorded attempt may bypass the empty-collection check; copy the same package from assets to a temporary readable file and import through the existing backend Anki-package import API.
4. Persist success only after the backend confirms import. Clean up the temporary package on success or failure. If the process stops after import but before saving the marker, retry the same package; stable note GUIDs let the backend recognize imported notes and skip duplicates.
5. The AnkiWeb login/sync path does not carry the starter-deck intent, so synchronized collections are not modified by this feature.

## Content and licensing

- British IPA candidate source: `open-dict-data/ipa-dict` (`en_UK`). Its repository says UK IPA derives from `ipacards` under GPL-3.0; preserve the applicable notice and source attribution. Source: <https://github.com/open-dict-data/ipa-dict>.
- British audio candidate: the `en_GB-alba-medium` voice from Piper Voices. Its model card identifies the Edinburgh speech dataset and CC BY 4.0 terms. Generate audio during content preparation and include the required attribution and license notice. Do not ship the model weights or a TTS runtime. Source: <https://huggingface.co/rhasspy/piper-voices/blob/main/en/en_GB/alba/medium/MODEL_CARD>.
- Before packaging, check that each pronunciation/audio source and its terms cover the intended redistribution. Record the exact source revision and notices alongside the deck-generation inputs.

## Failure handling and safety

- A package read or import error must not block opening or studying the collection.
- Do not mark the deck installed after a failed or interrupted import; retain an in-progress marker only for that requested attempt.
- Permit an explicit retry of the in-progress attempt on a collection that may contain notes from the failed attempt; stable package GUIDs prevent duplicate notes. A new attempt still requires an empty collection.
- Do not start this import on update or sync. Users may remove the deck after installation without affecting other decks.
- The imported deck is ordinary collection data; it has no background networking or separate storage permissions.

## Validation criteria

- A fresh **Get Started** setup imports the deck once, including all 840 entries, Unit values, IPA, and playable audio.
- An AnkiWeb sync setup does not import the deck.
- An existing or non-empty collection does not receive the deck automatically.
- A failed import leaves the collection usable and supports retry; retry does not duplicate cards after a partial or completed package import whose success marker was not saved.
- The generated `.apkg` is present in the built APK/AAB and its audio plays with network access disabled.
- Automated tests cover setup-path selection, empty-collection gating, success-marker behavior, and retry/idempotency. Run relevant existing build and test checks after implementation.

## Alternatives considered

1. **Bundled `.apkg`, imported on fresh local setup (recommended).** Uses Anki's standard package format, carries media, and keeps import behavior isolated from sync and existing collections.
2. **Ask whether to install the deck during onboarding.** Safer for users who do not want this content, but does not meet the requested default-import behavior.
3. **Create a seeded collection template instead of importing a package.** Couples the feature to collection creation and makes the starter content harder to maintain and distribute as a normal deck.

## Out of scope

- Changing Anki's scheduling algorithm or card review flow.
- Automatically adding the deck to existing users' collections.
- Bundling a general-purpose speech model or changing Android system TTS settings.
- Adding further subject decks in this change.
