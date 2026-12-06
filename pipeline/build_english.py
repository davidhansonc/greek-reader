#!/usr/bin/env python3
"""
English -> Greek for the Reference panel: type an English word and get the Greek words LSJ translates with it.

  python build_english.py ../dist/greek.db --lsj ../corpora/lexica/CTS_XML_TEI/perseus/pdllex/grc/lsj
  python build_english.py --lsj ... --tsv out.tsv --lemmas parsings.tsv     (the Greek Bible app's english.tsv)

Source: the Perseus LSJ (github.com/PerseusDL/lexica, CC BY-SA 4.0), where each English rendering in an entry is
marked <tr>. Every word of a rendering points back to the headword, weighted by how early the rendering comes in
the entry and how short it is (a one-word rendering is the meaning; a word in a long phrase less so), times how
common the headword is in the texts (greek.db's parse_lemmas, or the Greek Bible app's parsings.tsv).

greek.db tables (the app checks they exist):
  eng_lemmas (id, lemma, gloss)            gloss: the entry's first renderings, short
  eng_words  (word, ids) WITHOUT ROWID     stem(English word) -> "id:score,..." best first (at most 60)
The tsv for the Greek Bible app: "word<TAB>lemma score ; ..." lines, then "=lemma<TAB>gloss" lines.

stem() must match the apps' (Parsing.kt engStem, the Greek Bible app's engStem in build_reader.py).
"""
from __future__ import annotations

import argparse
import collections
import glob
import html
import math
import re
import sqlite3
import sys
import unicodedata
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_parses import from_beta  # noqa: E402

STOP = set("""a an the to of in on at by for from with as or and be is are was were been being it its this that these
those one ones some any what which who whom whose not no nor so than then there here into upon out up off over under about
also very much more most such do does did done make made have has had get got thing things person persons e g i
cf etc oneself himself themselves him her them his their s""".split())
TR = re.compile(r"<tr\b[^>]*>(.*?)</tr>", re.S)
ENTRY = re.compile(r'<entryFree\b[^>]*\bkey="([^"]+)"[^>]*>(.*?)</entryFree>', re.S)


def stem(w: str) -> str:
    """Tiny English stemmer: love, loves, loved, loving -> lov. Same rules in the apps."""
    w = w.lower()
    if len(w) > 4 and w.endswith("ies"): w = w[:-3] + "y"
    elif len(w) > 3 and (w.endswith("sses") or w.endswith("xes") or w.endswith("ches") or w.endswith("shes")): w = w[:-2]
    elif len(w) > 3 and w.endswith("s") and not w.endswith(("ss", "us", "is")): w = w[:-1]
    cut = False
    if len(w) > 5 and w.endswith("ing"): w, cut = w[:-3], True
    elif len(w) > 4 and w.endswith("ed"): w, cut = w[:-2], True
    if cut and len(w) > 3 and w[-1] == w[-2] and w[-1] not in "lsz": w = w[:-1]
    if len(w) > 3 and w.endswith("e"): w = w[:-1]
    return w


def words(s: str) -> list[str]:
    return [w for w in re.findall(r"[a-z]+", s.lower()) if w not in STOP and len(w) > 1]


def entries(lsj: Path):
    for f in sorted(glob.glob(str(lsj / "*.xml"))):
        for key, body in ENTRY.findall(Path(f).read_text(encoding="utf-8")):
            trs = [re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", "", t))).strip(" ,;:.") for t in TR.findall(body)]
            trs = [t for t in trs if t]
            if trs: yield unicodedata.normalize("NFC", from_beta(key)), trs


def build(lsj: Path, freq: dict[str, int], only: set[str] | None):
    score: dict[str, collections.Counter] = collections.defaultdict(collections.Counter)
    gloss: dict[str, str] = {}
    for lemma, trs in entries(lsj):
        if only is not None and lemma not in only and lemma.lower() not in only: continue
        if lemma in gloss: continue                         # homographs: the first (main) entry
        uniq = list(dict.fromkeys(trs))
        g = ""
        for t in uniq:
            if len(g) + len(t) > 70 and g: break
            g = f"{g}; {t}" if g else t
        gloss[lemma] = g
        f = 1 + math.log10(1 + freq.get(lemma, freq.get(lemma.lower(), 0)))
        got: dict[str, float] = {}
        for i, t in enumerate(uniq[:40]):
            ws = words(t)
            if not ws: continue
            w = 1 / (1 + 0.15 * i) * (2.0 if len(ws) == 1 else 1.3 if len(ws) <= 3 else 1.0)
            for x in set(stem(y) for y in ws):
                got[x] = got.get(x, 0) + w
        for x, s in got.items():
            score[x][lemma] = min(s, 4) * f
    return score, gloss


def lemma_freq_db(db: sqlite3.Connection) -> dict[str, int]:
    try:
        return {l: n for l, n in db.execute("SELECT lemma, n FROM parse_lemmas")}
    except sqlite3.OperationalError:
        return {}


def lemma_freq_tsv(path: Path) -> dict[str, int]:
    freq = collections.Counter()
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("#") or "\t" not in line: continue
        for a in line.split("\t", 1)[1].split(" ; "):
            l, _, n = a.rsplit(" ", 2)
            freq[l] += int(n)
    return freq


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("db", nargs="?")
    ap.add_argument("--lsj", required=True, type=Path)
    ap.add_argument("--tsv", type=Path, help="write the Greek Bible app's english.tsv instead")
    ap.add_argument("--lemmas", type=Path, help="with --tsv: parsings.tsv (its lemmas only, and their counts)")
    a = ap.parse_args()
    if a.tsv:
        freq = lemma_freq_tsv(a.lemmas)
        score, gloss = build(a.lsj, freq, set(freq))
        used = set()
        with open(a.tsv, "w", encoding="utf-8") as fh:
            fh.write("# English word (stemmed)\tlemma score ; ...   then =lemma\tgloss. Made by greek-reader's "
                     "pipeline/build_english.py from the Perseus LSJ (CC BY-SA 4.0)\n")
            for w in sorted(score):
                best = score[w].most_common(40)
                used.update(l for l, _ in best)
                fh.write(w + "\t" + " ; ".join(f"{l} {s:.1f}" for l, s in best) + "\n")
            for l in sorted(used):
                fh.write(f"={l}\t{gloss[l]}\n")
        print(f"{len(score)} English words, {len(used)} lemmas -> {a.tsv}")
        return
    db = sqlite3.connect(a.db)
    freq = lemma_freq_db(db)
    score, gloss = build(a.lsj, freq, None)
    ids = {l: i for i, l in enumerate(sorted(gloss))}
    db.executescript("""
        DROP TABLE IF EXISTS eng_lemmas; DROP TABLE IF EXISTS eng_words;
        CREATE TABLE eng_lemmas (id INTEGER PRIMARY KEY, lemma TEXT, gloss TEXT);
        CREATE TABLE eng_words (word TEXT PRIMARY KEY, ids TEXT) WITHOUT ROWID;
    """)
    db.executemany("INSERT INTO eng_lemmas VALUES (?,?,?)", [(i, l, gloss[l]) for l, i in ids.items()])
    db.executemany("INSERT INTO eng_words VALUES (?,?)",
                   [(w, ",".join(f"{ids[l]}:{s:.1f}" for l, s in c.most_common(60))) for w, c in score.items()])
    db.commit()
    print(f"English: {len(score)} words, {len(ids)} entries")


if __name__ == "__main__":
    main()
