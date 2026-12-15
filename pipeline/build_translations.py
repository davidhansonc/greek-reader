#!/usr/bin/env python3
"""
English translations for the reader, kept in their own database (english.db) beside greek.db.

The Greek stays the text; the English is reference only. Each English segment is "anchored" to the
Greek passage where it starts, as greek.db cites it, so the app can show the English for whatever
Greek passage is on screen: the segment anchored there, or else the nearest anchor before it in the
book (Homer's English comes in "cards" of 30-40 lines, a tragedy's every ~5 lines).

    python build_translations.py dist/greek.db --out dist/english.db
    python build_translations.py dist/greek.db --out english.db --only tlg0012 tlg0059   (dev)

Sources: the <ti:translation xml:lang="eng"> files of each work's __cts__.xml in Perseus canonical-greekLit
and First1KGreek (both CC BY-SA 4.0), parsed with parse_tei.py like the Greek. Run after build_db.py,
against the same corpora, so the anchors are greek.db's own refs.

english.db
  meta          (key, value)          built_at, schema_version, corpus_versions (= greek.db's), greek_built_at
  translations  (id, work_urn, urn, translator, title, year, description, license, source, citation,
                 segments, matched)   one row per English version; work_urn is greek.db's works.urn
                 without its edition ("urn:cts:greekLit:tlg0012.tlg001"); matched = the share of English
                 segments whose ref was found in the Greek (1.0 = same citation scheme)
  segments      (translation_id, ord, book_ref, passage_ref, src_ref, text)
                 book_ref / passage_ref: the Greek anchor, as greek.db's books.ref / passages.ref
                 ('' where greek.db's books.ref is NULL, i.e. works with one book)
                 src_ref: the English file's own ref(s), "1.33" or "1.33-1.67" when several were merged
                 text: "\n" between the merged English segments and between speakers, as in greek.db

The app: for a book, SELECT passage_ref, ord FROM segments WHERE translation_id = ? AND book_ref = ? once,
then for the passage on screen walk back through the book's passage refs to the first one that has a
segment. English that starts before the book's first anchored passage is anchored at its first passage.
"""
from __future__ import annotations

import argparse
import json
import re
import sqlite3
import sys
import time
from dataclasses import dataclass
from pathlib import Path

from lxml import etree

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_db import CORPORA, CTS, XML_LANG  # noqa: E402
from parse_tei import ParseError, parse_file  # noqa: E402

HERE = Path(__file__).resolve().parent
TEI = "{http://www.tei-c.org/ns/1.0}"
MIN_MATCHED = 0.5        # below this the English is cited some other way: leave it out (listed in the report)

SCHEMA = """
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE translations (id INTEGER PRIMARY KEY, work_urn TEXT NOT NULL, urn TEXT UNIQUE NOT NULL,
                           translator TEXT, title TEXT, year TEXT, description TEXT, license TEXT,
                           source TEXT NOT NULL, citation TEXT NOT NULL, segments INTEGER NOT NULL,
                           matched REAL NOT NULL);
CREATE TABLE segments (translation_id INTEGER NOT NULL REFERENCES translations(id), ord INTEGER NOT NULL,
                       book_ref TEXT NOT NULL, passage_ref TEXT NOT NULL, src_ref TEXT NOT NULL,
                       text TEXT NOT NULL, PRIMARY KEY (translation_id, ord)) WITHOUT ROWID;
CREATE INDEX translations_work ON translations(work_urn);
CREATE INDEX segments_anchor ON segments(translation_id, book_ref, passage_ref);
"""


# ---------------------------------------------------------------- the Greek side (from greek.db)

@dataclass
class GreekWork:
    urn: str                                  # edition urn, as greek.db has it
    refs: list[tuple[str, ...]]               # full refs in reading order, one per passage
    split: list[tuple[str, str]]              # the same, as (books.ref or '', passages.ref)

    @property
    def depth(self) -> int:
        return max((len(r) for r in self.refs), default=0)


