#!/usr/bin/env python3
"""Build a portable static site from the bundled Shanghai vocabulary deck."""

from collections import Counter
from hashlib import sha256
from html import unescape
import json
from pathlib import Path
import re
import shutil
import sqlite3
import tempfile
from zipfile import ZipFile


HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
DECK = ROOT / 'AnkiDroid/src/main/assets/shanghai_junior_high_english.apkg'
STARTER = ROOT / 'tools/starter-deck'
OUTPUT = ROOT / 'build/outputs/vocabulary-web'


def generate(site):
    shutil.copytree(HERE / 'site', site)
    audio = site / 'audio'
    audio.mkdir()
    words = []

    with ZipFile(DECK) as deck, tempfile.TemporaryDirectory() as temporary:
        media = {name: member for member, name in json.loads(deck.read('media')).items()}
        database = Path(deck.extract('collection.anki2', temporary))
        with sqlite3.connect(f'{database.as_uri()}?mode=ro', uri=True) as connection:
            notes = connection.execute('SELECT guid, flds FROM notes ORDER BY id').fetchall()

        for guid, fields in notes:
            word, ipa, meaning, label, sound = fields.split('\x1f')
            unit = re.fullmatch(r'Unit ([1-9][0-9]*)', label)
            recording = re.fullmatch(r'\[sound:([a-f0-9]+\.wav)\]', sound)
            if not (word and ipa and meaning and unit and recording):
                raise ValueError(f'Invalid word, unit, or pronunciation for note {guid!r}')
            name = recording[1]
            (audio / name).write_bytes(deck.read(media[name]))
            words.append(dict(
                id=guid, word=unescape(word), ipa=unescape(ipa), meaning=unescape(meaning),
                unit=int(unit[1]), audio=name,
            ))

    expected_units = {unit: 28 for unit in range(1, 31)}
    if Counter(word['unit'] for word in words) != expected_units:
        raise ValueError('Expected 840 vocabulary entries, 28 in each of Units 1–30')
    if len({word['id'] for word in words}) != len(words) or len(list(audio.iterdir())) != len(words):
        raise ValueError('Each word must have a unique note ID and its own recording')

    payload = json.dumps(words, ensure_ascii=False, separators=(',', ':'))
    (site / 'words.js').write_text(f'globalThis.VOCABULARY = {payload};\n', encoding='utf-8')
    notices = site / 'notices'
    notices.mkdir()
    for name in ('NOTICE.md', 'vocabulary.tsv', 'ipa_en_UK.tsv', 'ipa_overrides.tsv'):
        shutil.copyfile(STARTER / name, notices / name)
    shutil.copyfile(ROOT / 'COPYING', notices / 'COPYING')
    notice = notices / 'NOTICE.md'
    notice.write_text(notice.read_text(encoding='utf-8').replace('../../COPYING', './COPYING'), encoding='utf-8')

    worker = site / 'sw.js'
    release = sha256(DECK.read_bytes())
    for asset in sorted(site.glob('*')):
        if asset.is_file():
            release.update(asset.name.encode())
            release.update(asset.read_bytes())
    worker.write_text(worker.read_text().replace('BUILD_VERSION', release.hexdigest()[:16]), encoding='utf-8')
    return len(words)


def main():
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='vocabulary-web-', dir=OUTPUT.parent) as temporary:
        site = Path(temporary) / 'site'
        count = generate(site)
        archive = Path(shutil.make_archive(str(Path(temporary) / 'shanghai-vocabulary'), 'zip', site))
        if OUTPUT.exists():
            shutil.rmtree(OUTPUT)
        site.rename(OUTPUT)
        archive.replace(OUTPUT.with_suffix('.zip'))
    print(f'Built {count} words and recordings in {OUTPUT.relative_to(ROOT)}/')
    print(f'Deployment ZIP: {OUTPUT.with_suffix(".zip").relative_to(ROOT)}')


if __name__ == '__main__':
    main()
