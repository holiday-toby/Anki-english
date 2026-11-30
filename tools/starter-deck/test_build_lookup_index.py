import csv
import gzip
import json
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from contextlib import closing
from pathlib import Path
from zipfile import ZipFile


BUILDER = Path(__file__).with_name("build_lookup_index.py")


class BuildLookupIndexTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.package = self.directory / "starter.apkg"
        self.csv_path = self.directory / "ecdict.csv"
        self.output = self.directory / "dictionary-v1.sqlite.gz"
        self.write_package()

    def write_package(self):
        db = self.directory / "collection.anki2"
        fields = ["English", "IPA", "Chinese", "Unit", "Audio"]
        models = {"1": {"flds": [{"name": name, "ord": i} for i, name in enumerate(fields)]}}
        with closing(sqlite3.connect(db)) as collection, collection:
            collection.execute("CREATE TABLE col (models TEXT)")
            collection.execute("INSERT INTO col VALUES (?)", (json.dumps(models),))
            collection.execute("CREATE TABLE notes (id INTEGER, guid TEXT, mid INTEGER, flds TEXT)")
            notes = [
                (1, "guid<&1", "miss", "/mɪs/", "思念；错过", "Unit 21", "miss.wav"),
                (2, "guid2", "Miss", "/mɪs/", "小姐；老师", "Unit 29", "title.wav"),
                (3, "guid3", " ＤＯＮ’T&nbsp;  stop ", "", "继续 &amp; 坚持", "Unit 3", ""),
            ]
            for nid, guid, word, ipa, meaning, unit, audio in notes:
                content = [word, ipa, meaning, unit, f"[sound:{audio}]" if audio else ""]
                collection.execute("INSERT INTO notes VALUES (?, ?, 1, ?)", (nid, guid, "\x1f".join(content)))
        with ZipFile(self.package, "w") as archive:
            archive.write(db, db.name)
            archive.writestr("media", json.dumps({"0": "miss.wav", "1": "title.wav"}))
            archive.writestr("0", b"starter audio 1")
            archive.writestr("1", b"starter audio 2")

    def write_dictionary(self, rows):
        with self.csv_path.open("w", encoding="utf-8", newline="") as source:
            writer = csv.writer(source)
            writer.writerow(["word", "phonetic", "translation", "pos", "bnc", "frq", "exchange"])
            writer.writerows(rows)

    def build(self, limit=20_000):
        command = [sys.executable, str(BUILDER), "--apkg", self.package.name, "--ecdict", self.csv_path.name,
                   "--output", self.output.name, "--limit", str(limit)]
        result = subprocess.run(command, cwd=self.directory, capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        db = self.directory / "lookup.sqlite"
        db.write_bytes(gzip.decompress(self.output.read_bytes()))
        return closing(sqlite3.connect(db))

    def test_curated_entries_preserve_original_senses_and_media(self):
        self.write_dictionary([("MISS", "mis", "v. 词典释义", "", 4, 2, "")])
        with self.build() as index:
            self.assertEqual(index.execute("""
                SELECT id, word, search_key, ipa, meaning, unit, audio
                FROM entries ORDER BY rank, id
            """).fetchall(), [
                ("starter:guid<&1", "miss", "miss", "/mɪs/", "思念；错过", 21, "miss.wav"),
                ("starter:guid2", "Miss", "miss", "/mɪs/", "小姐；老师", 29, "title.wav"),
                ("starter:guid3", " ＤＯＮ’T\xa0  stop ", "don't stop", "", "继续 & 坚持", 3, ""),
            ])

    def test_frequency_limit_prefers_common_lexical_heads(self):
        self.write_dictionary([
            ("rarity", "", "n. 稀有", "", 0, 900, ""),
            ("2", "", "二", "", 1, 1, ""),
            ("play", "pleɪ", "vi. 玩耍\\nn. 戏剧<br><i>v.</i> 扮演\n运动", "n:90/v:10", 100, 5, ""),
            ("go", "ɡəʊ", "去", "v:99/n:1", 3, 0, ""),
            ("missing translation", "", "", "", 1, 1, ""),
        ])
        with self.build(limit=2) as index:
            self.assertEqual(index.execute("""
                SELECT id, ipa, meaning, unit, audio FROM entries WHERE unit IS NULL ORDER BY rank
            """).fetchall(), [
                ("ecdict:go", "/ɡəʊ/", "去", None, ""),
                ("ecdict:play", "/pleɪ/", "v. 玩耍\nn. 戏剧\nv. 扮演\n运动", None, ""),
            ])

    def test_known_forms_find_lemmas_with_or_without_their_own_row(self):
        self.write_dictionary([
            ("go", "", "v. 去", "", 1, 1, "p:went/d:gone/i:going/3:goes/0:go"),
            ("went", "", "去（go 的过去式）", "", 2, 2, "0:go/1:p"),
            ("gone", "", "adj. 离去的", "", 3, 3, "0:go/1:d"),
            ("miss", "", "v. 思念", "", 10, 12, "p:missed/d:missed"),
        ])
        with self.build(limit=1) as index:
            self.assertEqual(index.execute("SELECT search_key, entry_id FROM aliases ORDER BY search_key").fetchall(), [
                ("goes", "ecdict:go"), ("going", "ecdict:go"), ("gone", "ecdict:go"),
                ("missed", "starter:guid<&1"), ("went", "ecdict:go"),
            ])
            self.assertEqual(index.execute("SELECT word FROM entries WHERE search_key >= 'go' AND search_key < 'gp'").fetchall(), [("go",)])

    def test_repeated_builds_produce_identical_gzip_bytes(self):
        self.write_dictionary([("go", "", "v. 去", "", 1, 1, "p:went")])
        with self.build(), self.output.open("rb") as output:
            first = output.read()
        self.output = self.directory / "other.sqlite.gz"
        with self.build():
            self.assertEqual(self.output.read_bytes(), first)


if __name__ == "__main__":
    unittest.main()
