# Shanghai junior-high English starter deck: sources and notices

Prepared 2026-10-27. The package contains the 840 reviewed vocabulary rows,
British IPA, and one synthesized recording per row. The source TSV preserves
spelling, Chinese meaning, Unit, source order, and its Anki import directives.
`miss` (Unit 21) and `Miss` (Unit 29) remain separate notes.

## Reviewed vocabulary

`vocabulary.tsv` is an unchanged copy of the user-provided reviewed file
`上海初中英语词汇表_Anki导入.tsv` in the EnglishWords project.
SHA-256: `fc292408a64086051566d38af337ef4a7df621d2d1762f8fe143630daf0694d5`.
This notice does not assert a new license for the user-provided vocabulary.

## British IPA data

Source: [open-dict-data/ipa-dict](https://github.com/open-dict-data/ipa-dict),
commit `972cd67dd5f96bc5660e28070cde26e3928abcd7`.
The source file is
[`data/en_UK.txt`](https://github.com/open-dict-data/ipa-dict/blob/972cd67dd5f96bc5660e28070cde26e3928abcd7/data/en_UK.txt).
Its SHA-256 is `221394caef0cf723b4f2df81a98ac33191293257b88aed5b1fb89466d3a0dc77`.

The upstream README attributes English (UK) IPA to
[ipacards](https://github.com/leoboiko/ipacards) by `@leoboiko` (the repository
now redirects to `melissaboiko/ipacards`), under GNU GPL version 3.
The original license is [ipacards/LICENSE](https://github.com/melissaboiko/ipacards/blob/master/LICENSE).
The full GNU GPL version 3 text accompanies this project in [`../../COPYING`](../../COPYING).
The IPA subset and its editorial amendments are distributed under GPL-3.0;
redistributors must preserve this attribution, license, and corresponding
editable pronunciation sources with the package. The GPL supplies no warranty.

Changes: `ipa_en_UK.tsv` retains only spellings needed by the reviewed vocabulary,
with their original upstream IPA strings; the full unrelated dictionary is omitted.
`ipa_overrides.tsv` supplies editorial British broad-phonemic transcriptions for
127 missing words/phrases and explicit case-sensitive `miss`/`Miss` forms.
The overrides were checked for the Chinese senses and British vowel/stress
conventions during content preparation; they are not represented as upstream
dictionary entries or as an independent professional phonetic review.

Phrase transcriptions use ordinary weak forms and illustrative phrase stress;
connected speech may vary. Ellipses remain gaps, `sb.` means `somebody`, and
`sth.` means `something` in the IPA. `conduct` and `tear` retain both
pronunciations for their two supplied senses; `present` and `object` use their
noun/adjective and noun senses respectively, while `produce`, `suspect`, and
`refuse` use their verb senses. `increase`, `survey`, and `research` include
accepted alternative stress patterns. Exact spelling lookup takes priority over
unique case-insensitive fallback.

## Synthesized British audio

Engine: [Piper](https://github.com/OHF-Voice/piper1-gpl), `piper-tts==1.4.2`.
Voice: `en_GB-alba-medium`, from
[rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices), revision
`5041a7a49ae5b3a0f30e6837769eb03fdbb231bd`.
The [model card at that revision](https://huggingface.co/rhasspy/piper-voices/blob/5041a7a49ae5b3a0f30e6837769eb03fdbb231bd/en/en_GB/alba/medium/MODEL_CARD)
identifies the Alba dataset, CC BY 4.0, one British English speaker, medium
quality, 22,050 Hz, and fine-tuning from the US English lessac medium voice.
Alba is a Scottish-accented British voice; the IPA source represents Received
Pronunciation, so accent-specific realizations can differ.

Model SHA-256:
`401369c4a81d09fdd86c32c5c864440811dbdcc66466cde2d64f7133a66ad03b`.
Configuration SHA-256:
`aa965a2f02ecced632c2694e1fc72bbff6d65f265fab567ca945918c73dd89f4`.
Both downloaded files were checked against the recorded revision's file IDs.
The model weights, configuration, Piper runtime, and raw generation cache stay
outside this source repository and APK. Only the rendered WAV recordings are
bundled in the `.apkg`.

Required dataset attribution:

> Valentini-Botinhao, Cassia; Yamagishi, Junichi. (2019). Alba speech corpus,
> [dataset]. University of Edinburgh. https://doi.org/10.7488/ds/2506.

Dataset: [Alba speech corpus](https://datashare.ed.ac.uk/handle/10283/3270).
License: [Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/),
[legal code](https://creativecommons.org/licenses/by/4.0/legalcode).
The dataset's [license text](https://datashare.ed.ac.uk/server/api/core/bitstreams/ca0b398a-635c-48cd-b85a-beb6f8401e0d/content)
also states that the license does not affect the voice talent's moral rights and
prohibits use derogatory to the voice talent. Preserve those notices. No
endorsement by the dataset authors, voice talent, University of Edinburgh, or
Piper maintainers is implied.

Changes: the bundled recordings are newly synthesized speech of the reviewed
English entries using this trained voice, rather than redistributed original
corpus utterances. Audio is generated from the English field; it is not forced
from the IPA field. A single recording does not demonstrate every listed
pronunciation of a homograph. Retain this attribution and license link when
redistributing these recordings, and indicate further changes.