def greek_works(db: sqlite3.Connection, only: set[str] | None) -> dict[str, GreekWork]:
    """work urn (no edition) -> its Greek passages, in reading order."""
    out: dict[str, GreekWork] = {}
    rows = db.execute("""
        SELECT w.urn, b.ref, p.ref FROM passages p JOIN books b ON b.id = p.book_id JOIN works w ON w.id = b.work_id
        WHERE p.para <= 1 ORDER BY w.id, b.ord, p.ord""")
    for urn, bref, pref in rows:
        work = work_urn(urn)
        if only and work.rsplit(":", 1)[-1].split(".")[0] not in only:
            continue
        g = out.get(work) or out.setdefault(work, GreekWork(urn, [], []))
        full = tuple(x for x in ((bref,) if bref is not None else ()) + tuple(pref.split(".")) if x)
        g.refs.append(full)
        g.split.append((bref or "", pref))
    return out


def work_urn(edition_urn: str) -> str:
    """urn:cts:greekLit:tlg0012.tlg001.perseus-grc2 -> urn:cts:greekLit:tlg0012.tlg001"""
    head, _, ids = edition_urn.rpartition(":")
    return f"{head}:{'.'.join(ids.split('.')[:2])}"


# ---------------------------------------------------------------- the English side

@dataclass
class English:
    urn: str
    path: Path
    source: str
    description: str | None


def english_versions(work: str) -> list[English]:
    """The work's English translations listed in either corpus's __cts__.xml, whose files exist."""
    tlg, wid = work.rsplit(":", 1)[-1].split(".")[:2]
    out, seen = [], set()
    for source, data_dir in CORPORA:
        cts = data_dir / tlg / wid / "__cts__.xml"
        if not cts.exists():
            continue
        try:
            root = etree.parse(str(cts)).getroot()
        except etree.XMLSyntaxError:
            continue
        for t in root.findall(CTS + "translation"):
            urn = t.get("urn", "")
            if t.get(XML_LANG) != "eng" or urn in seen:
                continue
            f = cts.parent / (urn.split(":")[-1] + ".xml")
            if not f.exists():
                continue
            d = t.find(CTS + "description")
            desc = " ".join((d.text or "").split()) if d is not None and d.text else None
            out.append(English(urn, f, source, desc))
            seen.add(urn)
    return out


def header_info(path: Path) -> dict:
    """Translator, year and license from the TEI header (read without parsing the whole text)."""
    head = []
    with path.open(encoding="utf-8", errors="replace") as fh:
        for line in fh:
            head.append(line)
            if "</teiHeader>" in line or len(head) > 3000:
                break
    s = "".join(head)
    def clean(x): return " ".join(re.sub(r"<[^>]+>", " ", x).split()) or None
    # The titleStmt names the translator in full ("Augustus Taber Murray"); the sourceDesc as printed ("A. T. Murray").
    stmt = re.search(r"<titleStmt.*?</titleStmt>", s, re.S)
    tr = re.findall(r'<editor\b[^>]*role="translator"[^>]*>(.*?)</editor>', stmt.group(0) if stmt else "", re.S) \
        or re.findall(r'<editor\b[^>]*role="translator"[^>]*>(.*?)</editor>', s, re.S)
    src = re.search(r"<sourceDesc.*?</sourceDesc>", s, re.S)
    year = None
    if src:
        m = re.search(r"<date\b[^>]*>(.*?)</date>", src.group(0), re.S)
        year = clean(m.group(1)) if m else None
    lic = re.search(r'<licence\b[^>]*target="([^"]+)"', s)
    return {
        "translator": "; ".join(dict.fromkeys(t for t in (clean(x) for x in tr) if t)) or None,
        "title": clean(m.group(1)) if (m := re.search(r"<title\b[^>]*>(.*?)</title>", s, re.S)) else None,
        "year": year,
        "license": lic.group(1) if lic else None,
    }


# ---------------------------------------------------------------- alignment

_PART = re.compile(r"^(\d+)(.*)$")


