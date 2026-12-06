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
  corrections.json text fixes found while reading (applied by build_db.py)
  corrections_tool.py  merge app exports, list fixes, write upstream issue text
  check_report.py  CI guard: fail if the library shrank
  make_manifest.py write manifest.json for the app's updater
  build_lemmas.py  add the lemma tables to greek.db (word form -> headwords, for the Lexicon)
  lexicon/         nt_lxx_forms.tsv (NT/LXX lemmas, from the Greek Bible app), make_lsj_works.py
corpora/       the two corpora (git-ignored)
app/           Android app (Kotlin, Jetpack Compose)
  src/main/java/app/greekreader/platform/Platform.kt   what the phone does its own way (menus, files, toasts)
desktop/       Mac app: the same Kotlin code with Compose for Desktop (see "Mac app" below)
.github/workflows/
  android.yml          builds a debug APK on every push (and compiles the Mac app)
  mac.yml              builds the Mac app (.dmg); by hand, or on changes to desktop/
  build-library.yml    monthly (and on corrections.json changes): rebuild greek.db, publish it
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

## Lexicon

Select a word (or a few) in the reader and choose **Lexicon**, as in the Greek Bible app. Each word's
headword is looked up in greek.db's `lemmas` / `lemma_forms` tables (made by `build_lemmas.py` from
CLTK's Morpheus-based lemmata plus the Greek Bible app's NT/LXX lemmas, keeping only forms that occur
in the library, ranked by how often each headword occurs). The entries come from
[Logeion](https://logeion.uchicago.edu) (University of Chicago): LSJ, Middle Liddell, Abbott-Smith,
DGE, Bailly, Pape ..., one tab per dictionary; the last tab picked is remembered.

Citations in the entries are links into the library: classical ones in LSJ and Middle Liddell
(through `app/src/main/assets/lexicon/lsj_works.json`, made by `pipeline/lexicon/make_lsj_works.py`
from Perseus's LSJ) and biblical ones in every dictionary (NT = tlg0031, Septuagint = tlg0527).
Back returns to the reader with the entry still open.

An older greek.db without the lemma tables still works: the selected word is looked up as it is.
To add the tables to a database you already have: `python build_lemmas.py ../dist/greek.db`.

## Fixing errors in the texts

1. **In the app:** select the wrong text (within one line or section), choose **Fix**, type the
   correction, and pick a kind. *Reading* means a deliberate departure from the printed edition,
   not a digitization typo. The fix shows right away with a light tint. It is saved on the phone
   and laid over greek.db, so it survives library updates.
2. **Export:** go to Settings → Text corrections → **Save file** and save `corrections.json`
   to Downloads or Drive, then get it onto the Mac (e.g. `~/Downloads/corrections.json`).
3. **Merge into the repo:**
   ```bash
   cd pipeline
   python corrections_tool.py merge ~/Downloads/corrections.json
   git add corrections.json && git commit -m "Text corrections" && git push
   ```
   The push triggers *Build library*, which bakes the fixes into the published greek.db.
4. **Report upstream:** `python corrections_tool.py issues --source perseus` (or `first1k`)
   prints a Markdown table per work to paste into an issue on
   [canonical-greekLit](https://github.com/PerseusDL/canonical-greekLit/issues) or
   [First1KGreek](https://github.com/OpenGreekAndLatin/First1KGreek/issues). It leaves out
   *Reading* fixes and any the last build found already fixed upstream.

Each fix is anchored by work URN + book ref + passage ref + para, then by the original
string and which occurrence of it is in the passage. On each build, `build_report.json`
lists fixes that upstream has now made (`built_in`, safe to delete) and ones whose
text no longer matches (`stale`, needs a look). The app's Text corrections screen shows
the same status per fix, with a button to remove the ones already in the library.
The matching logic exists twice, in `Patcher` (app/.../data/Corrections.kt) and
`apply_to_passage` (pipeline/corrections_tool.py); keep them in step.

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

## Mac app

`desktop/` builds the same app for the Mac (Apple Silicon) from the same Kotlin files in
`app/src/main/java`, with Compose for Desktop. What differs:

- `app/.../platform/Platform.kt` (phone) and `desktop/.../platform/PlatformDesktop.kt` (Mac) declare the same
  helpers: the reader's selection menu (on the Mac, right-click a selection: Lexicon, Translate, Parse,
  Define, Explain, Fix), file pickers, messages, colours.
- The Lexicon is a panel on the right of the reader, its entries shown by JavaFX's WebView with the same
  `lexicon.js` (`desktop/.../ui/LexiconPanel.kt`).
- `desktop/src/main/kotlin/android/` has small stand-ins for the Android classes the shared code uses
  (preferences as JSON files, SQLite through sqlite-jdbc, Uri, Context). Data lives in
  `~/Library/Application Support/Greek Reader`.
- The app registers `greekreader://` links, so the Greek Bible Mac app's Lexicon opens passages here,
  as on the phone. Menu: Go → Back (⌘[), Authors (⇧⌘H), Settings (⌘,).

Build it with GitHub → Actions → "Mac app" → Run workflow; the .dmg is attached to the run. The app isn't
signed with an Apple Developer ID, so the first time: System Settings → Privacy & Security → "Open Anyway"
(or `xattr -cr "/Applications/Greek Reader.app"`). Locally: `./gradlew :desktop:run`.
The Android workflow compiles the Mac app on every push, so a phone-only API slipping into shared code
shows up there.
