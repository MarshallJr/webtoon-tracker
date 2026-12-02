#!/usr/bin/env python3
"""Mesure ponctuelle : combien de chapitres MangaDex viennent de groupes marqués « official ».
Respecte api.mangadex.org/docs/2-limitations : vrai User-Agent, ≤ 3 requêtes/s, recul sur 429."""
import collections, json, sys, time, urllib.error, urllib.parse, urllib.request

API = "https://api.mangadex.org"
UA = "WebtoonTracker-measure/1.0 (+https://github.com/MarshallJr/webtoon-tracker; mesure ponctuelle)"
RATINGS = ["safe", "suggestive", "erotica", "pornographic"]
log = []
_last = [0.0]
calls = [0]


def get(path, params):
    q = urllib.parse.urlencode(params, doseq=True)
    url = f"{API}{path}?{q}" if q else f"{API}{path}"
    for attempt in range(6):
        wait = 0.34 - (time.time() - _last[0])
        if wait > 0:
            time.sleep(wait)
        _last[0] = time.time()
        calls[0] += 1
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=40) as r:
                return json.load(r)
        except urllib.error.HTTPError as e:
            if e.code == 429 or e.code >= 500:
                time.sleep(4 * (attempt + 1))
                continue
            return {"result": "error", "status": e.code, "body": e.read()[:400].decode("utf-8", "replace")}
        except Exception as e:  # réseau
            time.sleep(3)
            last = str(e)
    return {"result": "error", "status": "failed"}


def chap_params(ext, empty, extra=None, unavailable=True):
    p = {"limit": 1, "contentRating[]": RATINGS,
         "includeExternalUrl": ext, "includeEmptyPages": empty, "includeFuturePublishAt": empty}
    if unavailable:
        p["includeUnavailable"] = empty
    if extra:
        p.update(extra)
    return p


UNAV = [True]


def chap_total(ext, empty, extra=None):
    r = get("/chapter", chap_params(ext, empty, extra, UNAV[0]))
    if r.get("result") == "error" and UNAV[0]:
        log.append(f"includeUnavailable refusé : {r.get('status')} {r.get('body','')[:120]}")
        UNAV[0] = False
        r = get("/chapter", chap_params(ext, empty, extra, False))
    if r.get("result") == "error":
        log.append(f"erreur chapitres {extra}: {r}")
        return None
    return r.get("total")


out = {"date": time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime())}

# 1. Totaux globaux
A = chap_total(1, 1)          # tout (liens externes + vides)
B = chap_total(0, 1)          # sans liens externes
C = chap_total(0, 0)          # hébergés, avec pages, lisibles maintenant
out["chapters"] = {"all": A, "no_external": B, "hosted_readable": C,
                   "external_links": (A - B) if A is not None and B is not None else None}

# 2. Tous les groupes (tri asc puis desc : l'API plafonne offset+limit à 10 000)
groups = {}
first = get("/group", {"limit": 100, "offset": 0, "order[createdAt]": "asc"})
gtotal = first.get("total", 0)
out["groups_total"] = gtotal


def take(r):
    for g in r.get("data", []):
        groups[g["id"]] = g


take(first)
for order in ("asc", "desc"):
    off = 0 if order == "desc" else 100
    while off + 100 <= 10000 and len(groups) < gtotal:
        r = get("/group", {"limit": 100, "offset": off, "order[createdAt]": order})
        if r.get("result") == "error":
            log.append(f"groupes {order} {off}: {r.get('status')}")
            break
        before = len(groups)
        take(r)
        if not r.get("data"):
            break
        if order == "desc" and len(groups) == before:
            break  # recouvrement complet
        off += 100
out["groups_seen"] = len(groups)

flags = collections.Counter()
official = []
for g in groups.values():
    a = g["attributes"]
    for k in ("official", "verified", "exLicensed", "inactive", "locked"):
        if a.get(k):
            flags[k] += 1
    if a.get("official") and a.get("verified"):
        flags["official+verified"] += 1
    if a.get("official"):
        official.append(g)
out["group_flags"] = dict(flags)

