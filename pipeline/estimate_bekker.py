#!/usr/bin/env python3
"""
Estimate Bekker numbers for the Aristotle works whose only text (First1KGreek, Bekker's 1837 Oxford
reprint) has no Bekker markers, so that lexicon citations like "Arist. HA 492a12" can find the passage.

Method: LSJ cites these works by Bekker number under a headword, so each citation says "this word is
near Bekker line X". The script finds the headword in the text near where a straight proportional
guess puts X, keeps the matches that agree in order (longest increasing run), and interpolates between
them; four rounds, each with a narrower window. Tested on the works that do have Bekker markers
(Perseus: EN, Metaph., Pol., Rh., Po. ...): median error 1 line, 90% within 2-9 lines, out of ~37 a column.

Output: bekker_estimates.tsv, read by build_db.py: work, Bekker ref (page "492a" and every 5th line
"492a10"), passage ref (book.chapter...) that holds it.

    python estimate_bekker.py PATH/TO/lexica/CTS_XML_TEI/perseus/pdllex/grc/lsj
(corpora from fetch.sh; lexica: github.com/PerseusDL/lexica)
"""
from __future__ import annotations

import bisect
import collections
import glob
import re
import sys
import unicodedata
from pathlib import Path

from lxml import etree

from build_db import CORPORA, edition_rank
from parse_tei import ParseError, parse_file

HERE = Path(__file__).resolve().parent
OUT = HERE / "bekker_estimates.tsv"
L = 37                      # lines in a Bekker column, for turning refs into one number line
MIN_CITES = 15              # fewer citations than this: no estimate
BETA = dict(zip("abgdezhqiklmncoprstufxyw", "αβγδεζηθικλμνξοπρστυφχψω"))


def letters(s: str) -> str:
    s = unicodedata.normalize("NFD", s.lower().replace("ϲ", "σ").replace("ς", "σ"))
    return "".join(c for c in s if c.isalpha() and not unicodedata.combining(c))


def lin(page: str, line: int) -> int:
    m = re.match(r"(\d+)([ab])$", page)
    return (int(m.group(1)) * 2 + (m.group(2) == "b")) * L + line


def unlin(x: int) -> tuple[str, int]:
    col, line = divmod(x, L)
    if line == 0:
        col, line = col - 1, L
    return f"{col // 2}{'ab'[col % 2]}", line


def stem(word: str) -> str | None:
    if len(word) < 5:
        return None
    return word[:6] if len(word) >= 8 else word[:-1] if len(word) > 5 else word


def lsj_citations(lsj_dir: str) -> dict[str, list[tuple[str, int]]]:
    """tlgWWW -> [(headword stem, Bekker line number)] for Aristotle (tlg0086)."""
    out = collections.defaultdict(list)
    for f in sorted(glob.glob(str(Path(lsj_dir) / "*.xml"))):
        for _, e in etree.iterparse(f, tag="entryFree", recover=True, huge_tree=True):
            st = stem("".join(BETA.get(c, "") for c in (e.get("key") or "").lower()))
            if st:
                for b in e.iter("bibl"):
                    m = re.match(r"urn:cts:greekLit:tlg0086\.(tlg\d{3})[^:]*:(\d+[ab]):?(\d+)$", b.get("n") or "")
                    if m:
                        out[m.group(1)].append((st, lin(m.group(2), int(m.group(3)))))
            e.clear()
    return out


def ends(bs: list[int]) -> tuple[int, int]:
    """The work's Bekker range: the largest run of citations without a gap of 15 columns (LSJ's urns
    sometimes put another work's citations, or misprints, under this one)."""
    bs = sorted(bs)
    runs, cur = [], [bs[0]]
    for x in bs[1:]:
        if x - cur[-1] > 15 * L:
            runs.append(cur); cur = []
        cur.append(x)
    runs.append(cur)
    best = max(runs, key=len)
    return best[0] - L // 2, best[-1] + L // 2


