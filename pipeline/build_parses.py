#!/usr/bin/env python3
"""
Add the parsing tables to greek.db, for the reader's Reference panel (book icon on the reading screen): a word
form -> every analysis (lemma + morphology), and a lemma -> every form of it in the library (the Parsing tab's
paradigm tables).

  python build_parses.py ../dist/greek.db --morpheus ../corpora/morpheus

Sources:
  * Morpheus (Perseus; github.com/perseids-tools/morpheus, MPL 2.0), run over every distinct word form in the
    library. Build it first (see .github/workflows/build-library.yml): needs gcc, make, flex and libfl-dev. Forms it does
    not know in lower case are tried again capitalised (proper names).
  * lexicon/nt_lxx_parsings.tsv, from the Greek Bible app (MorphGNT, CC BY-SA 3.0; CATSS via CenterBLC LXX,
    CC BY-NC 4.0): for forms Morpheus does not know (mostly Koine).

Tables (the app checks they exist; without them the Parsing tab says the library needs updating):
  parse_codes  (id, code)                 code: as the Greek Bible app's parsings.tsv: part of speech, "-", 8 places
                                          person tense voice mood case number gender degree; tense Z = future
                                          perfect, voice E = middle/passive
  parse_dial   (id, dial)                 dialect note from Morpheus ("attic epic", "ionic", ...), id 0 = none
  parse_lemmas (id, lemma, n)             n = occurrences in the library where this lemma is certain
  parse_forms  (form, n, a) WITHOUT ROWID form as refKey() / key() below; n = occurrences;
                                          a = "lemma.code.dial,..." ids, most likely lemma first
  parse_lemma_forms (lemma, forms) WITHOUT ROWID  lemma id -> its forms, space separated, most frequent first
"""
from __future__ import annotations

import argparse
import collections
import os
import re
import sqlite3
import subprocess
import sys
import tempfile
import time
import unicodedata
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
NT_LXX = HERE / "lexicon" / "nt_lxx_parsings.tsv"
APOS = "᾽᾿ʼ’'"
WORD = re.compile(r"[Ͱ-Ͽἀ-῿̀-ͯ" + APOS + r"]+")


def key(w: str) -> str:
    """Lookup form. Same as the app (Parsing.kt refKey) and the Greek Bible app's make_parsings.py: lower case,
    grave written as acute, a second (enclitic) accent dropped, apostrophe ’, NFC."""
    w = unicodedata.normalize("NFD", w.strip().lower())
    w = re.sub("[" + APOS + "]", "’", w).replace("̀", "́")
    acc = [m.start() for m in re.finditer("[́͂]", w)]
    if len(acc) > 1 and w[acc[-1]] == "́":
        w = w[:acc[-1]] + w[acc[-1] + 1:]
    w = "".join(c for c in w if unicodedata.category(c)[0] in "LM" or c == "’")
    w = re.sub("ϲ$", "ς", w).replace("ϲ", "σ")              # lunate sigma (First1KGreek)
    return unicodedata.normalize("NFC", w)


# ---------- beta code ----------
B_LET = {'α': 'a', 'β': 'b', 'γ': 'g', 'δ': 'd', 'ε': 'e', 'ζ': 'z', 'η': 'h', 'θ': 'q', 'ι': 'i', 'κ': 'k', 'λ': 'l',
         'μ': 'm', 'ν': 'n', 'ξ': 'c', 'ο': 'o', 'π': 'p', 'ρ': 'r', 'σ': 's', 'ς': 's', 'τ': 't', 'υ': 'u', 'φ': 'f',
         'χ': 'x', 'ψ': 'y', 'ω': 'w', 'ϲ': 's', 'ϝ': 'v'}
B_MARK = {'̓': ')', '̔': '(', '́': '/', '̀': '\\', '͂': '=', 'ͅ': '|', '̈': '+'}
B_ORDER = ')(+/\\=|'
U_LET = {v: k for k, v in B_LET.items() if k not in "ςϲ"}
U_MARK = {v: k for k, v in B_MARK.items()}


