#!/usr/bin/env python3
"""
Parse a CTS/EpiDoc TEI file (Perseus canonical-greekLit or First1KGreek)
into citable passages, using the file's own <refsDecl n="CTS"> cRefPatterns.

Library use:
    from parse_tei import parse_file
    doc = parse_file(path)
    doc.levels      -> ["book", "line"]
    doc.passages    -> [Passage(ref=("1", "1"), text="μῆνιν ἄειδε ..."), ...]

CLI (quick check of one file):
    python parse_tei.py path/to/file.xml [--limit 20]
"""
from __future__ import annotations

import argparse
import re
import sys
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

from lxml import etree

TEI_NS = "http://www.tei-c.org/ns/1.0"

# Elements whose content is not part of the reading text.
DROP_TAGS = {
    "note", "bibl", "rdg", "rdgGrp", "witDetail", "del", "sic", "orig",
    "head", "label", "figDesc", "ref", "fw", "corr_alt",
}
# Inside <choice>, keep the corrected/regularized reading only.
CHOICE_DROP = {"sic", "orig", "abbr"}


LONG_PASSAGE = 8000   # characters; longer passages get split into paragraphs


class ParseError(Exception):
    pass


@dataclass
class Passage:
    ref: tuple[str, ...]
    text: str
    # Filled only for very long passages: the same text split at <p> boundaries.
    paras: list[str] | None = None
    # Other reference systems marked inside the passage (Bekker 1094a / 1094a5, Stephanus 624a,
    # Casaubon 207c, printed page numbers ...): what lexicon citations use for these authors.
    alts: list[str] = field(default_factory=list)


@dataclass
class ParsedText:
    path: Path
    urn: str | None
    levels: list[str]                 # e.g. ["book", "chapter", "section"]
    passages: list[Passage] = field(default_factory=list)
    lang: str | None = None


# ---------------------------------------------------------------- helpers

def _strip_namespaces(root: etree._Element) -> None:
    """Drop namespaces so cRefPattern XPaths can be evaluated without prefixes."""
    for el in root.iter():
        if not isinstance(el.tag, str):
            continue
        if "}" in el.tag:
            el.tag = el.tag.split("}", 1)[1]
        for k in list(el.attrib):
            if k.startswith("{") and not k.startswith("{http://www.w3.org/XML/1998/namespace}"):
                el.attrib[k.split("}", 1)[1]] = el.attrib.pop(k)
    etree.cleanup_namespaces(root)


_XPATH_RE = re.compile(r"#xpath\((.*)\)\s*$", re.S)
_PLACEHOLDER_RE = re.compile(r"""(['"])\$(\d+)\1""")


@dataclass
class _Pattern:
    name: str
    depth: int
    xpath: str            # namespace-free, placeholders as $v1, $v2 ...


def _read_patterns(root: etree._Element) -> list[_Pattern]:
    pats = []
    for rd in root.iter("refsDecl"):
        for cp in rd.findall("cRefPattern"):
            m = _XPATH_RE.search(cp.get("replacementPattern", ""))
            if not m:
                continue
            # Some files escape their quotes (\'$1\'); undo that first.
            xp = m.group(1).replace("\\'", "'").replace('\\"', '"').replace("tei:", "")
            depth = len(set(_PLACEHOLDER_RE.findall(xp)))
            xp = _PLACEHOLDER_RE.sub(lambda mm: f"$v{mm.group(2)}", xp)
            pats.append(_Pattern(cp.get("n") or f"level{depth}", depth, xp))
        if pats:
            break   # first refsDecl that has cRefPatterns wins
    if not pats:
        raise ParseError("no cRefPattern in refsDecl")
    # Keep one pattern per depth, ordered shallow -> deep.
    by_depth = {}
    for p in pats:
        by_depth.setdefault(p.depth, p)
    ordered = [by_depth[d] for d in sorted(by_depth)]
    if [p.depth for p in ordered] != list(range(1, len(ordered) + 1)):
        raise ParseError(f"citation levels not contiguous: {[p.depth for p in ordered]}")
    return ordered


def _enumerate_level(root, pat: _Pattern, prefix: tuple[str, ...]):
    """
    Yield (n, element) for every node at this level under `prefix`.
    The last placeholder is turned into a wildcard [@n] test.
    """
    k = pat.depth
    xp = re.sub(rf"\[\s*@n\s*=\s*\$v{k}\s*\]", "[@n]", pat.xpath)
    vars_ = {f"v{i + 1}": v for i, v in enumerate(prefix)}
    seen = set()
    for el in root.xpath(xp, **vars_):
        n = (el.get("n") or "").strip()
        if not n or n in seen:
            continue
        seen.add(n)
        yield n, el


