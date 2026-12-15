# Licenses for the Greek texts

The app's database is derived from two corpora. Both are licensed under the
Creative Commons Attribution-ShareAlike 4.0 International license
(https://creativecommons.org/licenses/by-sa/4.0/). The published greek.db is
an adaptation (TEI XML converted to plain text, notes and apparatus removed)
and is shared under the same license.

## Perseus Digital Library — canonical-greekLit
- Source: https://github.com/PerseusDL/canonical-greekLit
- Publisher: Perseus Digital Library, Tufts University
- License: CC BY-SA 4.0

## First Thousand Years of Greek — First1KGreek
- Source: https://github.com/OpenGreekAndLatin/First1KGreek
- Publisher: Open Greek and Latin (University of Leipzig, Harvard Library,
  Center for Hellenic Studies, Tufts University and partners)
- License: CC BY-SA 4.0

Each source XML file names the printed edition it was digitized from; the
edition is stored per work in greek.db (works.edition_desc).

## Lemmas (greek.db tables `lemmas`, `lemma_forms`)
- CLTK Greek lemmata, https://github.com/cltk/grc_models_cltk (MIT license,
  Classical Language Toolkit), derived from Perseus's Morpheus
- MorphGNT SBLGNT, https://github.com/morphgnt/sblgnt (CC BY-SA 3.0)
- Open Scriptures Septuagint Project lemmas (CC BY 4.0)

## Lexicon
- Dictionary entries are fetched at reading time from Logeion
  (https://logeion.uchicago.edu, University of Chicago) and are not stored in the app.
- lsj_works.json is derived from Perseus's LSJ, https://github.com/PerseusDL/lexica (CC BY-SA).

The app's source code is not covered by this file. Add a LICENSE file at the
repository root for the code.

## English translations (english.db, an optional download)
- The `<ti:translation xml:lang="eng">` files of Perseus canonical-greekLit and
  First1KGreek (CC BY-SA 4.0, as above), converted to plain text by
  pipeline/build_translations.py and shared under the same license.
- Each translation's translator, date and printed source are stored with it
  (english.db, table `translations`). Most are 19th- and early 20th-century;
  some are later Loeb volumes that Perseus distributes by arrangement, so the
  CC BY-SA license, not public-domain status, is what covers them.
