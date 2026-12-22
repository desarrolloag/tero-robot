"""Uso: python excel_tree_to_json.py "Catálogos (Estructura Base).xlsx" tree.json"""
import sys, openpyxl, re, json, sqlite3, collections
wb=openpyxl.load_workbook(sys.argv[1],data_only=True)
def norm(v):
    if v is None: return ''
    if isinstance(v,float) and v.is_integer(): v=int(v)
    return str(v).strip()
recs=[]; nodes=[]
for ws in wb.worksheets:
    rows=list(ws.iter_rows(values_only=True))
    hi=next(i for i,r in enumerate(rows) if sum(1 for c in r if c and re.search(r'(nivel|categor)',str(c),re.I))>=3)
    h=[norm(c).lower() for c in rows[hi]]
    lv=[j for j,c in enumerate(h) if re.search(r'(nivel|categor)',c) and re.search(r'\d|er|do|ro|to|mo',c)]
    pj=next(j for j,c in enumerate(h) if 'parte' in c)
    tj=next((j for j,c in enumerate(h) if c=='tag'),None)
    dj=next((j for j,c in enumerate(h) if 'descrip' in c),None)
    cur=['']*len(lv)
    for r in rows[hi+1:]:
        vals=[norm(r[j]) if j<len(r) else '' for j in lv]
        for k,v in enumerate(vals):
            if v:
                cur[k]=v
                for z in range(k+1,len(cur)): cur[z]=''
                break
        # niveles más profundos en la misma fila
        first=next((k for k,v in enumerate(vals) if v),None)
        if first is not None:
            for k in range(first,len(vals)):
                if vals[k]: cur[k]=vals[k]
        path=[c for c in cur if c]
        pn=norm(r[pj]) if pj<len(r) else ''
        tag=norm(r[tj]) if tj is not None and tj<len(r) else ''
        desc=norm(r[dj]) if dj is not None and dj<len(r) else ''
        if pn and path:
            for p in re.split(r'[;\n]+',pn):
                p=p.strip()
                if p: recs.append(dict(linea=ws.title,ruta=' > '.join(path),parte=p,tag=tag,desc=desc))
        elif first is not None and path:
            nodes.append((ws.title,' > '.join(path)))
print(len(recs),len(set(r['parte'] for r in recs)),len(set(nodes)))
print(collections.Counter(r['linea'] for r in recs))
for r in recs[:3]+recs[400:403]: print(r)
json.dump(dict(recs=recs,nodes=sorted(set(nodes))),open(sys.argv[2],'w'),ensure_ascii=False)
print('Listo:',len(recs),'filas')
