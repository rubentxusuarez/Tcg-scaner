"""Drops de Secret Lair separados (MTGJSON) para la app.

Scryfall mete todos los Secret Lair en una sola edición (SLD). MTGJSON trae cada drop como
«sealedProduct» con su lista de cartas. Se publica sld_drops.json.gz:
  {"updated": epoch, "drops": [{"n": nombre, "d": fecha, "c": ["123", "124", ...]}]}
con los números de coleccionista de SLD de cada drop.
"""
import gzip, json, sys, time, urllib.request

UA = {"User-Agent": "TCGLens-mirror/1.0 (+github.com/rubentxusuarez/Tcg-scaner)"}


def get(url, tries=3):
    for i in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=120) as r:
                return r.read().decode("utf-8")
        except Exception as e:  # noqa: BLE001
            print(f"  fallo {url}: {e}", file=sys.stderr)
            time.sleep(5 * (i + 1))
    return None


drops = []
for code in ("SLD", "SLP", "SLC", "SLU"):
    body = get(f"https://mtgjson.com/api/v5/{code}.json")
    if not body:
        continue
    data = json.loads(body).get("data", {})
    cards = data.get("cards", []) + data.get("tokens", [])
    num = {c.get("uuid"): c.get("number") for c in cards if c.get("uuid")}
    sealed = data.get("sealedProduct", []) or []
    print(f"{code}: {len(cards)} cartas, {len(sealed)} productos")
    if sealed:
        print("  ejemplo:", json.dumps(sealed[0])[:600])
    byname = {p.get("name"): p for p in sealed}
    decks = {d.get("name"): d for d in data.get("decks", []) or []}
    if decks:
        d0 = next(iter(decks.values()))
        print(f"  {len(decks)} mazos/drops; ejemplo:", json.dumps({k: (v[:2] if isinstance(v, list) else v) for k, v in d0.items()})[:700])

    def deck_nums(name):
        d = decks.get(name)
        if not d:
            return []
        out = []
        for k, v in d.items():
            if isinstance(v, list):
                for c in v:
                    if isinstance(c, dict) and (c.get("uuid") or c.get("number")):
                        n = c.get("number") or num.get(c.get("uuid"))
                        if n and (c.get("setCode") or code).upper() == code:
                            out.append(str(n))
        return out

    def collect(p, seen):
        """Números de las cartas de un producto (entrando en los productos que contiene)."""
        out = []
        cont = p.get("contents") or {}
        for c in cont.get("card", []) or []:
            if (c.get("set") or code).upper() != code:
                continue
            n = c.get("number") or num.get(c.get("uuid"))
            if n:
                out.append(str(n))
        for dk in cont.get("deck", []) or []:
            out += deck_nums(dk.get("name"))
        for s in cont.get("sealed", []) or []:
            sub = byname.get(s.get("name"))
            if sub and sub.get("name") not in seen:
                seen.add(sub.get("name"))
                out += collect(sub, seen)
        for v in cont.get("variable", []) or []:
            for cfg in v.get("configs", []) or []:
                out += collect({"contents": cfg}, seen)
        return out

    for p in sealed:
        cont = p.get("contents") or {}
        if cont.get("sealed"):
            continue   # lotes que juntan varios drops: ya salen sus drops por separado
        nums = sorted(set(collect(p, {p.get("name")})), key=lambda x: (len(x), x))
        if not nums:
            continue
        drops.append({"n": p.get("name"), "d": p.get("releaseDate") or "", "c": nums, "s": code.lower(),
                      "t": p.get("category") or ""})

# La versión «Foil» de un drop tiene las mismas cartas: se junta con la normal
import re
seen = {}
merged = []
for d in drops:
    base = re.sub(r"\s+(Foil|Non-?Foil|Rainbow Foil|Galaxy Foil|Etched Foil)$", "", d["n"], flags=re.I)
    key = (base, d["s"])
    if key in seen:
        seen[key]["c"] = sorted(set(seen[key]["c"]) | set(d["c"]), key=lambda x: (len(x), x))
        continue
    d["n"] = base
    seen[key] = d
    merged.append(d)
drops = merged
drops.sort(key=lambda d: (d["d"], d["n"]), reverse=True)
print(f"Drops con cartas: {len(drops)}")
for d in drops[:15]:
    print(f"  {d['d']} {d['n']} ({len(d['c'])} cartas) [{d['t']}]")

with gzip.open("sld_drops.json.gz", "wt", encoding="utf-8") as f:
    json.dump({"updated": int(time.time()), "drops": drops}, f, ensure_ascii=False, separators=(",", ":"))
