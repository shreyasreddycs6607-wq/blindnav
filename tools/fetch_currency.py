"""Balanced subset of CaptainNemo18/IndianCurrencyDataset (CC BY 4.0). One file per source photo first, so train/test can split by source."""
import re, io, json, random, sys, urllib.request, collections, concurrent.futures as cf, pathlib
from PIL import Image
R="CaptainNemo18/IndianCurrencyDataset"; out=pathlib.Path("currency_data"); random.seed(1)
def tree(d):
    url=f"https://huggingface.co/api/datasets/{R}/tree/main/{d}"; r=[]
    while url:
        q=urllib.request.urlopen(url,timeout=60); r+=json.load(q)
        m=re.search(r'<([^>]+)>; rel="next"',q.headers.get("Link","")); url=m and m[1]
    return [x["path"] for x in r if x["path"].lower().endswith((".jpg",".jpeg",".png"))]
def pick(c):
    g=collections.defaultdict(list)
    for p in tree(f"Rs.{c}"):
        m=re.search(r"original_(.+?)\.(?:jpg|jpeg|png)",p,re.I); g[m[1] if m else p].append(p)
    ks=sorted(g); random.shuffle(ks); chosen=[]; i=0
    while len(chosen)<650 and any(len(g[k])>i for k in ks):
        chosen+=[(c,k,g[k][i],i) for k in ks if len(g[k])>i]; i+=1
    print(c,"sources",len(ks),"files",sum(map(len,g.values())),flush=True); return chosen[:650]
def get(t):
    c,k,p,i=t; f=out/str(c)/f"{re.sub(r'[^0-9A-Za-z]','_',k)}__{i}.jpg"
    if f.exists(): return 1
    for _ in range(4):
        try:
            b=urllib.request.urlopen(f"https://huggingface.co/datasets/{R}/resolve/main/{urllib.request.quote(p)}",timeout=60).read()
            im=Image.open(io.BytesIO(b)).convert("RGB"); im.thumbnail((384,384)); f.parent.mkdir(parents=True,exist_ok=True); im.save(f,quality=90); return 1
        except Exception as e: err=e
    print("fail",p,err,flush=True); return 0
cls=[10,20,50,100,200,500,2000]
with cf.ThreadPoolExecutor(7) as ex: jobs=[t for l in ex.map(pick,cls) for t in l]
random.shuffle(jobs)
with cf.ThreadPoolExecutor(24) as ex: print("ok",sum(ex.map(get,jobs)),"of",len(jobs))
