"""Build the Shanghai vocabulary package with build-time British audio.

Audio files are named ``stable_guid(entry).encode('utf-8').hex() + '.wav'``.
The GUID is hex-encoded because Anki GUIDs may contain path separators.
Pronunciation TSVs contain English and IPA columns without a header; exact
spelling wins over case-insensitive lookup; overrides win at each lookup tier.
No voice models are downloaded by this module.
"""

from dataclasses import dataclass
from pathlib import Path
import argparse
import csv
import html
import json
import re
import tempfile
import wave

import genanki


@dataclass(frozen=True)
class DeckEntry:
    english: str
    ipa: str
    chinese: str
    unit: str


def _source_key(entry: DeckEntry) -> tuple:
    return (entry.english.strip().casefold(), entry.chinese.strip(), entry.unit.strip())


def stable_guid(entry: DeckEntry) -> str:
    """Keep note identity independent of IPA corrections and audio regeneration."""
    return genanki.guid_for('shanghai-junior-high', *_source_key(entry))


def _read_tsv(path: Path):
    with path.open(encoding='utf-8-sig', newline='') as source:
        for line_number, row in enumerate(csv.reader(source, delimiter='\t'), 1):
            if not row or (len(row) == 1 and not row[0].strip()):
                continue
            if row[0].startswith('#'):
                continue
            yield line_number, [field.strip() for field in row]


def _pronunciations(path: Path) -> dict:
    result = {}
    for line_number, row in _read_tsv(path):
        if len(row) != 2 or not all(row):
            raise ValueError(f'{path}:{line_number}: expected English and IPA')
        english, ipa = row
        if english in result and result[english] != ipa:
            raise ValueError(f'{path}:{line_number}: conflicting IPA for {english}')
        result[english] = ipa
    return result


def _lookup(english: str, source: dict, overrides: dict) -> str:
    for pronunciations in (overrides, source):
        if english in pronunciations:
            return pronunciations[english]
    for pronunciations in (overrides, source):
        matches = {ipa for word, ipa in pronunciations.items()
                   if word.casefold() == english.casefold()}
        if len(matches) == 1:
            return matches.pop()
    return ''


def missing_pronunciations(entries: list[DeckEntry], ipa_path: Path,
                           overrides_path: Path) -> list[str]:
    """Report uncovered spellings in source order, without repeated entries."""
    source = _pronunciations(ipa_path)
    overrides = _pronunciations(overrides_path)
    return list(dict.fromkeys(entry.english for entry in entries
                              if not _lookup(entry.english.strip(), source, overrides)))


def _validate_entries(entries: list[DeckEntry], require_ipa: bool = True) -> None:
    seen = set()
    for entry in entries:
        if not all((entry.english.strip(), entry.chinese.strip(), entry.unit.strip())):
            raise ValueError('English, Chinese, and Unit must not be blank')
        if require_ipa and not entry.ipa.strip():
            raise ValueError(f'Missing IPA for {entry.english}')
        if not re.fullmatch(r'Unit [1-9][0-9]*', entry.unit):
            raise ValueError(f'Expected Unit N, got {entry.unit!r}')
        key = _source_key(entry)
        if key in seen:
            raise ValueError(f'Duplicate source row: {entry.english}, {entry.unit}')
        seen.add(key)


def _load_entries(tsv_path: Path, ipa_path: Path, overrides_path: Path,
                  require_ipa: bool) -> list[DeckEntry]:
    source = _pronunciations(ipa_path)
    overrides = _pronunciations(overrides_path)
    entries = []
    for line_number, row in _read_tsv(tsv_path):
        if len(row) != 3:
            raise ValueError(f'{tsv_path}:{line_number}: expected English, Chinese, Unit')
        english, chinese, unit = row
        entries.append(DeckEntry(english, _lookup(english, source, overrides), chinese, unit))
    _validate_entries(entries, require_ipa=require_ipa)
    return entries


