#!/usr/bin/env python3
"""
Add the lemma tables to greek.db, for the reader's Lexicon: a selected word form -> its dictionary
headword(s), which the app then looks up in Logeion.

  python build_lemmas.py ../dist/greek.db

Tables (the app checks they exist; an older greek.db without them still works, looking up the word as it is):
  lemmas      (id, lemma)                 every headword used below
  lemma_forms (form, ids) WITHOUT ROWID   folded form (as GreekFold.kt: no accents, breathings, capitals;
                                          final sigma = σ) -> lemma ids, most likely first, "12,553"

Only forms that occur in the library are kept. When a form has more than one possible lemma, they are
ordered by how often each lemma is certain elsewhere in the library (λόγου: λόγος before λογόω).

Sources, merged:
  * CLTK's Greek lemmata (github.com/cltk/grc_models_cltk, MIT; made from Perseus's Morpheus), downloaded
    into corpora/lemmata/ on first use at the commit pinned below: semantics/lemmata.py (form -> several
    lemmas) and lemmata/greek_lemmata_cltk.py (form -> one lemma)
  * lexicon/nt_lxx_forms.tsv, from the Greek Bible app: MorphGNT (CC BY-SA 3.0) and the Open Scriptures
    Septuagint Project lemmas (CC BY 4.0)
"""
from __future__ import annotations

import argparse
import ast
import collections
import re
import sqlite3
import sys
import time
import unicodedata
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
CACHE = ROOT / "corpora" / "lemmata"
CLTK_COMMIT = "94c04acac4405e264322d825978a2f2a80d01da5"
CLTK_FILES = {
    "multi.py": "semantics/lemmata.py",
    "single.py": "lemmata/greek_lemmata_cltk.py",
}
NT_LXX = HERE / "lexicon" / "nt_lxx_forms.tsv"
MAX_LEMMAS = 6
JUNK = {"αβγ", "αα"}                     # Morpheus's placeholders for letters and numerals

SIGMAS = str.maketrans({"ς": "σ", "ϲ": "σ", "ϐ": "β", "ϑ": "θ", "ϕ": "φ", "ϖ": "π", "ϰ": "κ", "ϱ": "ρ"})
WORD = re.compile(r"[^\W\d_]+")          # letters only, after folding (marks are gone)
GREEK = re.compile(r"^[Ͱ-Ͽἀ-῿]+$")


def fold(s: str) -> str:
    """As GreekFold.kt: drop combining marks, lowercase, one sigma. Word breaks are left to the caller."""
    s = unicodedata.normalize("NFD", s)
    s = "".join(c for c in s if not unicodedata.combining(c))
    return s.lower().translate(SIGMAS)


def clean_lemma(l: str) -> str | None:
    l = unicodedata.normalize("NFC", re.sub(r"\d+$", "", l.strip()))
    if "," in l or not GREEK.match(l) or l in JUNK:
        return None
    return l


def fetch_cltk() -> dict[str, Path]:
    CACHE.mkdir(parents=True, exist_ok=True)
    out = {}
    for name, path in CLTK_FILES.items():
        dest = CACHE / f"{CLTK_COMMIT[:10]}-{name}"
        if not dest.exists():
            url = f"https://raw.githubusercontent.com/cltk/grc_models_cltk/{CLTK_COMMIT}/{path}"
            print(f"downloading {url}", file=sys.stderr)
            tmp = dest.with_suffix(".part")
            urllib.request.urlretrieve(url, tmp)
            tmp.rename(dest)
        out[name] = dest
    return out


def read_dict(path: Path) -> dict:
    src = path.read_text(encoding="utf-8")
    return ast.literal_eval(src[src.index("{"):])


def candidates() -> dict[str, list[str]]:
    """folded form -> lemmas (unordered, de-duplicated), from all sources."""
    files = fetch_cltk()
    out: dict[str, list[str]] = collections.defaultdict(list)

    def add(form: str, lemmas) -> None:
        k = fold(form)
        if not WORD.fullmatch(k):
            return
        lst = out[k]
        for l in lemmas:
            l = clean_lemma(l)
            if l and l not in lst:
                lst.append(l)

    with NT_LXX.open(encoding="utf-8") as f:
        for line in f:
            if line.startswith("#") or "\t" not in line:
                continue
            form, ls = line.rstrip("\n").split("\t", 1)
            add(form, ls.split("|"))
    for form, ls in read_dict(files["multi.py"]).items():
        add(form, ls)
    for form, l in read_dict(files["single.py"]).items():
        add(form, [l])
    return {k: v for k, v in out.items() if v}


def corpus_counts(db: sqlite3.Connection) -> collections.Counter:
    counts: collections.Counter = collections.Counter()
    for (text,) in db.execute("SELECT text FROM passages"):
        counts.update(WORD.findall(fold(text)))
    return counts


def build(db_path: Path) -> dict:
    t0 = time.time()
    cands = candidates()
    print(f"{len(cands):,} forms in the lemma sources", file=sys.stderr)
    db = sqlite3.connect(db_path)
    counts = corpus_counts(db)
    print(f"{len(counts):,} distinct forms in the library", file=sys.stderr)

    # A lemma's weight: tokens whose form can only be that lemma, plus tokens of the headword's own form
    # (so καί beats καίω and εἰ for "και", though "και" itself is ambiguous).
    prior: collections.Counter = collections.Counter()
    for form, n in counts.items():
        ls = cands.get(form)
        if ls and len(ls) == 1:
            prior[ls[0]] += n
    def weight(l: str) -> int:
        return prior[l] + counts.get(fold(l), 0)

    ids: dict[str, int] = {}
    rows = []
    tokens = covered = 0
    for form, n in counts.items():
        tokens += n
        ls = cands.get(form)
        if not ls:
            continue
        covered += n
        ls = sorted(ls, key=lambda l: (-weight(l), ls.index(l)))[:MAX_LEMMAS]
        rows.append((form, ",".join(str(ids.setdefault(l, len(ids) + 1)) for l in ls)))

    db.executescript("""
        DROP TABLE IF EXISTS lemma_forms;
        DROP TABLE IF EXISTS lemmas;
        CREATE TABLE lemmas (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL);
        CREATE TABLE lemma_forms (form TEXT PRIMARY KEY, ids TEXT NOT NULL) WITHOUT ROWID;
    """)
    db.executemany("INSERT INTO lemmas VALUES (?,?)", ((i, l) for l, i in ids.items()))
    db.executemany("INSERT INTO lemma_forms VALUES (?,?)", sorted(rows))
    db.execute("INSERT OR REPLACE INTO meta VALUES ('lemmata', ?)", (f"cltk@{CLTK_COMMIT[:10]}+nt_lxx",))
    db.commit()
    db.execute("VACUUM")
    db.close()
    stats = {
        "forms": len(rows), "lemmas": len(ids), "library_forms": len(counts),
        "token_coverage": round(covered / max(tokens, 1), 4), "seconds": round(time.time() - t0, 1),
    }
    print(stats, file=sys.stderr)
    return stats


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("db", type=Path)
    args = ap.parse_args(argv)
    build(args.db)


if __name__ == "__main__":
    main()
