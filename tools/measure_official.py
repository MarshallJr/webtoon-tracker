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


def chap_total(extra=None, ratings=RATINGS):
    p = {"limit": 1, "contentRating[]": ratings}
    if extra:
        p.update(extra)
    r = get("/chapter", p)
    if r.get("result") == "error":
        log.append(f"erreur chapitres {extra}: {r.get('status')} {r.get('body','')[:160]}")
        return None
    return r.get("total")


HOSTED = {"includeExternalUrl": 0, "includeEmptyPages": 0, "includeFuturePublishAt": 0, "includeUnavailable": 0}
APP_RATINGS = ["safe", "suggestive", "erotica"]


out = {"date": time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime())}

# 1. Totaux globaux (les filtres include* valent 0 = exclure, 1 = seulement)
out["chapters"] = {"all": chap_total(), "external_links": chap_total({"includeExternalUrl": 1}),
                   "unavailable": chap_total({"includeUnavailable": 1}),
                   "hosted_readable": chap_total(HOSTED)}

# 2. Tous les groupes (tri asc puis desc : l'API plafonne offset+limit à 10 000)
groups = {}
first = get("/group", {"limit": 100, "offset": 0, "order[createdAt]": "asc"})
gtotal = first.get("total", 0)
out["groups_total"] = gtotal


def take(r):
    for g in r.get("data", []):
        groups[g["id"]] = g


take(first)
coverage = []
for key in ("createdAt", "updatedAt", "name", "followedCount"):
    for order in ("asc", "desc"):
        off = 100 if (key, order) == ("createdAt", "asc") else 0
        stale = 0
        while off + 100 <= 10000 and len(groups) < gtotal:
            r = get("/group", {"limit": 100, "offset": off, f"order[{key}]": order})
            if r.get("result") == "error":
                log.append(f"groupes {key} {order} {off}: {r.get('status')}")
                break
            if not r.get("data"):
                break
            before = len(groups)
            take(r)
            stale = stale + 1 if len(groups) == before else 0
            if stale >= 5:
                break   # cette fenêtre ne rapporte plus rien de neuf
            off += 100
        coverage.append(f"{key}/{order}:{len(groups)}")
out["coverage_steps"] = coverage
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
    if a.get("official") or a.get("verified") or a.get("exLicensed"):
        official.append(g)
out["group_flags"] = dict(flags)

# 3. Détail par groupe officiel
detail = []
langs_all = collections.Counter()
for g in sorted(official, key=lambda g: g["attributes"]["name"].lower())[:300]:
    a = g["attributes"]
    gid = g["id"]
    ext = chap_total({"groups[]": gid, "includeExternalUrl": 1})
    host = chap_total(dict(HOSTED, **{"groups[]": gid}))
    host_app = chap_total(dict(HOSTED, **{"groups[]": gid}), APP_RATINGS)
    host_safe = chap_total(dict(HOSTED, **{"groups[]": gid}), ["safe", "suggestive"])
    m = get("/manga", {"limit": 1, "group": gid, "contentRating[]": RATINGS})
    sample = get("/chapter", dict(HOSTED, **{"limit": 100, "groups[]": gid, "contentRating[]": RATINGS,
                                             "includes[]": ["manga"], "order[readableAt]": "desc"}))
    if not sample.get("data"):
        sample = get("/chapter", {"limit": 100, "groups[]": gid, "contentRating[]": RATINGS,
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
    detail.append({"id": gid, "name": a.get("name"), "official": a.get("official"), "verified": a.get("verified"),
                   "exLicensed": a.get("exLicensed"), "inactive": a.get("inactive"),
                   "website": a.get("website"), "focused": a.get("focusedLanguages"),
                   "description": (a.get("description") or "")[:160],
                   "chapters_external": ext, "chapters_hosted": host, "hosted_app_ratings": host_app,
                   "hosted_safe": host_safe, "manga": m.get("total"),
                   "sample_langs": dict(langs), "sample_titles": list(titles.values())[:8],
                   "sample_manga_links": dict(links)})
out["official_groups"] = detail
off_only = [d for d in detail if d["official"]]
out["official_sum"] = {
    "groups": len(off_only),
    "chapters_external": sum(d["chapters_external"] or 0 for d in off_only),
    "chapters_hosted": sum(d["chapters_hosted"] or 0 for d in off_only),
    "hosted_app_ratings": sum(d["hosted_app_ratings"] or 0 for d in off_only),
    "hosted_safe": sum(d["hosted_safe"] or 0 for d in off_only),
    "groups_with_hosted": sum(1 for d in off_only if (d["chapters_hosted"] or 0) > 0),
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
L.append(f"Chapitres : tous={c['all']}  liens externes={c['external_links']}  retirés/indisponibles={c['unavailable']}  hébergés lisibles={c['hosted_readable']}")
L.append(f"Groupes : total={gtotal} vus={len(groups)} ({100*len(groups)//max(1,gtotal)} %) étapes={coverage} drapeaux={dict(flags)}")
s_ = out["official_sum"]
L.append(f"Groupes official : {s_['groups']}, chapitres externes={s_['chapters_external']}, hébergés lisibles={s_['chapters_hosted']} "
         f"(hors porno={s_['hosted_app_ratings']}, safe+suggestive={s_['hosted_safe']}), groupes avec hébergés={s_['groups_with_hosted']}")
for d in sorted(detail, key=lambda d: -(d["chapters_hosted"] or 0)):
    L.append(f"- {d['name']} | off={d['official']} v={d['verified']} ex={d['exLicensed']} inact={d['inactive']} | ext={d['chapters_external']} "
             f"héb={d['chapters_hosted']} app={d['hosted_app_ratings']} safe={d['hosted_safe']} manga={d['manga']} | {d['sample_langs']} | {d['website'] or ''} | "
             + "; ".join(f"{t['title']} [{t['orig']}] {t['links']}" for t in d['sample_titles'][:4]) + f" | desc: {d['description'][:100]!r}")
L.append("Formats : " + ", ".join(f"{f['tag']}={f['manga']}" for f in fmt))
L.append(f"Manga total : {out['manga_total']}  appels={calls[0]}")
L.extend("LOG " + x for x in log)
open("mangadex-official.md", "w").write("\n".join(L) + "\n")
print("\n".join(L))