def to_beta(w: str, cap: bool = False) -> str | None:
    out, cur, marks = [], None, []

    def flush():
        if cur is not None:
            out.append(cur + "".join(sorted(marks, key=B_ORDER.index)))
    for c in unicodedata.normalize("NFD", w.lower()):
        if c in B_LET:
            flush(); cur, marks = B_LET[c], []
        elif c in B_MARK:
            marks.append(B_MARK[c])
        elif c in "̄̆":
            continue
        elif c == "’":
            flush(); cur, marks = "'", []
        else:
            return None
    flush()
    if not out: return None
    if cap:                                   # *)a... : capital, breathing/accent written before the letter
        first = out[0]
        out[0] = "*" + first[1:] + first[0]
    return "".join(out)


def from_beta(b: str) -> str:
    """Morpheus lemma (beta code) -> Unicode, NFC; homograph digits and vowel-length marks dropped."""
    b = re.sub(r"[\d_^]", "", b)
    if "-" in b:                              # a)po/-lo/w: prefix + verb -> one word (prefix unaccented)
        pre, _, rest = b.rpartition("-")
        b = re.sub(r"[/\\=]", "", pre.replace("-", "")) + re.sub(r"^([a-z]{1,2})[)(]", r"\1", rest)
    out, i = [], 0
    while i < len(b):
        c = b[i]
        if c == "*":
            i += 1
            m = re.match(r"[)(/\\=|+]*", b[i:]); pre = m.group(0); i += len(pre)
            if i < len(b) and b[i] in U_LET:
                out.append(U_LET[b[i]].upper() + "".join(U_MARK[x] for x in pre)); i += 1
            continue
        if c in U_LET: out.append(U_LET[c])
        elif c in U_MARK: out.append(U_MARK[c])
        elif c == "'": out.append("’")
        elif c == "-": out.append("-")
        i += 1
    s = "".join(out)
    s = re.sub("σ(?=$|[-\\s’])", "ς", s)
    return unicodedata.normalize("NFC", s)


# ---------- Morpheus ----------
def run_morpheus(words: list[str], morpheus: Path, jobs: int) -> dict[str, list[str]]:
    """beta-code words -> raw <NL>...</NL> analyses (none for an unknown word)."""
    exe, lib = morpheus / "bin" / "cruncher", morpheus / "stemlib"
    chunks = [words[i::jobs] for i in range(jobs)]

    def one(chunk):
        r = subprocess.run([str(exe), "-S"], input="\n".join(chunk) + "\n", capture_output=True, text=True,
                           env={**os.environ, "MORPHLIB": str(lib)})
        res, last = {}, None
        for line in r.stdout.split("\n"):
            if line.startswith("<NL>"):
                if last is not None: res.setdefault(last, []).extend(re.findall(r"<NL>(.*?)</NL>", line))
            elif line.strip():
                last = line.strip()
        return res
    out = {}
    with ThreadPoolExecutor(jobs) as ex:
        for res in ex.map(one, chunks): out.update(res)
    return out


TENSE = {"pres": "P", "imperf": "I", "fut": "F", "aor": "A", "perf": "X", "plupf": "Y", "futperf": "Z"}
MOOD = {"ind": "I", "subj": "S", "opt": "O", "imperat": "D", "inf": "N", "part": "P"}
VOICE = {"act": "A", "mid": "M", "pass": "P", "mp": "E"}
CASE = {"nom": "N", "gen": "G", "dat": "D", "acc": "A", "voc": "V"}
NUM = {"sg": "S", "pl": "P", "dual": "D"}
GEN = {"masc": "M", "fem": "F", "neut": "N"}
PER = {"1st": "1", "2nd": "2", "3rd": "3"}
DEG = {"comp": "C", "superl": "S"}
POS_BY_STEM = [("article", "RA"), ("conj", "C"), ("particle", "X"), ("prep", "P"), ("adverb", "D"), ("exclam", "I"),
               ("numeral", "M"), ("relative", "RR"), ("indef", "RI"), ("interrog", "RI"), ("demonstr", "RD"),
               ("pron", "RP"), ("pers_pron", "RP")]
