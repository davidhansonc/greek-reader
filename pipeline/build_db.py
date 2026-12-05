#!/usr/bin/env python3
"""
Build greek.db (SQLite) from the Perseus and First1KGreek corpora.

Table of contents in the app: Author -> Work -> Book -> passages.
"Book" is each work's top-level citation unit (book, chapter, speech...).
Works cited by a single level (e.g. tragedies by line) get one book.

Usage:
    python build_db.py                      # full build -> ../app/src/main/assets/greek.db
    python build_db.py --out greek.db
    python build_db.py --only tlg0012 tlg0016   # just these authors (dev)
    python build_db.py --fts                # also build a full-text search index

Text fixes in corrections.json (exported from the app's Text corrections screen,
merged with corrections_tool.py) are applied to passage text as it is written.
"""
from __future__ import annotations

import argparse
import json
import re
import sqlite3
import sys
import time
import unicodedata
from dataclasses import dataclass
from pathlib import Path

import yaml
from lxml import etree

from corrections_tool import CorrectionIndex
from parse_tei import ParseError, parse_file

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
CTS = "{http://chs.harvard.edu/xmlns/cts}"
XML_LANG = "{http://www.w3.org/XML/1998/namespace}lang"

# Source corpora, in order of preference when both have the same work.
CORPORA = [
    ("perseus", ROOT / "corpora" / "canonical-greekLit" / "data"),
    ("first1k", ROOT / "corpora" / "First1KGreek" / "data"),
]
# Edition-name preference within a work (lower = better), then higher version number.
EDITION_RANK = {"perseus": 0, "opp": 1, "1st1K": 2}

BIG_UNIT = 20000   # chars; single-level works with units this big get one book per unit

SCHEMA = """
PRAGMA foreign_keys = ON;
CREATE TABLE meta     (key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE authors  (id INTEGER PRIMARY KEY, tlg_id TEXT UNIQUE NOT NULL,
                       name_eng TEXT NOT NULL, name_grc TEXT, sort_key TEXT NOT NULL);
CREATE TABLE works    (id INTEGER PRIMARY KEY, author_id INTEGER NOT NULL REFERENCES authors(id),
                       urn TEXT UNIQUE NOT NULL, title_eng TEXT, title_grc TEXT,
                       citation TEXT NOT NULL, source TEXT NOT NULL, edition_desc TEXT,
                       sort_key TEXT NOT NULL);
CREATE TABLE books    (id INTEGER PRIMARY KEY, work_id INTEGER NOT NULL REFERENCES works(id),
                       ref TEXT, label TEXT NOT NULL, ord INTEGER NOT NULL);
CREATE TABLE passages (id INTEGER PRIMARY KEY, book_id INTEGER NOT NULL REFERENCES books(id),
                       ref TEXT NOT NULL, para INTEGER NOT NULL DEFAULT 0,
                       ord INTEGER NOT NULL, text TEXT NOT NULL);
CREATE INDEX works_author ON works(author_id, sort_key);
CREATE INDEX books_work   ON books(work_id, ord);
CREATE INDEX passages_book ON passages(book_id, ord);
-- Other reference systems inside the passages (Bekker 1094a5, Stephanus 624a, Casaubon 207c, page
-- numbers): lexicon citations use them for Aristotle, Athenaeus ... The app opens book_id at ref/para.
CREATE TABLE altrefs  (work_id INTEGER NOT NULL REFERENCES works(id), ref TEXT NOT NULL,
                       book_id INTEGER NOT NULL, passage_ref TEXT NOT NULL, para INTEGER NOT NULL DEFAULT 0,
                       PRIMARY KEY (work_id, ref)) WITHOUT ROWID;
"""


@dataclass
class Edition:
    source: str
    path: Path
    urn: str
    rank: tuple


def sort_key(s: str) -> str:
    s = unicodedata.normalize("NFD", s or "")
    s = "".join(c for c in s if not unicodedata.combining(c))
    return re.sub(r"^(pseudo-|ps\.-?|the )", "", s.lower()).strip()