def element_text(el: etree._Element) -> str:
    """Reading text of an element: drops notes/apparatus, keeps lemma readings."""
    parts: list[str] = []

    def walk(node, in_choice=False):
        tag = node.tag if isinstance(node.tag, str) else None
        if tag is None:                      # comment / PI
            if node.tail:
                parts.append(node.tail)
            return
        drop = tag in DROP_TAGS or (in_choice and tag in CHOICE_DROP)
        # Perseus's English translations tag places as <name><reg>Bodrum [27.466,37.5] (inhabited place),
        # ...</reg><placeName>Halicarnassus</placeName></name>: the <reg> is a gazetteer entry, not text.
        if tag == "reg" and node.getparent() is not None and node.getparent().tag == "name":
            drop = True
        if not drop:
            # Block-level boundaries become a space. Plato's dialogues in Perseus mark
            # each change of speaker with an empty <milestone unit="para"/> and no
            # whitespace; those become a line break ("\n") so the app can start each
            # speaker on a new, indented line.
            if tag == "milestone" and node.get("unit") == "para":
                parts.append(PARA_MARK)
            elif tag in ("l", "p", "lb", "lg", "sp", "speaker") and parts:
                parts.append(" ")
            if node.text:
                parts.append(node.text)
            for child in node:
                walk(child, in_choice=(tag == "choice"))
        if node.tail:
            parts.append(node.tail)

    if el.text:
        parts.append(el.text)
    for child in el:
        walk(child)
    return normalize("".join(parts))


def element_paragraphs(el: etree._Element) -> list[str] | None:
    """Split an element at its top-level <p> descendants, or None if that would lose text."""
    ps = [p for p in el.iter("p") if not any(a.tag == "p" for a in p.iterancestors()) and p is not el]
    if len(ps) < 2:
        return None
    paras = [t for t in (element_text(p) for p in ps) if t]
    whole = element_text(el)
    if sum(len(t) for t in paras) < 0.9 * len(whole):
        return None
    return paras


_WS_RE = re.compile(r"\s+")
PARA_MARK = "\ue000"          # private-use placeholder for a paragraph break while collecting text
_PARA_RE = re.compile(r"\s*(?:\ue000\s*)+")


def normalize(s: str) -> str:
    """NFC, collapse whitespace to single spaces; paragraph marks become a single "\n"."""
    s = unicodedata.normalize("NFC", s)
    s = _WS_RE.sub(" ", s)
    s = _PARA_RE.sub("\n", s)
    return s.strip()


# ---------------------------------------------------------------- other reference systems

_ALT_N = re.compile(r"^\d+[a-z]?\d*$")


def alt_refs(el: etree._Element, state: dict) -> list[str]:
    """
    Page / line markers inside a passage, in document order: <milestone unit="page" resp="Bekker" n="1094a"/>
    and the Bekker <milestone unit="line" n="5"/> after it (-> "1094a5"), Stephanus sections ("624a"),
    Casaubon pages ("207c"), "..._page" milestones (Camerarius), and <pb n="46"/> page breaks.
    `state` carries the current page from one passage to the next, for line markers.
    """
    out = []
    for node in el.iter("milestone", "pb"):
        if any(a.tag in DROP_TAGS for a in node.iterancestors()):
            continue
        n = (node.get("n") or "").strip()
        if not _ALT_N.match(n):
            continue
        unit = (node.get("unit") or "").lower()
        resp = (node.get("resp") or "").lower()
        if node.tag == "pb":
            out.append(n)
        elif unit == "page":
            state["page"] = n
            out.append(n)
        elif unit == "line" and resp == "bekker":
            if state.get("page"):
                out.append(state["page"] + n)
        elif unit == "section" and resp == "stephanus":
            out.append(n)
        elif unit == "casaubonpage" or unit.endswith("_page"):
            out.append(n)
    return out


# ---------------------------------------------------------------- main API

def parse_file(path: str | Path) -> ParsedText:
    path = Path(path)
    parser = etree.XMLParser(remove_blank_text=False, recover=True, huge_tree=True)
    tree = etree.parse(str(path), parser)
    root = tree.getroot()
    _strip_namespaces(root)

    patterns = _read_patterns(root)
    edition = root.find(".//text/body/div")
    urn = edition.get("n") if edition is not None else None
    lang = edition.get("{http://www.w3.org/XML/1998/namespace}lang") if edition is not None else None

    out = ParsedText(path=path, urn=urn, levels=[p.name for p in patterns], lang=lang)

    alt_state: dict = {}

    def recurse(level_idx: int, prefix: tuple[str, ...]):
        pat = patterns[level_idx]
        for n, el in _enumerate_level(root, pat, prefix):
            ref = prefix + (n,)
            if level_idx == len(patterns) - 1:
                text = element_text(el)
                if text:
                    paras = element_paragraphs(el) if len(text) > LONG_PASSAGE else None
                    out.passages.append(Passage(ref, text, paras, alt_refs(el, alt_state)))
            else:
                recurse(level_idx + 1, ref)

    recurse(0, ())
    if not out.passages:
        raise ParseError("no passages extracted")
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("file")
    ap.add_argument("--limit", type=int, default=20, help="passages to print (0 = all)")
    args = ap.parse_args(argv)

    doc = parse_file(args.file)
    print(f"# {doc.urn}  levels={'.'.join(doc.levels)}  passages={len(doc.passages)}", file=sys.stderr)
    for i, p in enumerate(doc.passages):
        if args.limit and i >= args.limit:
            break
        print(f"{'.'.join(p.ref)}\t{p.text}")


if __name__ == "__main__":
    main()
