# Greek Reader

An Android reader for ancient Greek texts from the
[Perseus Digital Library](https://github.com/PerseusDL/canonical-greekLit) and
[First1KGreek](https://github.com/OpenGreekAndLatin/First1KGreek).
Browse by author → work → book, then read.

## Layout

```
pipeline/      Python: TEI XML → greek.db (SQLite)
  fetch.sh         clone/update the corpora into corpora/ (exit 10 = changed)
  parse_tei.py     parse one TEI file by its CTS citation scheme
  build_db.py      build greek.db from both corpora
  overrides.yaml   author names in Greek, title fixes, exclusions
  check_report.py  CI guard: fail if the library shrank
  make_manifest.py write manifest.json for the app's updater
corpora/       the two corpora (git-ignored)
app/           Android app (Kotlin, Jetpack Compose)
.github/workflows/
  android.yml          builds a debug APK on every push
  build-library.yml    monthly: rebuild greek.db if upstream changed, publish it
LICENSES/TEXTS.md      CC BY-SA attribution for the texts
```

## Build the database

```bash
cd pipeline
python3 -m venv ../.venv && source ../.venv/bin/activate
pip install -r requirements.txt
bash fetch.sh                               # ~1.4 GB of XML
python build_db.py --only tlg0012 tlg0016   # Homer + Herodotus, ~7 MB (quick dev build)
python build_db.py                          # everything, ~460 MB
```

By default the database is written to `app/src/main/assets/greek.db`. A database
in assets is copied into the app on first launch, which is handy for a small
dev build. The full database is too big for an APK; the app downloads it instead.

Quick check of one file:

```bash
python parse_tei.py ../corpora/canonical-greekLit/data/tlg0012/tlg001/tlg0012.tlg001.perseus-grc2.xml
```

## Database schema

| table | columns |
|---|---|
| `authors` | `id, tlg_id, name_eng, name_grc, sort_key` |
| `works` | `id, author_id, urn, title_eng, title_grc, citation, source, edition_desc, sort_key` |
| `books` | `id, work_id, ref, label, ord` (ref is NULL when a work is a single book) |
| `passages` | `id, book_id, ref, para, ord, text` |
| `meta` | `built_at, schema_version, corpus_versions` |

Row ids change on every rebuild. Anything saved in the app (reading position,
last book) is keyed by work URN + book ref + passage ref + para.

`para` is 0 for ordinary passages. A few late commentaries are cited only by
very long units; those are split into paragraphs (para 1, 2, ...) sharing one ref.

## Publishing library updates

1. Make the GitHub repo public (the app downloads release files without a token).
2. In `gradle.properties`, replace `YOUR_GITHUB_USER` in `libraryManifestUrl`.
3. Run **Actions → Build library → Run workflow** (tick *force* the first time).

The workflow then runs monthly. When either corpus has new commits it rebuilds,
refuses to publish if counts dropped more than 3%, and uploads `greek.db.gz`
and `manifest.json` to the release tagged `library`. The app checks that
manifest on first launch and from **About → Check for updates**.

If `schema_version` in the manifest is higher than the app's
`SUPPORTED_SCHEMA` (app/build.gradle.kts), the app asks for an app update
instead of downloading. Bump both when the database schema changes.

## Run the app

Open the repo root in Android Studio and run the `app` configuration.
Without a bundled database and without a published library, the app opens
to its setup screen and reports that no download address is set.
