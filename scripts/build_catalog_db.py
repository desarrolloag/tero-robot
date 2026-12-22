import json
import os
import re
import sqlite3
import time

import argparse
from pathlib import Path
from tempfile import TemporaryDirectory

parser = argparse.ArgumentParser(
    description="Genera la base intermedia para la integración del árbol"
)
parser.add_argument("input", type=Path, help="JSON con RECORDS")
parser.add_argument("output", type=Path, help="Base intermedia SQLite")
parser.add_argument("--context", type=Path, help="Texto institucional UTF-8 opcional")
args = parser.parse_args()
args.output.parent.mkdir(parents=True, exist_ok=True)
work = TemporaryDirectory(dir=args.output.parent)
OUT_DB = Path(work.name) / "base.db"


def normalize_code(val: str) -> str:
    return re.sub(r"[^A-Z0-9]", "", val.upper())


t0 = time.time()
with open(args.input, encoding="utf-8") as f:
    data = json.load(f)

records = data.get("RECORDS", [])
valid_rows = []
for r in records:
    ces = str(r.get("CES", "")).strip()
    if not ces or ces.upper() == "MUESTRA":
        continue
    num_parte = str(r.get("NUM_PARTE", "")).strip()
    parte = str(r.get("PARTE", "")).strip()
    if not num_parte:
        num_parte = parte
    if not normalize_code(num_parte):
        continue
    valid_rows.append(
        (num_parte, parte, normalize_code(num_parte), normalize_code(parte), ces)
    )

if not valid_rows:
    raise ValueError("El archivo no contiene productos válidos")

conn = sqlite3.connect(OUT_DB)
cur = conn.cursor()
cur.execute("PRAGMA journal_mode = OFF")
cur.execute("PRAGMA synchronous = OFF")
cur.execute("PRAGMA page_size = 4096")

cur.execute("""
CREATE TABLE products (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    num_parte TEXT NOT NULL,
    parte TEXT NOT NULL,
    code_norm TEXT NOT NULL,
    parte_norm TEXT NOT NULL,
    ces TEXT NOT NULL
)
""")

cur.executemany(
    "INSERT INTO products (num_parte, parte, code_norm, parte_norm, ces) VALUES (?, ?, ?, ?, ?)",
    valid_rows,
)

cur.execute("CREATE INDEX idx_products_code_norm ON products(code_norm)")
cur.execute("CREATE INDEX idx_products_parte_norm ON products(parte_norm)")

cur.execute("""
CREATE VIRTUAL TABLE products_fts USING fts5(
    num_parte,
    parte,
    ces,
    content='products',
    content_rowid='id',
    tokenize='unicode61 remove_diacritics 2'
)
""")
cur.execute("INSERT INTO products_fts(products_fts) VALUES('rebuild')")
conn.commit()
cur.execute("VACUUM")
conn.commit()

conn.close()
if args.context:
    context = args.context.read_text(encoding="utf-8")
    (args.output.parent / "contexto_institucional.txt").write_text(
        context, encoding="utf-8"
    )
os.replace(OUT_DB, args.output)
work.cleanup()
print(f"Base: {args.output}, {len(valid_rows)} registros, {time.time() - t0:.2f} s")