def load_entries(tsv_path: Path, ipa_path: Path, overrides_path: Path) -> list[DeckEntry]:
    return _load_entries(tsv_path, ipa_path, overrides_path, require_ipa=True)


def audio_filename(entry: DeckEntry) -> str:
    """Encode the stable note GUID for safe file paths and Anki sound syntax."""
    return stable_guid(entry).encode('utf-8').hex() + '.wav'


def render_audio(entries: list[DeckEntry], voice_model: Path, audio_dir: Path) -> dict[str, Path]:
    """Render one WAV per GUID with a supplied local Piper model and config."""
    _validate_entries(entries)
    if not voice_model.is_file():
        raise FileNotFoundError(voice_model)
    from piper import PiperVoice

    voice = PiperVoice.load(voice_model)
    audio_dir.mkdir(parents=True, exist_ok=True)
    rendered = {}
    for entry in entries:
        path = audio_dir / audio_filename(entry)
        with wave.open(str(path), 'wb') as output:
            voice.synthesize_wav(entry.english, output)
        rendered[stable_guid(entry)] = path
    return rendered


def write_package(entries: list[DeckEntry], audio_dir: Path, output_path: Path) -> None:
    """Write one card per entry, using existing WAVs from ``render_audio``.

    Model/deck IDs and note/card database timestamps stay fixed across builds.
    ZIP metadata is managed by genanki; byte-for-byte archive identity is not
    promised, while note GUIDs remain stable for safe repeated imports.
    """
    _validate_entries(entries)
    audio_paths = [audio_dir / audio_filename(entry) for entry in entries]
    for path in audio_paths:
        if not path.is_file() or path.stat().st_size == 0:
            raise ValueError(f'Missing audio: {path}')
    template_path = (Path(__file__).resolve().parents[2] /
                     'AnkiDroid/src/main/assets/starter-deck/shanghai-template.json')
    presentation = json.loads(template_path.read_text(encoding='utf-8'))
    model = genanki.Model(
        presentation['modelId'],
        'Shanghai Junior High English',
        fields=[{'name': name} for name in ['English', 'IPA', 'Chinese', 'Unit', 'Audio']],
        templates=[{
            'name': 'English to Chinese',
            'qfmt': presentation['qfmt'],
            'afmt': presentation['afmt'],
        }],
        css=presentation['css'],
    )
    deck = genanki.Deck(1761494402, '上海初中英语词汇')
    for entry, path in zip(entries, audio_paths):
        deck.add_note(genanki.Note(
            model=model,
            fields=[html.escape(field) for field in
                    (entry.english, entry.ipa, entry.chinese, entry.unit)]
                   + [f'[sound:{path.name}]'],
            tags=['Unit::' + entry.unit.split()[1]],
            guid=stable_guid(entry),
        ))
    package = genanki.Package(deck)
    package.media_files = [str(path) for path in audio_paths]
    output_path.parent.mkdir(parents=True, exist_ok=True)
    package.write_to_file(str(output_path), timestamp=1761494400)


def main(argv=None) -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--tsv', required=True, type=Path)
    parser.add_argument('--ipa', required=True, type=Path)
    parser.add_argument('--overrides', required=True, type=Path)
    parser.add_argument('--report-missing-ipa', action='store_true')
    parser.add_argument('--voice', type=Path)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args(argv)
    if not args.report_missing_ipa and (args.voice is None or args.output is None):
        parser.error('package generation requires --voice and --output')
    try:
        if args.report_missing_ipa:
            entries = _load_entries(args.tsv, args.ipa, args.overrides, require_ipa=False)
            for english in missing_pronunciations(entries, args.ipa, args.overrides):
                print(english)
        else:
            entries = load_entries(args.tsv, args.ipa, args.overrides)
            with tempfile.TemporaryDirectory(prefix='shanghai-deck-audio-') as temp_dir:
                audio_dir = Path(temp_dir)
                render_audio(entries, args.voice, audio_dir)
                write_package(entries, audio_dir, args.output)
    except (ValueError, OSError) as error:
        parser.error(str(error))


if __name__ == '__main__':
    main()