DIALECTS = {"attic", "epic", "ionic", "doric", "aeolic", "homeric", "poetic", "parad_form", "prose", "later", "late",
            "lyric", "causal", "nu_movable"}


def analyses(raw: str):
    """One Morpheus analysis -> [(lemma, code, dialect), ...] (combined cases / genders expanded)."""
    f = raw.split("\t")
    head = f[0].split()
    if len(head) < 2: return []
    kind, lemma, feats = head[0], head[1].split(",")[-1], head[2:]
    rest = " ".join(f[1:])
    stem = f[-1] if len(f) > 1 else ""
    dial = " ".join(w for w in (f[1] if len(f) > 1 else "").split() if w in DIALECTS and w != "nu_movable")
    t = v = m = p = n = deg = "-"
    cases, gens = ["-"], ["-"]
    for x in feats:
        if x in TENSE: t = TENSE[x]
        elif x in MOOD: m = MOOD[x]
        elif x in VOICE: v = VOICE[x]
        elif x in PER: p = PER[x]
        elif x in NUM: n = NUM[x]
        elif x in DEG: deg = DEG[x]
        elif all(y in CASE for y in x.split("/")): cases = [CASE[y] for y in x.split("/")]
        elif all(y in GEN for y in x.split("/")): gens = [GEN[y] for y in x.split("/")]
    if kind in ("V", "P") or m != "-":
        pos = "V"
        if v in "MP" and t in "PIXY": v = "E"
    else:
        pos = next((c for s, c in POS_BY_STEM if s in stem or s in rest.split()), None)
        if not pos:
            if "adverbial" in rest or (cases == ["-"] and "indeclform" in rest): pos = "D"
            elif len(gens) > 1 or re.search(r"\w+_\w+_\w+", stem) or deg != "-": pos = "A"
            else: pos = "N"
    out = []
    for c in cases:
        for g in gens:
            out.append((from_beta(lemma), f"{pos}-{p}{t}{v}{m}{c}{n}{g}{deg}", dial))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("db")
    ap.add_argument("--morpheus", required=True, type=Path, help="Morpheus checkout, built (bin/cruncher, stemlib/)")
    ap.add_argument("--jobs", type=int, default=os.cpu_count() or 2)
    a = ap.parse_args()
    t0 = time.time()
    db = sqlite3.connect(a.db)

    forms, caps = collections.Counter(), collections.Counter()
    for (text,) in db.execute("SELECT text FROM passages"):
        for w in WORD.findall(text):
            k = key(w)
            if k and k != "’":
                forms[k] += 1
                if w[0].isupper(): caps[k] += 1
    print(f"{len(forms)} forms, {sum(forms.values())} words ({time.time() - t0:.0f}s)", flush=True)

    beta = {f: to_beta(f) for f in forms}
    raw = run_morpheus(sorted({b for b in beta.values() if b}), a.morpheus, a.jobs)
    # capitalised: forms Morpheus does not know in lower case, and forms mostly written with a capital (names:
    # Σωκράτης must not be only a "σωκρατέω")
    named = {f for f in forms if caps[f] * 2 >= forms[f]}
    miss = [f for f, b in beta.items() if b and (b not in raw or f in named)]
    capb = {f: to_beta(f, cap=True) for f in miss}
    raw_cap = run_morpheus(sorted({b for b in capb.values() if b}), a.morpheus, a.jobs)
    print(f"Morpheus: {len(raw)} forms, {sum(1 for b in capb.values() if b in raw_cap)} more capitalised "
          f"({time.time() - t0:.0f}s)", flush=True)

    found: dict[str, list[tuple[str, str, str]]] = {}
    for f, b in beta.items():
        rc = raw_cap.get(capb.get(f)) or []
        rs = (rc + raw.get(b, [])) if f in named else (raw.get(b) or rc)
        if not rs: continue
        seen, lst = set(), []
        for r in rs:
            for x in analyses(r):
                if x[0] and (x[0], x[1]) not in seen:
                    seen.add((x[0], x[1])); lst.append(x)
        if lst: found[f] = lst
    n_morph = len(found)
    if NT_LXX.exists():                                     # Koine forms Morpheus does not know
        for line in NT_LXX.read_text(encoding="utf-8").splitlines():
            if line.startswith("#") or "\t" not in line: continue
            f, rest = line.split("\t", 1)
            if f in forms and f not in found:
                found[f] = [(l, c, "") for l, c, _ in (x.rsplit(" ", 2) for x in rest.split(" ; "))]
    print(f"parsed {len(found)} of {len(forms)} forms ({n_morph} Morpheus); "
          f"{sum(forms[f] for f in found) / sum(forms.values()):.1%} of words", flush=True)

    # how often each lemma is certain (its form has no other lemma) ranks the lemmas of an ambiguous form
    lemma_n = collections.Counter()
    for f, lst in found.items():
        ls = {x[0] for x in lst}
        if len(ls) == 1: lemma_n[next(iter(ls))] += forms[f]
    for f, lst in found.items():
        ls = {x[0] for x in lst}
        for l in ls: lemma_n[l] += 0
    lemma_ids = {l: i for i, l in enumerate(sorted(lemma_n, key=lambda l: (-lemma_n[l], l)))}
    codes: dict[str, int] = {}
    dials: dict[str, int] = {"": 0}
    by_lemma = collections.defaultdict(list)
    rows = []
    for f, lst in found.items():
        lst.sort(key=lambda x: -lemma_n[x[0]])
        parts = []
        for l, c, d in lst:
            parts.append(f"{lemma_ids[l]}.{codes.setdefault(c, len(codes))}.{dials.setdefault(d, len(dials))}")
        rows.append((f, forms[f], ",".join(parts)))
        for l in dict.fromkeys(x[0] for x in lst): by_lemma[lemma_ids[l]].append(f)

    db.executescript("""
        DROP TABLE IF EXISTS parse_codes; DROP TABLE IF EXISTS parse_dial; DROP TABLE IF EXISTS parse_lemmas;
        DROP TABLE IF EXISTS parse_forms; DROP TABLE IF EXISTS parse_lemma_forms;
        CREATE TABLE parse_codes (id INTEGER PRIMARY KEY, code TEXT);
        CREATE TABLE parse_dial (id INTEGER PRIMARY KEY, dial TEXT);
        CREATE TABLE parse_lemmas (id INTEGER PRIMARY KEY, lemma TEXT, n INTEGER);
        CREATE TABLE parse_forms (form TEXT PRIMARY KEY, n INTEGER, a TEXT) WITHOUT ROWID;
        CREATE TABLE parse_lemma_forms (lemma INTEGER PRIMARY KEY, forms TEXT) WITHOUT ROWID;
    """)
    db.executemany("INSERT INTO parse_codes VALUES (?,?)", [(i, c) for c, i in codes.items()])
    db.executemany("INSERT INTO parse_dial VALUES (?,?)", [(i, d) for d, i in dials.items()])
    db.executemany("INSERT INTO parse_lemmas VALUES (?,?,?)", [(i, l, lemma_n[l]) for l, i in lemma_ids.items()])
    db.executemany("INSERT INTO parse_forms VALUES (?,?,?)", rows)
    db.executemany("INSERT INTO parse_lemma_forms VALUES (?,?)",
                   [(l, " ".join(sorted(fs, key=lambda f: -forms[f]))) for l, fs in by_lemma.items()])
    db.execute("CREATE INDEX IF NOT EXISTS parse_lemmas_lemma ON parse_lemmas(lemma)")
    db.commit()
    db.execute("VACUUM")
    print(f"parse tables: {len(rows)} forms, {len(lemma_ids)} lemmas, {len(codes)} codes ({time.time() - t0:.0f}s)")


if __name__ == "__main__":
    sys.exit(main())