def part_key(p: str) -> tuple:
    """Order of one ref part: 2 < 10, 245a < 245b, 'pr' / 'front' / '0' first, 'back' last."""
    m = _PART.match(p)
    if m:
        return (1, int(m.group(1)), m.group(2))
    return (2, 0, p) if p.lower().startswith(("back", "app", "end")) else (0, 0, p)


def ref_key(ref: tuple[str, ...]) -> tuple:
    return tuple(part_key(p) for p in ref)


def norm(ref: tuple[str, ...]) -> tuple[str, ...]:
    """Ref parts as compared between Greek and English: Euclid's English has def_1 / prop_1, its Greek def1 / prop1."""
    return tuple(p.lower().replace("_", "") for p in ref)


_SPACE_PUNCT = re.compile(r"[ \t]+([,.;:!?)\]])")
# Perseus puts its line markers between words with no space around them: "fulfillment,<milestone/>from".
_NO_SPACE = re.compile(r"([,;:!?])(?=[A-Za-z])|(?<=[a-z]{2})([.])(?=[A-Z][a-z])")


def tidy(text: str) -> str:
    """'Halicarnassus , so' -> 'Halicarnassus, so' (the space a dropped tag leaves before punctuation), and
    'fulfillment,from' -> 'fulfillment, from' (the space a line marker took)."""
    text = _SPACE_PUNCT.sub(r"\1", text)
    return _NO_SPACE.sub(lambda m: (m.group(1) or m.group(2)) + " ", text)


def align(greek: GreekWork, eng: list[tuple[tuple[str, ...], str]]) -> tuple[list[tuple[int, str, str]], float, int]:
    """
    English segments -> [(index into greek.refs of the anchor, src_ref, text)], merging segments that share an
    anchor; the share of English segments whose ref (or its prefix / first extension) is in the Greek; and how
    many were left out as front matter (a translator's preface, cited "front.notice", that the Greek lacks).
    """
    grefs = [norm(r) for r in greek.refs]
    pos: dict[str, int] = {}
    for i, r in enumerate(grefs):
        pos.setdefault(".".join(r), i)
    first_with: dict[str, int] = {}                     # ref prefix -> first Greek passage under it
    for i, r in enumerate(grefs):
        for k in range(1, len(r)):
            first_with.setdefault(".".join(r[:k]), i)
    by_top: dict[str, list[tuple[tuple, int]]] = {}     # top-level part -> [(key, index)] for "nearest before"
    for i, r in enumerate(grefs):
        by_top.setdefault(r[0] if len(r) > 1 else "", []).append((ref_key(r), i))
    tops = {r[0] for r in grefs}

    depth = greek.depth
    raw: list[int] = []
    kept: list[tuple[str, str]] = []
    matched = dropped = 0
    for ref, text in eng:
        n = norm(ref)
        if not _PART.match(n[0]) and n[0] not in tops:   # "front", "intro" ... the Greek has no such part
            dropped += 1
            continue
        s = ".".join(n)
        at = pos.get(s)
        if at is None and len(n) > depth:                # English finer (Aristotle 1.1.1 under Greek 1.1)
            at = pos.get(".".join(n[:depth]))
        if at is None and len(n) < depth:                # English coarser by level: first Greek passage in it
            at = first_with.get(s)
        if at is not None:
            matched += 1
        else:                                            # a ref the Greek lacks: the nearest Greek ref before it
            cands = by_top.get(n[0] if depth > 1 else "", [])
            k = ref_key(n[:depth]) if depth > 1 else ref_key(n)
            before = [i for key, i in cands if key <= k]
            at = before[-1] if before else (cands[0][1] if cands else (raw[-1] if raw else 0))
        raw.append(at)
        kept.append((".".join(ref), tidy(text)))

    # A lone ref that jumps ahead and comes back (a typo: Euripides' "5563" between 562 and 564) must not pull
    # everything after it forward: give it its neighbour's anchor. Then never go backwards in the Greek.
    for i in range(len(raw) - 1):
        if raw[i] > raw[i + 1] and (i == 0 or raw[i - 1] <= raw[i + 1]):
            raw[i] = raw[i - 1] if i else raw[i + 1]
    out: list[list] = []
    prev = 0
    for at, (s, text) in zip(raw, kept):
        at = max(at, prev)
        prev = at
        if out and out[-1][0] == at:
            out[-1][1].append(s)
            out[-1][2].append(text)
        else:
            out.append([at, [s], [text]])
    rows = [(at, refs[0] if len(refs) == 1 else f"{refs[0]}-{refs[-1]}", "\n".join(texts))
            for at, refs, texts in out]
    return rows, (matched / len(kept) if kept else 0.0), dropped


