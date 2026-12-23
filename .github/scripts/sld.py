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
        nums = sorted(set(collect(p, {p.get("name")})), key=lambda x: (len(x), x))
        if not nums:
            continue
        drops.append({"n": p.get("name"), "d": p.get("releaseDate") or "", "c": nums, "s": code.lower(),
                      "t": p.get("category") or ""})

# Quitar packs que son la suma de otros (bundles, «Superdrop» con todo): se quedan los que no contienen a otro entero
drops.sort(key=lambda d: (d["d"], d["n"]), reverse=True)
print(f"Drops con cartas: {len(drops)}")
for d in drops[:15]:
    print(f"  {d['d']} {d['n']} ({len(d['c'])} cartas) [{d['t']}]")

with gzip.open("sld_drops.json.gz", "wt", encoding="utf-8") as f:
    json.dump({"updated": int(time.time()), "drops": drops}, f, ensure_ascii=False, separators=(",", ":"))
