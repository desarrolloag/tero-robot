"""Uso: python merge_tree_into_catalog.py tree.json base.db [carpeta_assets/knowledge/]"""

import sys, json, sqlite3, re, collections, os
from pathlib import Path
from tempfile import TemporaryDirectory

folder = (
    Path(sys.argv[3])
    if len(sys.argv) > 3
    else Path(__file__).resolve().parents[1] / "app/src/main/assets/knowledge"
)
folder.mkdir(parents=True, exist_ok=True)
src = sqlite3.connect(Path(sys.argv[2]).resolve().as_uri() + "?mode=ro", uri=True)
t = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
if not t.get("recs"):
    raise ValueError("Árbol vacío")
LINEA = {
    "Plataformas": "Plataformas",
    "Impresión3D": "Impresión 3D",
    "Iluminación": "Iluminación",
    "Energía": "Energía",
    "Drones": "Drones",
    "Instrumentación": "Instrumentación",
    "Robótica": "Robótica",
    "IoTIA": "EdgeAI e IoT",
    "Componentes": "Componentes",
}
cn = lambda s: re.sub(r"[^A-Z0-9]", "", s.upper())
rows = {}  # code_norm -> dict
for id_, np, p, pn_, ces in src.execute(
    "select id,num_parte,parte,parte_norm,ces from products order by id"
):
    rows[cn(np)] = dict(num=np, parte=p, ces=ces, ruta="", arbol=0)
src.close()
if not rows:
    raise ValueError("Base vacía")
by_norm = sorted(rows)  # para prefijos
import bisect

added = matched = wild_hit = wild_miss = 0
for r in t["recs"]:
    ruta = (
        LINEA[r["linea"]] + " > " + r["ruta"]
        if not r["ruta"].lower().startswith(LINEA[r["linea"]].lower()[:6])
        else r["ruta"]
    )
    p = r["parte"]
    if p.endswith("*"):
        pre = cn(p[:-1])
        if len(pre) < 3:
            wild_miss += 1
            continue
        i = bisect.bisect_left(by_norm, pre)
        hit = False
        while i < len(by_norm) and by_norm[i].startswith(pre):
            d = rows[by_norm[i]]
            if not d["arbol"]:
                d["ruta"] = ruta
                d["arbol"] = 1
            hit = True
            i += 1
        if not hit and pre not in rows:
            last = [x.strip() for x in ruta.split(">")][-2:]
            rows[pre] = dict(
                num=p[:-1],
                parte=p[:-1],
                ces=" · ".join(reversed(last)).upper() + " (FAMILIA)",
                ruta=ruta,
                arbol=1,
            )
            bisect.insort(by_norm, pre)
        wild_hit += hit
        wild_miss += not hit
        continue
    k = cn(p)
    if not k:
        continue
    if k in rows:
        d = rows[k]
        matched += 1
        if not d["arbol"]:
            d["ruta"] = ruta
            d["arbol"] = 1
    else:
        last = [x.strip() for x in ruta.split(">")][-2:]
        rows[k] = dict(
            num=p, parte=p, ces=" · ".join(reversed(last)).upper(), ruta=ruta, arbol=1
        )
        bisect.insort(by_norm, k)
        added += 1
print(
    "en DB:",
    matched,
    "nuevos:",
    added,
    "comodín con coincidencias:",
    wild_hit,
    "sin:",
    wild_miss,
    "total",
    len(rows),
)
work = TemporaryDirectory(dir=folder)
out = Path(work.name) / "catalog_prebuilt.db"
d = sqlite3.connect(out)
d.executescript("""
CREATE TABLE products (id INTEGER PRIMARY KEY AUTOINCREMENT, num_parte TEXT NOT NULL, parte TEXT NOT NULL, code_norm TEXT NOT NULL, parte_norm TEXT NOT NULL, ces TEXT NOT NULL, ruta TEXT NOT NULL DEFAULT '', en_arbol INTEGER NOT NULL DEFAULT 0);
""")
d.executemany(
    "insert into products(num_parte,parte,code_norm,parte_norm,ces,ruta,en_arbol) values(?,?,?,?,?,?,?)",
    [
        (v["num"], v["parte"], k, cn(v["parte"]), v["ces"], v["ruta"], v["arbol"])
        for k, v in rows.items()
    ],
)
d.executescript("""
CREATE INDEX idx_products_code_norm ON products(code_norm);
CREATE INDEX idx_products_parte_norm ON products(parte_norm);
CREATE VIRTUAL TABLE products_fts USING fts5(num_parte, parte, ces, ruta, content='products', content_rowid='id', tokenize='unicode61 remove_diacritics 2');
INSERT INTO products_fts(products_fts) VALUES('rebuild');
INSERT INTO products_fts(products_fts) VALUES('optimize');
""")
d.commit()
d.execute("vacuum")
d.close()
print(os.path.getsize(out) / 1e6, "MB")

# mapa de productos para el prompt
cnt = collections.Counter(r["linea"] for r in t["recs"])
lv = collections.defaultdict(lambda: collections.OrderedDict())
for r in t["recs"]:
    parts = [x.strip() for x in r["ruta"].split(">")]
    for dep in (0, 1, 2):
        if dep < len(parts):
            k = parts[dep].title() if parts[dep].isupper() else parts[dep]
            lv[r["linea"]].setdefault(k.lower(), k)
lines = []
for l in LINEA:
    names = list(lv[l].values())
    lines.append(
        f"- {LINEA[l]} ({len({r['parte'] for r in t['recs'] if r['linea']==l})} números de parte): "
        + "; ".join(names[:60])
    )
txt = "\n".join(lines)
print(len(txt))
map_file = Path(work.name) / "mapa_productos.txt"
map_file.write_text(txt, encoding="utf-8")
os.replace(out, folder / out.name)
os.replace(map_file, folder / map_file.name)
work.cleanup()