# 3. Détail par groupe officiel
detail = []
langs_all = collections.Counter()
for g in sorted(official, key=lambda g: g["attributes"]["name"].lower())[:300]:
    a = g["attributes"]
    gid = g["id"]
    tot = chap_total(1, 1, {"groups[]": gid})
    host = chap_total(0, 0, {"groups[]": gid})
    m = get("/manga", {"limit": 1, "group": gid, "contentRating[]": RATINGS})
    sample = get("/chapter", {"limit": 100, "groups[]": gid, "contentRating[]": RATINGS,
                               "includeExternalUrl": 0, "includeEmptyPages": 0,
                               "includes[]": ["manga"], "order[readableAt]": "desc"})
    langs = collections.Counter()
    titles = collections.OrderedDict()
    links = collections.Counter()
    for ch in sample.get("data", []) if isinstance(sample, dict) else []:
        langs[ch["attributes"].get("translatedLanguage")] += 1
        for rel in ch.get("relationships", []):
            if rel.get("type") == "manga" and rel.get("attributes"):
                ma = rel["attributes"]
                t = ma.get("title", {})
                name = t.get("en") or next(iter(t.values()), "?")
                if rel["id"] not in titles:
                    titles[rel["id"]] = {"title": name, "orig": ma.get("originalLanguage"),
                                         "links": sorted((ma.get("links") or {}).keys())}
                    for k in (ma.get("links") or {}).keys():
                        links[k] += 1
    langs_all.update(langs)
    detail.append({"id": gid, "name": a.get("name"), "verified": a.get("verified"),
                   "exLicensed": a.get("exLicensed"), "inactive": a.get("inactive"),
                   "website": a.get("website"), "focused": a.get("focusedLanguages"),
                   "description": (a.get("description") or "")[:160],
                   "chapters_all": tot, "chapters_hosted": host, "manga": m.get("total"),
                   "sample_langs": dict(langs), "sample_titles": list(titles.values())[:8],
                   "sample_manga_links": dict(links)})
out["official_groups"] = detail
out["official_sum"] = {
    "groups": len(official),
    "chapters_all": sum(d["chapters_all"] or 0 for d in detail),
    "chapters_hosted": sum(d["chapters_hosted"] or 0 for d in detail),
    "groups_with_hosted": sum(1 for d in detail if (d["chapters_hosted"] or 0) > 0),
    "sample_langs": dict(langs_all.most_common(15)),
}

# 4. Étiquettes de format (auto-publication ?)
tags = get("/manga/tag", {})
fmt = []
for t in tags.get("data", []):
    a = t["attributes"]
    name = a["name"].get("en")
    if a.get("group") == "format":
        n = get("/manga", {"limit": 1, "includedTags[]": t["id"], "contentRating[]": RATINGS}).get("total")
        fmt.append({"tag": name, "manga": n})
out["format_tags"] = fmt
out["manga_total"] = get("/manga", {"limit": 1, "contentRating[]": RATINGS}).get("total")
out["calls"] = calls[0]
out["log"] = log

json.dump(out, open("mangadex-official.json", "w"), ensure_ascii=False, indent=1)

# Résumé lisible
L = []
c = out["chapters"]
L.append(f"# Mesure MangaDex — {out['date']}")
L.append(f"Chapitres : tous={c['all']}  liens externes={c['external_links']}  hébergés lisibles={c['hosted_readable']}")
L.append(f"Groupes : total={gtotal} vus={len(groups)} drapeaux={dict(flags)}")
s = out["official_sum"]
L.append(f"Groupes official : {s['groups']}, chapitres={s['chapters_all']}, hébergés lisibles={s['chapters_hosted']}, "
         f"groupes avec chapitres hébergés={s['groups_with_hosted']}, langues (échantillon)={s['sample_langs']}")
for d in sorted(detail, key=lambda d: -(d["chapters_hosted"] or 0)):
    L.append(f"- {d['name']} | v={d['verified']} ex={d['exLicensed']} inact={d['inactive']} | chap={d['chapters_all']} "
             f"héb={d['chapters_hosted']} manga={d['manga']} | {d['sample_langs']} | {d['website'] or ''} | "
             + "; ".join(f"{t['title']} [{t['orig']}]" for t in d['sample_titles'][:4]))
L.append("Formats : " + ", ".join(f"{f['tag']}={f['manga']}" for f in fmt))
L.append(f"Manga total : {out['manga_total']}  appels={calls[0]}")
L.extend("LOG " + x for x in log)
open("mangadex-official.md", "w").write("\n".join(L) + "\n")
print("\n".join(L))
