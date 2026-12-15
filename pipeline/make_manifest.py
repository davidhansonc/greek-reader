#!/usr/bin/env python3
"""
Write manifest.json for a compressed library, the file the app checks for updates.

Usage: python make_manifest.py dist/greek.db dist/greek.db.gz --url URL --out dist/manifest.json
"""
import argparse
import hashlib
import json
import sqlite3
import time
from pathlib import Path


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("db", type=Path)
    ap.add_argument("gz", type=Path)
    ap.add_argument("--url", required=True, help="public download URL of the .gz file")
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--english", nargs=3, metavar=("DB", "GZ", "URL"),
                    help="english.db, its .gz and the .gz's download URL (build_translations.py): an optional, "
                         "separate download, listed under \"english\"")
    args = ap.parse_args(argv)

    con = sqlite3.connect(args.db)
    meta = dict(con.execute("SELECT key, value FROM meta"))
    con.close()

    manifest = {
        # Increases with every published build; the app compares it with what it has.
        "version": int(time.strftime("%Y%m%d%H%M", time.gmtime())),
        "url": args.url,
        "sha256": sha256(args.gz),
        "size": args.gz.stat().st_size,
        "db_size": args.db.stat().st_size,
        "schema_version": int(meta.get("schema_version", "1")),
        "built_at": meta.get("built_at"),
        "corpus_versions": meta.get("corpus_versions", ""),
    }
    if args.english:
        edb, egz, eurl = Path(args.english[0]), Path(args.english[1]), args.english[2]
        con = sqlite3.connect(edb)
        emeta = dict(con.execute("SELECT key, value FROM meta"))
        n = con.execute("SELECT COUNT(*) FROM translations").fetchone()[0]
        con.close()
        manifest["english"] = {
            "url": eurl,
            "sha256": sha256(egz),
            "size": egz.stat().st_size,
            "db_size": edb.stat().st_size,
            "schema_version": int(emeta.get("schema_version", "1")),
            "built_at": emeta.get("built_at"),
            "translations": n,
        }
    args.out.write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
