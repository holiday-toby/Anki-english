# Offline vocabulary index

`dictionary-v1.sqlite.gz` combines 840 curated Shanghai starter entries with
20,000 supplemental English–Chinese headwords and 22,997 inflection links.

The starter entries come from the shipped `shanghai_junior_high_english.apkg`.
The index retains each note's GUID, original display fields, Unit number, and
audio filename. The package itself still contains the recordings. Its sources
are documented in `tools/starter-deck/NOTICE.md`.

The supplemental entries come from the MIT-licensed ECDICT project by Linwei.
The build uses the official `ecdict.csv` at commit
`82c9872576b23118d7c42e920c11beb77f510ae2`. The MIT license is bundled as
`ECDICT-LICENSE.txt`. [ECDICT source and data format](https://github.com/skywind3000/ECDICT/tree/82c9872576b23118d7c42e920c11beb77f510ae2)

The builder selects lexical headwords with Chinese definitions using the better
available rank from the British National Corpus and contemporary corpus.
Curated entries take precedence when the same normalized headword appears in
both sources. Supplemental Chinese definitions are converted to plain text and
explicit part-of-speech markers are standardized to English abbreviations.
Pronunciation transcriptions come from the source, where available. Inflection
links come from the ECDICT `exchange` field. Supplemental entries contain no
audio files or remote URLs for audio.

## Rebuild

From the repository root, download the pinned input, check its checksum, and
run the standard-library Python builder.

```sh
curl -fL 'https://raw.githubusercontent.com/skywind3000/ECDICT/82c9872576b23118d7c42e920c11beb77f510ae2/ecdict.csv' -o /tmp/ankidroid-lookup-ecdict.csv
printf '%s\n' '1a6947e04785db63613a92e14903cdae7954f7e84860b10e68e5c7cbb3f9c3cf  /tmp/ankidroid-lookup-ecdict.csv' | shasum -a 256 -c
python3 tools/starter-deck/build_lookup_index.py --ecdict /tmp/ankidroid-lookup-ecdict.csv
```

| File | SHA-256 |
| --- | --- |
| `shanghai_junior_high_english.apkg` | `15bb88c4b290a3d731d486a8451d7d4584beb324807b30e1e1640c597f4ecce5` |
| `ecdict.csv` | `1a6947e04785db63613a92e14903cdae7954f7e84860b10e68e5c7cbb3f9c3cf` |
| `ECDICT-LICENSE.txt` | `f8552dd246f61a4e064569eae6194a01c6b3d63b03bf27c6ca863593c549ed0f` |
| `dictionary-v1.sqlite.gz` | `65dc873100c7ca33c6f5c509c334479725d44eff3c679b075cce7d0717d67aef` |

The shipped bytes were reproduced with Python 3.9.6, SQLite 3.51.0, and zlib
1.2.12. SQLite page layouts and gzip byte streams may differ across library
versions.
