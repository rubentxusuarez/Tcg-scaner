"""Reglas Completas de Magic en español (traducción de Magic Judges) -> rules_es.json.gz

Busca el PDF en español más reciente en el blog de traducciones de Magic Judges,
lo pasa a texto (pdftotext) y lo ordena en capítulos, secciones, reglas y glosario.
"""
import gzip, json, re, subprocess, sys, urllib.request

UA = {"User-Agent": "Mozilla/5.0 (TCGLens rules mirror; +github.com/rubentxusuarez/Tcg-scaner)"}
INDEX = "https://blogs.magicjudges.org/translatedrules/category/cr/?lang=es"


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=90) as r:
        return r.read()


html = get(INDEX).decode("utf-8", "replace")
pdfs = re.findall(r'https://blogs\.magicjudges\.org/translatedrules/files/[^"\'\s]+?MagicCompRules[^"\'\s]*?ES\.pdf', html)
if not pdfs:
    sys.exit("No se ha encontrado el PDF en español")
def key(u):
    m = re.search(r"(\d{8})", u)
    return m.group(1) if m else ""
pdf_url = sorted(set(pdfs), key=key)[-1]
date = key(pdf_url)
print("PDF:", pdf_url)
open("cr_es.pdf", "wb").write(get(pdf_url))
subprocess.run(["pdftotext", "-enc", "UTF-8", "cr_es.pdf", "cr_es.txt"], check=True)
lines = [l.rstrip() for l in open("cr_es.txt", encoding="utf-8").read().replace("\f", "\n").split("\n")]
lines = [l for l in lines if not re.fullmatch(r"\s*\d{1,3}\s*", l)]  # números de página

CHAP = re.compile(r"^([1-9])\.\s+(\S.*)$")
SECT = re.compile(r"^(\d{3})\.\s+(\S.*)$")
RULE = re.compile(r"^(\d{3}\.\d+[a-z]?)\.?\s+(\S.*)$")

# El cuerpo empieza en la sección 100 que va seguida de la regla 100.1 (lo anterior es el índice)
start = 0
for i, l in enumerate(lines):
    if SECT.match(l.strip()) and l.strip().startswith("100."):
        nxt = [x.strip() for x in lines[i + 1:i + 6] if x.strip()]
        if nxt and nxt[0].startswith("100.1"):
            start = i
            break
# El capítulo 1 está justo antes
for j in range(start, max(0, start - 6), -1):
    if CHAP.match(lines[j].strip()):
        start = j
        break
body_end = len(lines)
for i in range(len(lines) - 1, start, -1):
    if lines[i].strip().lower() in ("glosario", "glossary"):
        body_end = i
        break
credits = len(lines)
for i in range(body_end + 1, len(lines)):
    if lines[i].strip().lower() in ("créditos", "creditos", "credits"):
        credits = i
        break

chapters = []
cur_sec = None
cur_rule = None
for raw in lines[start:body_end]:
    l = raw.strip()
    if not l:
        continue
    m = RULE.match(l)
    if m and cur_sec is not None and m.group(1).split(".")[0] == cur_sec["num"]:
        cur_rule = {"id": m.group(1), "text": m.group(2)}
        cur_sec["rules"].append(cur_rule)
        continue
    m = SECT.match(l)
    if m and chapters and m.group(1)[0] == chapters[-1]["num"]:
        cur_sec = {"num": m.group(1), "title": m.group(2), "rules": []}
        chapters[-1]["sections"].append(cur_sec)
        cur_rule = None
        continue
    m = CHAP.match(l)
    if m and (not chapters or int(m.group(1)) == int(chapters[-1]["num"]) + 1):
        chapters.append({"num": m.group(1), "title": m.group(2), "sections": []})
        cur_sec = None
        cur_rule = None
        continue
    if cur_rule is not None:
        sep = "\n" if l.startswith(("Ejemplo", "Example")) else " "
        cur_rule["text"] += sep + l
    elif cur_sec is not None:
        cur_sec["title"] += " " + l

glossary = []
term = None
para = []
def flush():
    if term and para:
        glossary.append({"term": term, "text": " ".join(para)})
def ends_sentence(t):
    return t.rstrip().endswith((".", ".”", "”.", ".)", ":"))
def looks_like_term(t):
    t = t.strip()
    return (len(t) <= 60 and not ends_sentence(t) and not t[0].isdigit()
            and (t[0].isupper() or t[0] in "“«\"¡¿"))
for raw in lines[body_end + 1:credits]:
    l = raw.strip()
    if not l:
        continue
    if term is None:
        term = l
    elif para and ends_sentence(para[-1]) and looks_like_term(l):
        flush(); term = l; para = []
    else:
        para.append(l)
flush()

n_rules = sum(len(s["rules"]) for c in chapters for s in c["sections"])
print(f"Capítulos {len(chapters)} · secciones {sum(len(c['sections']) for c in chapters)} · reglas {n_rules} · glosario {len(glossary)}")
if len(chapters) < 8 or n_rules < 1500:
    print("\n".join(lines[start:start + 60]))
    sys.exit("La conversión no parece correcta")
out = {"date": date, "source": pdf_url, "translator": "Magic Judges", "chapters": chapters, "glossary": glossary}
with gzip.open("rules_es.json.gz", "wt", encoding="utf-8") as f:
    json.dump(out, f, ensure_ascii=False)
print("rules_es.json.gz listo")
