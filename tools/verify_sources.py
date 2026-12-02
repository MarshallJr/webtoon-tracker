#!/usr/bin/env python3
"""Vérifie, sur les vraies API, les adresses exactes utilisées par l'appli (une requête par seconde)."""
import json, time, urllib.request, urllib.error
UA = "WebtoonTracker-verify/1.0 (+https://github.com/MarshallJr/webtoon-tracker; vérification ponctuelle)"
out = []
def get(url, head=False):
    time.sleep(1)
    req = urllib.request.Request(url, headers={"User-Agent": UA}, method="HEAD" if head else "GET")
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, (b"" if head else r.read())
    except urllib.error.HTTPError as e:
        return e.code, e.read()[:300]
def log(*a):
    s = " ".join(str(x) for x in a); print(s); out.append(s)

# Pepper&Carrot
code, body = get("https://www.peppercarrot.com/0_sources/episodes.json")
eps = json.loads(body) if code == 200 else []
log("P&C index", code, "épisodes", len(eps), "premier", eps[0] if eps else None)
log("P&C dernier", eps[-1]["name"] if eps else None, "fr partout ?", sum("fr" in e["translated_languages"] for e in eps), "/", len(eps))
if eps:
    e = eps[0]; num = e["name"][2:4]
    for p in (0, e["total_pages"]):
        u = f"https://www.peppercarrot.com/0_sources/{e['name']}/low-res/fr_Pepper-and-Carrot_by-David-Revoy_E{num}P{p:02d}.jpg"
        c, _ = get(u, head=True); log("P&C page", p, c, u)
    c, _ = get(f"https://www.peppercarrot.com/0_sources/{e['name']}/low-res/fr_Pepper-and-Carrot_by-David-Revoy_E{num}.jpg", head=True)
    log("P&C couverture", c)
    c, _ = get(f"https://www.peppercarrot.com/fr/webcomic/{e['name']}__sources.html", head=True); log("P&C crédits", c)
    big = [x for x in eps if int(x["name"].split("_")[0][2:]) >= 10][:1]
    for x in big:
        n = x["name"].split("_")[0][2:]
        c, _ = get(f"https://www.peppercarrot.com/0_sources/{x['name']}/low-res/fr_Pepper-and-Carrot_by-David-Revoy_E{n}P01.jpg", head=True)
        log("P&C ép.", x["name"], "P01", c)

# MangaDex : mêmes chaînes que MangaDexProvider
R = "&contentRating%5B%5D=safe&contentRating%5B%5D=suggestive"
INC = "&includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist"
for gid, name in (("b4cda6fa-04a2-41be-86f9-0dc5b27dff80", "Merryweather"), ("aaa43e46-9058-4011-a80f-177810c4dd6a", "BRON"),
                  ("703243e9-30fb-477e-a294-c94c3c527482", "mihoyo")):
    c, body = get("https://api.mangadex.org/manga?group=" + gid + "&limit=100" + INC + R + "&order%5BlatestUploadedChapter%5D=desc")
    d = json.loads(body) if c == 200 else {}
    log("MD séries", name, c, "total", d.get("total"), "reçues", len(d.get("data", [])), "" if c == 200 else body[:200])
    if not d.get("data"): continue
    mid = d["data"][0]["id"]; title = d["data"][0]["attributes"]["title"]
    feed = ("https://api.mangadex.org/manga/" + mid + "/feed?limit=500&offset=0&translatedLanguage%5B%5D=fr&translatedLanguage%5B%5D=en"
            "&order%5Bvolume%5D=asc&order%5Bchapter%5D=asc&includes%5B%5D=scanlation_group" + R
            + "&contentRating%5B%5D=erotica&includeFuturePublishAt=0&includeUnavailable=0")
    c, body = get(feed)
    f = json.loads(body) if c == 200 else {}
    data = f.get("data", [])
    ok = 0; ext = 0; other = 0
    for ch in data:
        a = ch["attributes"]; gs = [r for r in ch["relationships"] if r["type"] == "scanlation_group"]
        if a.get("externalUrl"): ext += 1
        elif a.get("pages", 0) > 0 and gs and all(g.get("attributes", {}).get("official") and not g["attributes"].get("exLicensed") and g["id"] == gid for g in gs): ok += 1
        else: other += 1
    log("MD flux", name, title, c, "total", f.get("total"), "lisibles", ok, "externes", ext, "autres", other, "" if c == 200 else body[:300])
    if data:
        log("MD exemple", json.dumps({k: data[0]["attributes"].get(k) for k in ("chapter", "title", "translatedLanguage", "pages", "externalUrl", "publishAt", "isUnavailable")}))
        rd = next((ch for ch in data if ch["attributes"].get("pages", 0) > 0 and not ch["attributes"].get("externalUrl")), None)
        if rd:
            c, body = get("https://api.mangadex.org/at-home/server/" + rd["id"])
            h = json.loads(body) if c == 200 else {}
            log("MD at-home", c, "baseUrl" in h, len(h.get("chapter", {}).get("data", [])), "pages", len(h.get("chapter", {}).get("dataSaver", [])), "data-saver")
open("verify.md", "w").write("\n".join(out) + "\n")