def calibrate(text: str, cites, start: int, end: int, rounds: int = 4):
    """-> function: letter position in text -> Bekker line number."""
    n = len(text)
    occ = {st: [m.start() for m in re.finditer(re.escape(st), text)] for st, _ in cites}
    xs, ys = [start, end], [0, n]

    def interp(x, xs, ys):
        i = bisect.bisect_right(xs, x)
        if i <= 0:
            return ys[0]
        if i >= len(xs):
            return ys[-1]
        x0, x1, y0, y1 = xs[i - 1], xs[i], ys[i - 1], ys[i]
        return y0 if x1 == x0 else y0 + (y1 - y0) * (x - x0) / (x1 - x0)

    win = 0.08 * n
    for _ in range(rounds):
        pts = []
        for st, b in cites:
            o = occ[st]
            if not o or len(o) > 40:
                continue
            e = interp(b, xs, ys)
            i = bisect.bisect_left(o, e)
            cand = [p for p in o[max(0, i - 2):i + 2] if abs(p - e) < win]
            if cand:
                pts.append((b, min(cand, key=lambda p: abs(p - e))))
        pts.sort()
        tails, tidx, prev = [], [], [-1] * len(pts)       # longest run increasing in both
        for k, (_, p) in enumerate(pts):
            j = bisect.bisect_right(tails, p)
            if j == len(tails):
                tails.append(p); tidx.append(k)
            else:
                tails[j] = p; tidx[j] = k
            prev[k] = tidx[j - 1] if j > 0 else -1
        chain, k = [], tidx[-1] if tidx else -1
        while k >= 0:
            chain.append(pts[k]); k = prev[k]
        chain.reverse()
        xs = [start] + [b for b, _ in chain] + [end]
        ys = [0] + [p for _, p in chain] + [n]
        win = max(0.01 * n, win / 2)
    return lambda p: interp(p, ys, xs), len(chain)


def best_edition(work_dir: Path) -> Path | None:
    files = [f for f in work_dir.glob("*.xml") if "-grc" in f.name]
    if not files:
        return None
    return min(files, key=lambda f: edition_rank("first1k", f.stem))


def has_bekker(work: str) -> bool:
    for source, data in CORPORA:
        for f in (data / "tlg0086" / work).glob("*grc*.xml"):
            if 'resp="Bekker"' in f.read_text(encoding="utf-8", errors="ignore"):
                return True
    return False


def main(lsj_dir: str):
    cites = lsj_citations(lsj_dir)
    first1k = dict(CORPORA)["first1k"] / "tlg0086"
    rows = []
    for wd in sorted(first1k.glob("tlg*")):
        work = wd.name
        cs = cites.get(work, [])
        if len(cs) < MIN_CITES or has_bekker(work):
            continue
        f = best_edition(wd)
        if f is None:
            continue
        try:
            doc = parse_file(f)
        except (ParseError, etree.XMLSyntaxError, OSError) as e:
            print(f"{work}: {e}", file=sys.stderr)
            continue
        starts, text = [], []
        pos = 0
        for p in doc.passages:
            starts.append(pos)
            t = letters(p.text)
            text.append(t)
            pos += len(t)
        text = "".join(text)
        lo, hi = ends([b for _, b in cs])
        sub = [c for c in cs if lo <= c[1] <= hi]
        to_bekker, anchors = calibrate(text, sub, lo, hi)
        if anchors < 0.4 * len(sub):
            # The citations may cover more than this text (LSJ files Prior and Posterior Analytics under
            # one urn): try narrower ranges of them and keep the one that lines up best.
            bs = sorted(b for _, b in sub)
            qs = sorted({bs[int(q * (len(bs) - 1))] for q in [i / 10 for i in range(11)]})
            for a in qs:
                for z in qs:
                    if z - a < 6 * L:
                        continue
                    trial = [c for c in sub if a <= c[1] <= z]
                    f, k = calibrate(text, trial, a - L // 2, z + L // 2)
                    if k > anchors:
                        to_bekker, anchors, lo, hi, cs_ = f, k, a - L // 2, z + L // 2, trial
            sub = [c for c in sub if lo <= c[1] <= hi]
        cs = sub
        if anchors < 0.4 * len(cs):                       # the headwords don't line up with this text
            print(f"{work}: skipped, only {anchors} of {len(cs)} citations found in the text", file=sys.stderr)
            continue
        # every 5th line (and each column's start) -> the passage that holds it
        marks = {}
        for i, p in enumerate(doc.passages):
            a = round(to_bekker(starts[i]))
            z = round(to_bekker(starts[i + 1] if i + 1 < len(starts) else len(text)))
            for x in range(a, z + 1):
                page, line = unlin(x)
                if line == 1:
                    marks.setdefault(page, p.ref)
                if line % 5 == 0 or line == 1:
                    marks.setdefault(f"{page}{line}", p.ref)
        for ref, pref in marks.items():
            rows.append((f"tlg0086.{work}", ref, ".".join(pref)))
        print(f"{work}: {len(cs)} citations, {anchors} anchors, {unlin(lo)[0]}-{unlin(hi)[0]}, {len(marks)} refs",
              file=sys.stderr)
    with OUT.open("w", encoding="utf-8") as fh:
        fh.write("# work\tbekker\tpassage  (estimate_bekker.py: estimated from LSJ citations, not printed in the text)\n")
        for r in rows:
            fh.write("\t".join(r) + "\n")
    print(f"wrote {OUT}: {len(rows)} rows", file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "lexica/CTS_XML_TEI/perseus/pdllex/grc/lsj")
