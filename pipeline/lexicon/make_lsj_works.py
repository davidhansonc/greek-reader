"""
Make app/src/main/assets/lexicon/lsj_works.json: LSJ's author and work abbreviations -> TLG work ids, so that
the reader's Lexicon (Logeion) can turn a citation like "Pl. Lg. 880e" or "Hdt. 4.25" into a link that opens
the passage (greekreader://cite?w=tlg0059.tlg034&r=880e). The same file is used by the Greek Bible app.

  python3 pipeline/lexicon/make_lsj_works.py PATH/TO/lexica/CTS_XML_TEI/perseus/pdllex/grc/lsj

Source: Perseus's LSJ (github.com/PerseusDL/lexica, CC BY-SA), where every citation carries its CTS urn:
<bibl n="urn:cts:greekLit:tlg0059.tlg034:880e"><author>Pl.</author> <title>Lg.</title> 880e</bibl>.

Output:
  "w": {"Pl.|Lg.": "0059.034", "Hdt.|": "0016.001", "Il.|": "0012.001", ...}   author|title -> tlgAAAA.tlgWWW
  "n": {"D.": {"18": ["0014.018", 1], ...}, ...}  authors cited by number only (D. 18.42 = speech 18 section 42):
       first number -> [work, 1 if that number is dropped from the passage reference]
"n" keys can also be author|title (Pl.|Alc.: Alcibiades I or II by the first number), see MANUAL_N.
A key is kept only when at least 85% of its citations point to one work.
"""
import collections, glob, json, re, sys
from pathlib import Path
from lxml import etree

# Citations Perseus's LSJ leaves without a urn, so they can't be learned from it. Pl. Alc. 1.122c is
# Alcibiades I 122c (without this the title "Alc." alone is taken for the poet Alcaeus).
MANUAL_N = {"Pl.|Alc.": {"1": ["0059.013", 1], "2": ["0059.014", 1]}}

def txt(e):
    return re.sub(r"\s+", " ", "".join(e.itertext())).strip() if e is not None else ""

def main(src):
    by_key = collections.defaultdict(collections.Counter)
    by_num = collections.defaultdict(collections.Counter)            # (author, first number) -> works
    drop = collections.defaultdict(collections.Counter)              # (author, first number, work) -> dropped?
    for f in sorted(glob.glob(str(Path(src) / "*.xml"))):
        for _, el in etree.iterparse(f, tag="bibl", recover=True, huge_tree=True):
            m = re.match(r"urn:cts:greekLit:tlg(\d{4})\.tlg(\d{3})(?:\.[^:]*)?:?(.*)", el.get("n") or "")
            if m:
                w, ref = f"{m.group(1)}.{m.group(2)}", m.group(3)
                a, t = txt(el.find("author")), txt(el.find("title"))
                by_key[(a, t)][w] += 1
                if a and not t:
                    rest = txt(el)
                    rest = rest[len(a):].strip() if rest.startswith(a) else rest
                    n = re.match(r"(\d+)\.", rest)
                    if n:
                        by_num[(a, n.group(1))][w] += 1
                        drop[(a, n.group(1), w)][not re.match(n.group(1) + r"(:|$)", ref)] += 1
            el.clear()
    out_w, out_n = {}, {}
    for (a, t), c in by_key.items():
        if a in ("Id.", "id.") or t.lower() in ("fr.", "fr", "fragm."):
            continue
        w, k = c.most_common(1)[0]
        tot = sum(c.values())
        if w.startswith(("0031.", "0527.")):                       # NT and LXX: linked inside this app instead
            continue
        if k >= 2 and k / tot >= 0.85:
            out_w[f"{a}|{t}"] = w
        elif a and not t:                                         # number-selected works (orators, Bacchylides ...)
            sub = {}
            for (a2, n), c2 in by_num.items():
                if a2 != a: continue
                w2, k2 = c2.most_common(1)[0]
                if k2 / sum(c2.values()) >= 0.85:
                    sub[n] = [w2, 1 if drop[(a, n, w2)].most_common(1)[0][0] else 0]
            if sub:
                out_n[a] = dict(sorted(sub.items(), key=lambda x: int(x[0])))
    out_n.update(MANUAL_N)
    res = {"w": dict(sorted(out_w.items())), "n": dict(sorted(out_n.items()))}
    out = Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "assets" / "lexicon" / "lsj_works.json"
    out.write_text(json.dumps(res, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print(f"wrote {out}: {len(out_w)} abbreviations, {len(out_n)} number-selected authors")

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "lexica/CTS_XML_TEI/perseus/pdllex/grc/lsj")