def text_of(el, tag, prefer=("eng", "en", "lat", "grc")):
    """First <ti:tag> by language preference -> (preferred_text, greek_text)."""
    found = {}
    for t in el.findall(CTS + tag):
        txt = " ".join((t.text or "").split())
        if txt:
            found.setdefault(t.get(XML_LANG), txt)
    best = next((found[l] for l in prefer if l in found), next(iter(found.values()), None))
    return best, found.get("grc")


def edition_rank(source: str, urn: str) -> tuple:
    name = urn.rsplit(".", 1)[-1]                       # e.g. perseus-grc2, 1st1K-grc1
    m = re.match(r"(.+?)-grc(\d*)$", name)
    prefix, num = (m.group(1), int(m.group(2) or 0)) if m else (name, 0)
    src_rank = [c[0] for c in CORPORA].index(source)
    return (src_rank, EDITION_RANK.get(prefix, 9), -num)


def load_overrides() -> dict:
    p = HERE / "overrides.yaml"
    data = yaml.safe_load(p.read_text(encoding="utf-8")) if p.exists() else None
    data = data or {}
    data.setdefault("authors", {})
    data.setdefault("works", {})
    data["exclude_authors"] = set(data.get("exclude_authors") or [])
    data["exclude_works"] = set(data.get("exclude_works") or [])
    return data


def scan(only: set[str] | None, ov: dict):
    """Collect author metadata and the best Greek edition per work."""
    authors: dict[str, dict] = {}
    works: dict[str, dict] = {}       # work urn -> info incl. candidate editions

    for source, data_dir in CORPORA:
        if not data_dir.is_dir():
            print(f"warning: missing corpus {data_dir} (run fetch.sh)", file=sys.stderr)
            continue
        for tg_cts in sorted(data_dir.glob("*/__cts__.xml")):
            tlg = tg_cts.parent.name
            if (only and tlg not in only) or tlg in ov["exclude_authors"]:
                continue
            try:
                tg = etree.parse(str(tg_cts)).getroot()
            except etree.XMLSyntaxError:
                continue
            name, name_grc = text_of(tg, "groupname")
            a = authors.setdefault(tlg, {"name_eng": name or tlg, "name_grc": name_grc})
            if not a.get("name_grc") and name_grc:
                a["name_grc"] = name_grc

            for w_cts in sorted(tg_cts.parent.glob("*/__cts__.xml")):
                try:
                    w = etree.parse(str(w_cts)).getroot()
                except etree.XMLSyntaxError:
                    continue
                wurn = w.get("urn")
                if not wurn or wurn in ov["exclude_works"]:
                    continue
                title, _ = text_of(w, "title")
                info = works.setdefault(wurn, {"tlg": tlg, "title_eng": title,
                                               "title_grc": None, "editions": []})
                info["title_eng"] = info["title_eng"] or title
                for ed in w.findall(CTS + "edition"):
                    eurn = ed.get("urn", "")
                    if "-grc" not in eurn:
                        continue
                    f = w_cts.parent / (eurn.split(":")[-1] + ".xml")
                    if not f.exists():
                        continue
                    label, label_grc = text_of(ed, "label", prefer=("grc",))
                    desc, _ = text_of(ed, "description")
                    info["title_grc"] = info["title_grc"] or label_grc
                    info["editions"].append(
                        Edition(source, f, eurn, edition_rank(source, eurn)) )
                    info.setdefault("desc", {})[eurn] = desc
    return authors, works


def load_bekker_estimates() -> dict:
    """bekker_estimates.tsv (estimate_bekker.py): work -> passage ref -> [Bekker refs]."""
    out: dict = {}
    f = HERE / "bekker_estimates.tsv"
    if f.exists():
        for line in f.read_text(encoding="utf-8").splitlines():
            if line.startswith("#") or not line.strip():
                continue
            work, ref, passage = line.split("\t")
            out.setdefault(work, {}).setdefault(passage, []).append(ref)
    return out


_INLINE = re.compile(r"(?<![\d\[])(\d{1,3})(?:\s*\[\s*(\d{1,3})\s*\])?\s*[.,]\s")


