"""เทียบตัวบล็อกโฆษณาของแอพ (AdFilter.kt) กับ adblock-rust ที่ใช้บนคอม ด้วยรายการกรองจริงและ URL ที่สร้างจากกฎในรายการ
ใช้: python android/tests/ads.py  (ต้องเคยเปิดโปรแกรมบนคอมให้โหลดรายการกรองก่อน)"""
import collections, os, random, re, subprocess, sys, tempfile
from pathlib import Path
import adblock
ROOT = Path(__file__).resolve().parents[2]; lists = sorted((Path.home() / ".manga-translator/filters").glob("*.txt")); D = Path(tempfile.mkdtemp())
fs = adblock.FilterSet(); [fs.add_filter_list(p.read_text("utf-8")) for p in lists]; pc = adblock.Engine(fs)
R = random.Random(7); KINDS = ["script", "image", "stylesheet", "xmlhttprequest", "sub_frame", "font", "media"]
rules = [l for p in lists for l in p.read_text("utf-8").splitlines() if l and l[0] not in "![" and not re.search(r"#[@?$%^]*#", l)]
ask = []
for l in R.sample(rules, 25000) + [l for l in rules if l.startswith("@@")] * 3:
    body, _, opt = l.removeprefix("@@").rpartition("$") if re.search(r"\$[~\w=,.|-]+$", l) else (l.removeprefix("@@"), "", "")
    if re.fullmatch(r"/.*/", body): continue
    u = body.strip("|").replace("^", R.choice("/?")).replace("*", R.choice(["", "x", "/a/b"]))
    if body.startswith("||"): u = "https://" + R.choice(["", "", "cdn.", "xx"]) + u
    elif not u.startswith("http"): u = "https://" + R.choice(["images.example.com", "t.co.jp", "static.manga-site.net"]) + R.choice(["/", "/p", "/img/"]) + u + R.choice(["", "x", "/1.png", "?a=1"])
    u = re.sub(r"\s", "", u)
    if not re.match(r"https?://[\w.-]+\.\w+([/?:]|$)", u): continue
    d = re.search(r"domain=([^,]+)", opt); ds = [x for x in d[1].split("|") if x[0] != "~" and "*" not in x and "/" not in x] if d else []
    page = "https://" + R.choice(ds + ["www.mangadex.org", "reader.co.th", re.match(r"https?://([^/?:]+)", u)[1]]) + "/ch/1"
    ask.append((R.choice([k for k in KINDS if k in opt] or KINDS), u, page))
for u in ("https://uploads.mangadex.org/data/x/1.png", "https://api.mangadex.org/manga?limit=1", "https://code.jquery.com/jquery.min.js", "https://fonts.gstatic.com/s/a.woff2"):
    ask += [(k, u, "https://mangadex.org/") for k in KINDS]
hides = [l for p in lists for l in p.read_text("utf-8").splitlines() if "##" in l or "#@#" in l]
cls = [m for l in hides for m in re.findall(r"^##\.([\w-]+)$", l)]; ids = [m for l in hides for m in re.findall(r"^###([\w-]+)$", l)]
sites = [s for l in hides for s in re.split("##|#@#", l)[0].split(",") if s and "~" not in s and "*" not in s]
n = len(ask)
for s in R.sample(sites, 1500) + ["mangadex.org", "example.com"]:
    ask.append(("hide", f"https://{s}/", "", "")); ask.append(("hide", f"https://{s}/", " ".join(R.sample(cls, 20) + ["reader"]), " ".join(R.sample(ids, 20))))
(D / "ask.tsv").write_text("\n".join("\t".join(a) for a in ask), "utf-8"); (D / "lists.txt").write_text("\n".join(map(str, lists)), "utf-8")
r = subprocess.run(["sh", str(ROOT / "android/build.sh"), "testDebugUnitTest", "--rerun", "-q"], env={**os.environ, "ADS_DIR": str(D)}, capture_output=True, text=True, encoding="utf-8", errors="replace")
if not (D / "answer.txt").exists(): sys.exit((r.stdout + r.stderr)[-3000:])
got = (D / "answer.txt").read_text("utf-8").split("\n"); print((D / "time.txt").read_text())
bad = collections.Counter(); shown = collections.Counter()
for a, g in zip(ask[:n], got):
    w = pc.check_network_urls(a[1], a[2], a[0]); w = w.matched
    k = "missed" if w and g == "0" else "extra" if g == "1" and not w else "same"; bad[k] += 1; bad["blocked"] += w
    if k != "same" and shown[k] < 12: shown[k] += 1; print("  ", k, *a)
print("network", dict(bad)); worst = (bad["missed"] + bad["extra"]) / n
H = collections.Counter()
# ข้อที่แอพถูกกว่า: adblock-rust ข้ามกฎยกเว้นที่ไม่มี URL และรุ่นนี้ยังไม่รับ :has()
SHOWN = {s for l in rules if l.startswith("@@$generichide,domain=") for s in l.split("=")[1].split("|")}
for a, g in zip(ask[n:], got[n:]):
    if re.match(r"https://([^/]+)", a[1])[1] in SHOWN: continue
    c, i = a[2].split(), a[3].split(); e = pc.url_cosmetic_resources(a[1])
    w = set(e.hide_selectors) if not c and not i else set()
    if not e.generichide: w |= set(pc.hidden_class_id_selectors(c, i, e.exceptions))
    g = {x for x in g.split("\1") if x and ":has(" not in x}; w = {x for x in w if ":has(" not in x}; H["same"] += w == g; H["missing"] += len(w - g); H["extra"] += len(g - w); H["selectors"] += len(w)
    if w != g and shown["hide"] < 8: shown["hide"] += 1; print("   hide", a[1], "missing", list(w - g)[:3], "extra", list(g - w)[:3])
print("hide", dict(H), "of", len(ask) - n)
ok = worst < .01 and H["missing"] + H["extra"] < .01 * H["selectors"]; print("RESULT", "ok" if ok else "FAILED"); sys.exit(not ok)
