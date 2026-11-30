#!/usr/bin/env python3
"""Compile the bundled starter APKG and an ECDICT CSV into the offline lookup asset."""

import argparse
import csv
import gzip
import html
import json
import re
import shutil
import sqlite3
import tempfile
import unicodedata
from collections import defaultdict
from contextlib import closing
from dataclasses import dataclass
from html.parser import HTMLParser
from pathlib import Path
from typing import Optional
from zipfile import ZipFile


ASSETS = Path(__file__).resolve().parents[2] / "AnkiDroid/src/main/assets"
STARTER_APKG = ASSETS / "shanghai_junior_high_english.apkg"
OUTPUT = ASSETS / "lookup/dictionary-v1.sqlite.gz"
SUPPLEMENT_LIMIT = 20_000
STARTER_FIELDS = ("English", "IPA", "Chinese", "Unit", "Audio")
APOSTROPHES = str.maketrans("‘’ʼ", "'''")
LEXICAL_HEADWORD = re.compile(r"[a-z]+(?:[-' ][a-z]+)*")
INFLECTION_TYPES = frozenset("pdi3rts")

POS = {
    "n": "n.", "noun": "n.", "名词": "n.",
    "v": "v.", "verb": "v.", "vt": "v.", "vi": "v.", "动词": "v.", "及物动词": "v.", "不及物动词": "v.",
    "adj": "adj.", "a": "adj.", "adjective": "adj.", "形容词": "adj.",
    "adv": "adv.", "adverb": "adv.", "副词": "adv.",
    "prep": "prep.", "preposition": "prep.", "介词": "prep.",
    "conj": "conj.", "conjunction": "conj.", "连词": "conj.",
    "pron": "pron.", "pronoun": "pron.", "代词": "pron.",
    "interj": "interj.", "int": "interj.", "interjection": "interj.", "感叹词": "interj.",
    "num": "num.", "numeral": "num.", "数词": "num.",
    "art": "art.", "article": "art.", "冠词": "art.",
    "det": "det.", "determiner": "det.", "限定词": "det.",
    "aux": "aux.", "auxiliary": "aux.", "助动词": "aux.",
    "modal": "modal.", "情态动词": "modal.",
    "abbr": "abbr.", "abbreviation": "abbr.", "缩写": "abbr.",
    "pref": "pref.", "prefix": "pref.", "前缀": "pref.",
    "suff": "suff.", "suffix": "suff.", "后缀": "suff.",
    "phr": "phr.", "phrase": "phr.", "短语": "phr.",
}
POS_NAMES = "|".join(re.escape(name) for name in sorted(POS, key=len, reverse=True))
POS_PREFIX = re.compile(
    rf"^(?:[\[【(（]({POS_NAMES})\.?[\]】)）]|({POS_NAMES})[.．:：])\s*", re.IGNORECASE,
)

SCHEMA = """
PRAGMA user_version = 1;
CREATE TABLE entries (
    id TEXT PRIMARY KEY,
    word TEXT NOT NULL,
    search_key TEXT NOT NULL,
    ipa TEXT NOT NULL,
    meaning TEXT NOT NULL,
    unit INTEGER,
    audio TEXT NOT NULL,
    rank INTEGER NOT NULL
);
CREATE TABLE aliases (search_key TEXT NOT NULL, entry_id TEXT NOT NULL);
CREATE INDEX entries_search ON entries (search_key, rank, id);
CREATE INDEX aliases_search ON aliases (search_key, entry_id);
"""


@dataclass(frozen=True)
class Entry:
    id: str
    word: str
    search_key: str
    ipa: str
    meaning: str
    unit: Optional[int]
    audio: str
    rank: int


def normalize(text):
    return " ".join(unicodedata.normalize("NFKC", text).translate(APOSTROPHES).casefold().split())


