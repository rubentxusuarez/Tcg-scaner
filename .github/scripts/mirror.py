"""Copia diaria de MTGJSON (mazos Commander) y Riftcodex (Riftbound) para la app.

Desde España esos servidores (Cloudflare) se bloquean a menudo por el fútbol. La app,
si no responden, usa esta copia publicada en GitHub (versión «datos»).
Formato: JSON {url: cuerpo} con las mismas URL que pide la app, comprimido con gzip.
"""
import gzip, json, sys, time, urllib.parse, urllib.request

UA = {"User-Agent": "TCGLens-mirror/1.0 (+github.com/rubentxusuarez/Tcg-scaner)"}


def get(url, tries=3):
    for i in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
                return r.read().decode("utf-8")
        except Exception as e:  # noqa: BLE001
            print(f"  fallo {url}: {e}", file=sys.stderr)
            time.sleep(3 * (i + 1))
    return None


out = {}

# ---------------------------------------------------------------- MTGJSON: mazos Commander (versión reducida)
DL = "https://mtgjson.com/api/v5/DeckList.json"
body = get(DL)
if body:
    decks = [d for d in json.loads(body).get("data", []) if "commander" in (d.get("type") or "").lower()]
    out[DL] = json.dumps({"data": [
        {k: d.get(k) for k in ("fileName", "name", "code", "releaseDate", "type")} for d in decks
    ]})
    print(f"Mazos Commander: {len(decks)}")
    index = []   # para buscar en la app por comandante y colores
    for n, d in enumerate(decks, 1):
        url = f"https://mtgjson.com/api/v5/decks/{d['fileName']}.json"
        b = get(url)
        if not b:
            continue
        data = json.loads(b).get("data", {})
        slim = {}
        for section in ("commander", "mainBoard"):
            slim[section] = [
                {k: c.get(k) for k in ("name", "setCode", "number", "count", "isFoil")} for c in data.get(section, [])
            ]
        out[url] = json.dumps({"data": slim})
        cmd = data.get("commander", [])
        colors = sorted({c for k in cmd for c in (k.get("colorIdentity") or [])}, key="WUBRG".index)
        index.append({"f": d["fileName"], "cmd": [k.get("name") for k in cmd], "col": "".join(colors)})
        if n % 25 == 0:
            print(f"  {n}/{len(decks)} mazos")
        time.sleep(0.2)
    out["tcglens:precon-index"] = json.dumps(index)
else:
    print("MTGJSON no responde", file=sys.stderr)

# ---------------------------------------------------------------- Riftcodex: ediciones y cartas de Riftbound
SETS = "https://api.riftcodex.com/sets?size=100"
body = get(SETS)
if body:
    out[SETS] = body
    js = json.loads(body)
    sets = js.get("items", js) if isinstance(js, dict) else js
    total = 0
    for s in sets:
        code = s.get("set_id")
        if not code:
            continue
        first = f"https://api.riftcodex.com/cards?set_id={urllib.parse.quote_plus(code)}&sort=collector_number&size=100"
        for page in range(1, 7):
            url = f"{first}&page={page}"
            b = get(url)
            if not b:
                break
            out[url] = b
            pj = json.loads(b)
            items = pj.get("items", []) if isinstance(pj, dict) else pj
            total += len(items)
            pages = pj.get("pages", 0) if isinstance(pj, dict) else 0
            if len(items) < 100 or (1 <= pages <= page):
                break
            time.sleep(0.2)
    print(f"Riftbound: {len(sets)} ediciones, {total} cartas")
else:
    print("Riftcodex no responde", file=sys.stderr)

if not out:
    sys.exit("Nada que publicar")
with gzip.open("mirror.json.gz", "wt", encoding="utf-8") as f:
    json.dump({"updated": int(time.time()), "urls": out}, f)
print(f"mirror.json.gz con {len(out)} URL")