def add_inline_sections(passages, opt: dict) -> None:
    """Section numbers printed in the text ("21 [90]. Δεῖ"): add "<cite book>.<number>" to each passage's alts."""
    books = {str(k): str(v) for k, v in (opt.get("books") or {}).items()}
    bracket_only = {str(b) for b in opt.get("bracket_only") or []}
    for p in passages:
        bk = p.ref[0]
        if bk not in books:
            continue
        for m in _INLINE.finditer(p.text):
            n = m.group(2) or (None if bk in bracket_only else m.group(1))
            if n:
                p.alts.append(f"{books[bk]}.{n}")


def book_label(level: str, n: str) -> str:
    return f"{level.capitalize()} {n}"


def build(out: Path, only: set[str] | None, fts: bool) -> dict:
    ov = load_overrides()
    fixes = CorrectionIndex.load(HERE / "corrections.json")
    t0 = time.time()
    authors, works = scan(only, ov)
    bekker = load_bekker_estimates()

    if out.exists():
        out.unlink()
    out.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(out)
    db.executescript(SCHEMA)

    stats = {"authors": 0, "works": 0, "books": 0, "passages": 0, "failed": [], "work_urns": [],
             "work_urns_ed": []}
    author_ids: dict[str, int] = {}

    for wurn in sorted(works):
        info = works[wurn]
        if not info["editions"]:
            continue
        w_ov = ov["works"].get(wurn, {})
        eds = sorted(info["editions"], key=lambda e: e.rank)
        if w_ov.get("edition"):
            eds.sort(key=lambda e: e.urn != w_ov["edition"])

        parsed = ed = None
        for ed in eds:                                   # fall back to next edition on failure
            try:
                parsed = parse_file(ed.path)
                break
            except (ParseError, etree.XMLSyntaxError, OSError) as e:
                stats["failed"].append(f"{ed.path.name}: {e}")
        if parsed is None:
            continue

        # Some works are split over several files of one corpus (Diodorus: books 1-5, 11-17, 18-20):
        # add the books the chosen file lacks from the others, cited the same way.
        urn_of = {}
        if len(parsed.levels) > 1:
            have = {p.ref[0] for p in parsed.passages}
            added = False
            for other in eds:
                if other is ed or other.source != ed.source:
                    continue
                try:
                    more = parse_file(other.path)
                except (ParseError, etree.XMLSyntaxError, OSError):
                    continue
                if len(more.levels) != len(parsed.levels):
                    continue
                new = [p for p in more.passages if p.ref[0] not in have]
                for p in new:
                    urn_of[id(p)] = other.urn
                if new:
                    have |= {p.ref[0] for p in new}
                    parsed.passages += new
                    added = True
            if added:
                order = {}
                for p in parsed.passages:
                    order.setdefault(p.ref[0], len(order))
                num = lambda b: (0, int(b), "") if b.isdigit() else (1, order[b], b)
                parsed.passages.sort(key=lambda p: num(p.ref[0]))   # stable: keeps order within a book
                stats.setdefault("merged", []).append(ed.urn)

        if w_ov.get("inline_sections"):
            add_inline_sections(parsed.passages, w_ov["inline_sections"])
        est = bekker.get(wurn.rsplit(":", 1)[-1])
        if est and not any(re.match(r"\d+[ab]\d*$", a) for p in parsed.passages for a in p.alts):
            for p in parsed.passages:
                p.alts.extend(est.get(".".join(p.ref), ()))

        tlg = info["tlg"]
        if tlg not in author_ids:
            a = {**authors[tlg], **ov["authors"].get(tlg, {})}
            cur = db.execute(
                "INSERT INTO authors(tlg_id, name_eng, name_grc, sort_key) VALUES (?,?,?,?)",
                (tlg, a["name_eng"], a.get("name_grc"), sort_key(a["name_eng"])))
            author_ids[tlg] = cur.lastrowid
            stats["authors"] += 1

        title_eng = w_ov.get("title_eng", info["title_eng"])
        title_grc = w_ov.get("title_grc", info["title_grc"])
        cur = db.execute(
            "INSERT INTO works(author_id, urn, title_eng, title_grc, citation, source, edition_desc, sort_key)"
            " VALUES (?,?,?,?,?,?,?,?)",
            (author_ids[tlg], ed.urn, title_eng, title_grc, ".".join(parsed.levels),
             ed.source, info.get("desc", {}).get(ed.urn), sort_key(title_eng or ed.urn)))
        work_id = cur.lastrowid
        stats["works"] += 1
        stats["work_urns"].append(wurn)
        stats["work_urns_ed"].append(ed.urn)

        # Single-level works normally become one book. But if their units are
        # huge (some commentaries are cited only by "chapter"), make each unit a book.
        single = len(parsed.levels) == 1
        if single:
            lens = sorted(len(p.text) for p in parsed.passages)
            if lens[len(lens) // 2] > BIG_UNIT:
                single = False
                parsed.levels.append("paragraph")

        book_ids: dict[str, int] = {}
        rows = []
        alts: dict[str, tuple] = {}
        for p in parsed.passages:
            bref = None if single else p.ref[0]
            if bref not in book_ids:
                label = (title_eng or "Text") if single else book_label(parsed.levels[0], bref)
                cur = db.execute("INSERT INTO books(work_id, ref, label, ord) VALUES (?,?,?,?)",
                                 (work_id, bref, label, len(book_ids)))
                book_ids[bref] = cur.lastrowid
            pref = ".".join(p.ref if single else p.ref[1:])
            # Long passages are stored one paragraph per row (same ref, para = 1, 2, ...).
            chunks = p.paras if p.paras else [p.text]
            for a in p.alts:
                alts.setdefault(a, (work_id, a, book_ids[bref], pref, 1 if p.paras else 0))
            for k, chunk in enumerate(chunks):
                para = k + 1 if p.paras else 0
                chunk = fixes.apply(urn_of.get(id(p), ed.urn), bref, pref, para, chunk)
                rows.append((book_ids[bref], pref, para, len(rows), chunk))
        db.executemany("INSERT INTO passages(book_id, ref, para, ord, text) VALUES (?,?,?,?,?)", rows)
        db.executemany("INSERT INTO altrefs VALUES (?,?,?,?,?)", alts.values())
        stats["altrefs"] = stats.get("altrefs", 0) + len(alts)
        stats["books"] += len(book_ids)
        stats["passages"] += len(rows)

    if fts:
        db.executescript("""
            CREATE VIRTUAL TABLE passages_fts USING fts5(text, content='passages', content_rowid='id',
                                                         tokenize='unicode61 remove_diacritics 2');
            INSERT INTO passages_fts(passages_fts) VALUES ('rebuild');
        """)

    versions_file = ROOT / "corpora" / "VERSIONS"
    meta = {
        "built_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "schema_version": "1",
        "corpus_versions": versions_file.read_text().strip() if versions_file.exists() else "",
    }
    db.executemany("INSERT INTO meta VALUES (?,?)", meta.items())
    db.commit()
    db.execute("VACUUM")
    db.close()

    stats["corrections"] = fixes.report(built_works=set(stats["work_urns_ed"]))
    stats.pop("work_urns_ed")
    stats["seconds"] = round(time.time() - t0, 1)
    stats["size_mb"] = round(out.stat().st_size / 1e6, 1)
    return stats


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=ROOT / "app" / "src" / "main" / "assets" / "greek.db")
    ap.add_argument("--only", nargs="*", help="TLG/author ids to include (e.g. tlg0012)")
    ap.add_argument("--fts", action="store_true", help="build FTS5 search index")
    ap.add_argument("--report", type=Path, default=HERE / "build_report.json")
    args = ap.parse_args(argv)

    stats = build(args.out, set(args.only) if args.only else None, args.fts)
    args.report.write_text(json.dumps(stats, ensure_ascii=False, indent=2), encoding="utf-8")
    failed = stats.pop("failed")
    stats.pop("work_urns")
    fx = stats.pop("corrections")
    merged = stats.pop("merged", [])
    print(json.dumps(stats))
    print(f"{len(merged)} work(s) merged from several files", file=sys.stderr)
    print(f"corrections: {fx['applied']} applied, {len(fx['built_in'])} already upstream, "
          f"{len(fx['stale'])} stale", file=sys.stderr)
    print(f"{len(failed)} edition(s) failed to parse; see {args.report.name}", file=sys.stderr)


if __name__ == "__main__":
    main()