class PlainTextParser(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []
        self.hidden_tag = None

    def handle_starttag(self, tag, attrs):
        if tag in ("script", "style"):
            self.hidden_tag = tag
        elif tag in ("br", "p", "li", "div") and not self.hidden_tag:
            self.parts.append("\n")

    def handle_endtag(self, tag):
        if tag == self.hidden_tag:
            self.hidden_tag = None
        elif tag in ("p", "li", "div") and not self.hidden_tag:
            self.parts.append("\n")

    def handle_data(self, data):
        if not self.hidden_tag:
            self.parts.append(data)


def plain_text(text):
    text = html.unescape(text).replace(r"\n", "\n").replace("\0", "")
    if "<" not in text:
        return text
    parser = PlainTextParser()
    parser.feed(text)
    parser.close()
    return "".join(parser.parts)


def normalize_meaning(translation):
    lines = []
    for sense in plain_text(translation).splitlines():
        sense = sense.strip()
        if sense:
            match = POS_PREFIX.match(sense)
            if match:
                label = POS[(match[1] or match[2]).casefold()]
                sense = f"{label} {sense[match.end():]}"
            lines.append(sense)
    return "\n".join(lines)


def read_starter(package, directory):
    with ZipFile(package) as archive:
        sources = set(archive.namelist())
        media = {name for index, name in json.loads(archive.read("media")).items() if index in sources}
        db = Path(archive.extract("collection.anki2", directory))
    with closing(sqlite3.connect(db.resolve().as_uri() + "?mode=ro", uri=True)) as collection:
        models = json.loads(collection.execute("SELECT models FROM col").fetchone()[0])
        field_orders = {}
        for model_id, model in models.items():
            field_order = {field["name"]: field["ord"] for field in model["flds"]}
            if all(name in field_order for name in STARTER_FIELDS):
                field_orders[int(model_id)] = [field_order[name] for name in STARTER_FIELDS]
        entries = []
        for guid, model_id, fields in collection.execute("SELECT guid, mid, flds FROM notes ORDER BY id"):
            if model_id not in field_orders:
                raise ValueError(f"Missing starter fields for note {guid!r}")
            fields = fields.split("\x1f")
            word, ipa, meaning, unit, sound = (html.unescape(fields[i]) for i in field_orders[model_id])
            unit_number = re.fullmatch(r"Unit (\d+)", unit)
            if unit_number is None:
                raise ValueError(f"Invalid Unit field for starter note {guid!r}: {unit!r}")
            audio = ""
            if sound:
                match = re.fullmatch(r"\[sound:([^/\\\[\]]+)\]", sound)
                if match is None or match[1] not in media:
                    raise ValueError(f"Missing media for starter note {guid!r}: {sound!r}")
                audio = match[1]
            entries.append(Entry(f"starter:{guid}", word, normalize(word), ipa, meaning,
                                 int(unit_number[1]), audio, len(entries)))
    if not entries:
        raise ValueError("The starter package has no notes")
    return entries


def corpus_rank(row):
    ranks = (row["bnc"], row["frq"])
    return min((int(rank) for rank in ranks if rank.isdecimal() and int(rank) > 0), default=None)


def read_supplement(path, starter, limit):
    curated_keys = {entry.search_key for entry in starter}
    candidates = []
    with path.open(encoding="utf-8-sig", newline="") as source:
        for row in csv.DictReader(source):
            rank = corpus_rank(row)
            if rank is None or not row["translation"].strip():
                continue
            word = plain_text(row["word"]).strip()
            key = normalize(word)
            if key not in curated_keys and LEXICAL_HEADWORD.fullmatch(key):
                candidates.append((rank, key, word, row["phonetic"], row["translation"]))

    entries = []
    seen = set()
    for _, key, word, phonetic, translation in sorted(candidates):
        if len(entries) == limit:
            break
        if key in seen:
            continue
        meaning = normalize_meaning(translation)
        if not meaning:
            continue
        ipa = plain_text(phonetic).strip().strip("/")
        entries.append(Entry(f"ecdict:{key}", word, key, f"/{ipa}/" if ipa else "", meaning,
                             None, "", len(starter) + len(entries)))
        seen.add(key)
    return entries


def read_aliases(path, entries):
    by_key = defaultdict(list)
    for entry in entries:
        by_key[entry.search_key].append(entry)

    def resolve(word):
        matches = by_key.get(normalize(word), [])
        exact = [entry for entry in matches if entry.word == word]
        if len(exact) == 1:
            return exact[0]
        if len(matches) == 1:
            return matches[0]
        return None

    def add(alias, entry):
        if entry is None:
            return
        key = normalize(alias)
        if key != entry.search_key and LEXICAL_HEADWORD.fullmatch(key):
            aliases.add((key, entry.id))

    aliases = set()
    with path.open(encoding="utf-8-sig", newline="") as source:
        for row in csv.DictReader(source):
            if not row["exchange"]:
                continue
            word = row["word"].strip()
            entry = resolve(word)
            for form in row["exchange"].split("/"):
                kind, _, value = form.partition(":")
                if kind in INFLECTION_TYPES:
                    add(value, entry)
                elif kind == "0":
                    add(word, resolve(value.strip()))
    return sorted(aliases)


def build(apkg, ecdict, output, limit):
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        directory = Path(temp)
        starter = read_starter(apkg, directory)
        supplement = read_supplement(ecdict, starter, limit)
        entries = starter + supplement
        aliases = read_aliases(ecdict, entries)
        database = directory / "dictionary.sqlite"
        with closing(sqlite3.connect(database)) as index, index:
            index.executescript(SCHEMA)
            index.executemany("INSERT INTO entries VALUES (?, ?, ?, ?, ?, ?, ?, ?)", (
                (entry.id, entry.word, entry.search_key, entry.ipa, entry.meaning, entry.unit, entry.audio, entry.rank)
                for entry in entries
            ))
            index.executemany("INSERT INTO aliases VALUES (?, ?)", aliases)
        compressed = directory / "dictionary.sqlite.gz"
        with database.open("rb") as index, compressed.open("wb") as out:
            with gzip.GzipFile(filename="", mode="wb", fileobj=out, mtime=0) as stream:
                shutil.copyfileobj(index, stream)
        compressed.replace(output)
    print(f"Wrote {output} with {len(starter):,} starter entries, {len(supplement):,} ECDICT entries, "
          f"and {len(aliases):,} inflection links ({output.stat().st_size:,} bytes)")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apkg", type=Path, default=STARTER_APKG)
    parser.add_argument("--ecdict", type=Path, required=True, help="Path to the pinned ECDICT CSV")
    parser.add_argument("--output", type=Path, default=OUTPUT)
    parser.add_argument("--limit", type=int, default=SUPPLEMENT_LIMIT, help="Maximum supplemental headwords")
    args = parser.parse_args()
    if args.limit < 0:
        parser.error("--limit must be non-negative")
    build(args.apkg, args.ecdict, args.output, args.limit)


if __name__ == "__main__":
    main()
