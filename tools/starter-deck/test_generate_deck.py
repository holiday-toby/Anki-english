from pathlib import Path
import tempfile
import unittest

from generate_deck import DeckEntry, load_entries, stable_guid


class DeckBuilderTest(unittest.TestCase):
    def test_load_entries_keeps_unit_and_ipa(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            tsv = root / 'words.tsv'
            tsv.write_text(
                '#separator:Tab\n#columns:English\tChinese\tUnit\nrelation\t关系\tUnit 1\n',
                encoding='utf-8',
            )
            ipa = root / 'ipa.tsv'
            ipa.write_text('relation\t/rɪˈleɪʃən/\n', encoding='utf-8')
            overrides = root / 'overrides.tsv'
            overrides.write_text('', encoding='utf-8')
            entries = load_entries(tsv, ipa, overrides)
            self.assertEqual((entries[0].english, entries[0].unit, entries[0].ipa),
                             ('relation', 'Unit 1', '/rɪˈleɪʃən/'))

    def test_homographs_in_different_units_have_distinct_stable_guids(self):
        miss = DeckEntry('miss', '/mɪs/', '思念；错过', 'Unit 21')
        title = DeckEntry('Miss', '/mɪs/', '小姐；老师', 'Unit 29')
        self.assertEqual(stable_guid(miss), stable_guid(miss))
        self.assertNotEqual(stable_guid(miss), stable_guid(title))


class ValidationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.tsv = self.root / 'words.tsv'
        self.ipa = self.root / 'ipa.tsv'
        self.overrides = self.root / 'overrides.tsv'
        self.ipa.write_text('miss\t/mɪs/\n', encoding='utf-8')
        self.overrides.write_text('', encoding='utf-8')

    def load(self, rows):
        self.tsv.write_text('#separator:Tab\n#columns:English\tChinese\tUnit\n' + rows,
                            encoding='utf-8')
        return load_entries(self.tsv, self.ipa, self.overrides)

    def test_preserves_homographs_and_override_precedence(self):
        self.overrides.write_text('Miss\t/mɪs title/\nlook after\t/lʊk ˈɑːftə/\n', encoding='utf-8')
        entries = self.load('miss\t思念；错过\tUnit 21\nMiss\t小姐；老师\tUnit 29\n'
                            'look after\t照顾\tUnit 1\n')
        self.assertEqual([e.ipa for e in entries], ['/mɪs/', '/mɪs title/', '/lʊk ˈɑːftə/'])
        self.assertEqual([e.english for e in entries], ['miss', 'Miss', 'look after'])

    def test_rejects_blank_fields_malformed_rows_and_duplicate_source_rows(self):
        for rows in ('\t错过\tUnit 21\n', 'miss\t \tUnit 21\n', 'miss\t错过\t \n',
                     'miss\t错过\n', 'miss\t错过\tUnit 21\textra\n',
                     'miss\t错过\tUnit 21\nmiss\t错过\tUnit 21\n'):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                self.load(rows)

    def test_rejects_missing_ipa(self):
        with self.assertRaisesRegex(ValueError, 'IPA'):
            self.load('uncovered\t未覆盖\tUnit 1\n')

    def test_reports_missing_pronunciations_from_sources(self):
        from generate_deck import missing_pronunciations
        self.overrides.write_text('look after\t/lʊk ˈɑːftə/\n', encoding='utf-8')
        entries = [DeckEntry(word, '', '意思', 'Unit 1')
                   for word in ['miss', 'look after', 'absent', 'absent']]
        self.assertEqual(missing_pronunciations(entries, self.ipa, self.overrides), ['absent'])

    def test_guid_normalizes_english_but_keeps_meaning_and_unit(self):
        base = DeckEntry(' miss ', '/mɪs/', '错过', 'Unit 21')
        self.assertEqual(stable_guid(base), stable_guid(DeckEntry('MISS', '', '错过', 'Unit 21')))
        self.assertNotEqual(stable_guid(base), stable_guid(DeckEntry('miss', '', '思念', 'Unit 21')))
        self.assertNotEqual(stable_guid(base), stable_guid(DeckEntry('miss', '', '错过', 'Unit 29')))


class PackageTest(unittest.TestCase):
    def test_package_contains_notes_cards_unit_tags_and_sound_media(self):
        import json
        import sqlite3
        import wave
        import zipfile
        from generate_deck import write_package
        entries = [DeckEntry('miss', '/mɪs/', '思念；错过', 'Unit 21'),
                   DeckEntry('Miss', '/mɪs/', '小姐；老师', 'Unit 29')]
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            for entry in entries:
                with wave.open(str(root / (stable_guid(entry).encode('utf-8').hex() + '.wav')), 'wb') as wav:
                    wav.setparams((1, 2, 22050, 0, 'NONE', 'not compressed'))
                    wav.writeframes(b'\0\0' * 100)
            output = root / 'deck.apkg'
            write_package(entries, root, output)
            with zipfile.ZipFile(output) as archive:
                media = json.loads(archive.read('media'))
                self.assertEqual(len(media), 2)
                for name in media:
                    self.assertTrue(archive.read(name).startswith(b'RIFF'))
                database = root / 'collection.anki2'
                database.write_bytes(archive.read('collection.anki2'))
            with sqlite3.connect(database) as connection:
                notes = connection.execute('select guid, flds, tags from notes').fetchall()
                self.assertEqual(connection.execute('select count(*) from cards').fetchone()[0], 2)
                self.assertEqual(len(notes), 2)
                by_english = {fields.split('\x1f')[0]: (guid, fields.split('\x1f'), tags)
                              for guid, fields, tags in notes}
                for entry, tag in zip(entries, ['Unit::21', 'Unit::29']):
                    guid, fields, tags = by_english[entry.english]
                    self.assertEqual(guid, stable_guid(entry))
                    self.assertEqual(fields[:4], [entry.english, entry.ipa, entry.chinese, entry.unit])
                    self.assertIn(tag, tags.split())
                    self.assertTrue(fields[4].startswith('[sound:'))
                    self.assertIn(fields[4][7:-1], media.values())
                models = json.loads(connection.execute('select models from col').fetchone()[0])
                self.assertEqual(len(models), 1)
                model = models['1761494401']
                self.assertEqual(int(model['id']), 1761494401)
                shared = json.loads((Path(__file__).resolve().parents[2] /
                                     'AnkiDroid/src/main/assets/starter-deck/shanghai-template.json')
                                    .read_text(encoding='utf-8'))
                self.assertEqual(shared['version'], 3)
                self.assertEqual(model['css'], shared['css'])
                self.assertEqual(model['tmpls'][0]['qfmt'], shared['qfmt'])
                self.assertEqual(model['tmpls'][0]['afmt'], shared['afmt'])
                self.assertEqual(model['tmpls'][0]['ord'], 0)
                self.assertEqual(model['req'], [[0, 'any', [0, 1, 4]]])
                self.assertEqual([f['name'] for f in model['flds']],
                                 ['English', 'IPA', 'Chinese', 'Unit', 'Audio'])
                self.assertIn('{{IPA}}', model['tmpls'][0]['qfmt'])
                self.assertIn('{{Audio}}', model['tmpls'][0]['qfmt'])
                self.assertIn('{{Chinese}}', model['tmpls'][0]['afmt'])
                self.assertEqual(len(model['tmpls']), 1)
                front, back, css = (model['tmpls'][0]['qfmt'], model['tmpls'][0]['afmt'], model['css'])
                for name in ['card', 'unit', 'word', 'ipa', 'audio']:
                    self.assertIn('shanghai-' + name, front)
                self.assertIn('{{Unit}}', front)
                self.assertNotIn('{{Chinese}}', front)
                self.assertNotIn('中文释义', front)
                self.assertNotIn('{{Unit}}', back)
                self.assertIn('shanghai-answer', back)
                self.assertIn('中文释义', back)
                self.assertIn('background: transparent', css)
                self.assertIn('night_mode', css)
                self.assertIn('body.reviewer-eink', css)
                self.assertIn('overflow-wrap: anywhere', css)
                self.assertIn('max-height:', css)
                self.assertIn('min-height: 48px', css)
                self.assertIn('.replay-button::after', css)
                self.assertIn('英音 · 朗读', css)
                self.assertIn('/* shanghai-vocabulary-template:v3 */', css)

    def test_missing_audio_is_rejected_without_creating_package(self):
        from generate_deck import write_package
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            output = root / 'deck.apkg'
            with self.assertRaisesRegex(ValueError, 'audio'):
                write_package([DeckEntry('miss', '/mɪs/', '错过', 'Unit 21')], root, output)
            self.assertFalse(output.exists())

    def test_audio_rendering_requires_local_voice_model(self):
        from generate_deck import render_audio
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            with self.assertRaises(FileNotFoundError):
                render_audio([], root / 'missing.onnx', root / 'audio')


    def test_audio_renderer_writes_separate_wavs_for_homographs(self):
        import wave
        from unittest.mock import patch
        from generate_deck import render_audio

        class FixtureVoice:
            def synthesize_wav(self, text, output):
                output.setparams((1, 2, 22050, 0, 'NONE', 'not compressed'))
                output.writeframes(b'\0\0' * len(text))

        entries = [DeckEntry('miss', '/mɪs/', '思念；错过', 'Unit 21'),
                   DeckEntry('Miss', '/mɪs/', '小姐；老师', 'Unit 29')]
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            model = root / 'voice.onnx'
            model.touch()
            with patch('piper.PiperVoice.load', return_value=FixtureVoice()):
                paths = render_audio(entries, model, root / 'audio')
            self.assertEqual(set(paths), {stable_guid(entry) for entry in entries})
            self.assertEqual(len(set(paths.values())), 2)
            for path in paths.values():
                with wave.open(str(path), 'rb') as audio:
                    self.assertEqual(audio.getnframes(), 4)

    def test_audio_filename_encodes_guid_path_and_sound_delimiters(self):
        from unittest.mock import patch
        from generate_deck import audio_filename
        with patch('generate_deck.stable_guid', return_value='a/b]'):
            self.assertEqual(audio_filename(DeckEntry('miss', '', '错过', 'Unit 21')),
                             '612f625d.wav')


class CommandLineTest(unittest.TestCase):
    def test_report_missing_ipa_prints_uncovered_entries_without_voice(self):
        import subprocess
        import sys
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            tsv = root / 'words.tsv'
            tsv.write_text('#separator:Tab\n#columns:English\tChinese\tUnit\n'
                           'miss\t思念\tUnit 21\nlook after\t照顾\tUnit 1\n'
                           'absent\t未覆盖\tUnit 1\nother\t其他\tUnit 2\n', encoding='utf-8')
            ipa = root / 'ipa.tsv'
            ipa.write_text('miss\t/mɪs/\n', encoding='utf-8')
            overrides = root / 'overrides.tsv'
            overrides.write_text('look after\t/lʊk ˈɑːftə/\n', encoding='utf-8')
            result = subprocess.run(
                [sys.executable, str(Path(__file__).with_name('generate_deck.py')),
                 '--tsv', str(tsv), '--ipa', str(ipa), '--overrides', str(overrides),
                 '--report-missing-ipa'], capture_output=True, text=True, check=False,
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(result.stdout.splitlines(), ['absent', 'other'])
            self.assertEqual(result.stderr, '')

    def test_package_mode_requires_voice_and_output(self):
        import subprocess
        import sys
        result = subprocess.run(
            [sys.executable, str(Path(__file__).with_name('generate_deck.py')),
             '--tsv', 'words.tsv', '--ipa', 'ipa.tsv', '--overrides', 'overrides.tsv'],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(result.returncode, 2)
        self.assertIn('--voice', result.stderr)
        self.assertIn('--output', result.stderr)

    def test_package_mode_renders_audio_and_writes_package(self):
        import zipfile
        from unittest.mock import patch
        import generate_deck

        class FixtureVoice:
            def synthesize_wav(self, text, output):
                output.setparams((1, 2, 22050, 0, 'NONE', 'not compressed'))
                output.writeframes(b'\0\0' * len(text))

        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir)
            tsv = root / 'words.tsv'
            tsv.write_text('miss\t思念\tUnit 21\n', encoding='utf-8')
            ipa = root / 'ipa.tsv'
            ipa.write_text('miss\t/mɪs/\n', encoding='utf-8')
            overrides = root / 'overrides.tsv'
            overrides.touch()
            model = root / 'voice.onnx'
            model.touch()
            output = root / 'deck.apkg'
            with patch('piper.PiperVoice.load', return_value=FixtureVoice()):
                generate_deck.main(['--tsv', str(tsv), '--ipa', str(ipa),
                                    '--overrides', str(overrides), '--voice', str(model),
                                    '--output', str(output)])
            with zipfile.ZipFile(output) as archive:
                self.assertIn('collection.anki2', archive.namelist())
                self.assertTrue(archive.read('0').startswith(b'RIFF'))