# ---------------------------------------------------------------- build

def build(greek_db: Path, out: Path, only: set[str] | None) -> dict:
    t0 = time.time()
    g = sqlite3.connect(greek_db)
    works = greek_works(g, only)
    gmeta = dict(g.execute("SELECT key, value FROM meta"))
    g.close()

    if out.exists():
        out.unlink()
    out.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(out)
    db.executescript(SCHEMA)

    stats = {"works": 0, "translations": 0, "segments": 0, "skipped": [], "failed": [], "partial": []}
    have = set()
    for work in sorted(works):
        greek = works[work]
        if not greek.refs:
            continue
        added = False
        for e in english_versions(work):
            try:
                parsed = parse_file(e.path)
            except (ParseError, etree.XMLSyntaxError, OSError) as ex:
                stats["failed"].append(f"{e.path.name}: {ex}")
                continue
            segs = [(p.ref, p.text) for p in parsed.passages]
            rows, matched, dropped = align(greek, segs)
            stats["front_matter_dropped"] = stats.get("front_matter_dropped", 0) + dropped
            name = e.urn.rsplit(":", 1)[-1]
            if matched < MIN_MATCHED:
                stats["skipped"].append(f"{name}: {'.'.join(parsed.levels)} vs Greek {greek.depth} level(s), "
                                        f"{matched:.0%} of refs found")
                continue
            if matched < 0.95:
                stats["partial"].append(f"{name}: {matched:.0%}")
            info = header_info(e.path)
            cur = db.execute(
                "INSERT INTO translations(work_urn, urn, translator, title, year, description, license, source,"
                " citation, segments, matched) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                (work, e.urn, info["translator"], info["title"], info["year"], e.description, info["license"],
                 e.source, ".".join(parsed.levels), len(rows), round(matched, 3)))
            tid = cur.lastrowid
            db.executemany("INSERT INTO segments VALUES (?,?,?,?,?,?)",
                           [(tid, k, *greek.split[at], src, text) for k, (at, src, text) in enumerate(rows)])
            stats["translations"] += 1
            stats["segments"] += len(rows)
            added = True
        if added:
            stats["works"] += 1
            have.add(work)

    meta = {
        "built_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "schema_version": "1",
        "corpus_versions": gmeta.get("corpus_versions", ""),
        "greek_built_at": gmeta.get("built_at", ""),
    }
    db.executemany("INSERT INTO meta VALUES (?,?)", meta.items())
    db.commit()
    db.execute("VACUUM")
    db.close()
    stats["greek_works"] = len(works)
    stats["seconds"] = round(time.time() - t0, 1)
    stats["size_mb"] = round(out.stat().st_size / 1e6, 1)
    return stats


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("greek_db", type=Path)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--only", nargs="*", help="TLG/author ids to include (e.g. tlg0012)")
    ap.add_argument("--report", type=Path, default=HERE / "translations_report.json")
    a = ap.parse_args(argv)
    stats = build(a.greek_db, a.out, set(a.only) if a.only else None)
    a.report.write_text(json.dumps(stats, ensure_ascii=False, indent=2), encoding="utf-8")
    lists = {k: stats.pop(k) for k in ("skipped", "failed", "partial")}
    print(json.dumps(stats))
    for k, v in lists.items():
        print(f"{len(v)} {k}" + "".join(f"\n  {x}" for x in v[:15]), file=sys.stderr)


if __name__ == "__main__":
    main()
