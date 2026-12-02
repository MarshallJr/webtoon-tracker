package com.lois.webtoontracker.reading;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Règles de lecture publiées avec l'appli (assets/reading-policy.json) et relues depuis le dépôt : les
 * groupes MangaDex validés pour la lecture intégrée et la liste des retraits. Modifier ce fichier sur la
 * branche main suffit pour retirer un contenu, sans nouvelle version de l'appli.
 */
public final class ReadingRules {

    /** Un groupe d'éditeur validé à la main. */
    public static final class Allowed {
        public final String id, name, why;

        Allowed(String id, String name, String why) {
            this.id = id;
            this.name = name;
            this.why = why;
        }
    }

    /** Un retrait : la source, puis ce qui est retiré (série, chapitre, groupe…). */
    public static final class Takedown {
        public final String provider, reason, date;
        public final Map<String, String> match;   // clé → valeur ; vide + all : toute la source
        public final boolean all;

        Takedown(String provider, Map<String, String> match, boolean all, String reason, String date) {
            this.provider = provider;
            this.match = Collections.unmodifiableMap(match);
            this.all = all;
            this.reason = reason;
            this.date = date;
        }

        boolean matches(ChapterRef c) {
            if (!provider.equals(c.providerId)) return false;
            if (match.isEmpty()) return all;
            for (Map.Entry<String, String> e : match.entrySet()) {
                if (!e.getValue().equals(field(c, e.getKey()))) return false;
            }
            return true;
        }

        private static String field(ChapterRef c, String key) {
            switch (key) {
                case "series":
                    return c.seriesId;
                case "chapter":
                    return c.id;
                default:
                    return c.extra.get(key);   // « group », « uploader »…
            }
        }
    }

    public final int revision;
    public final String updated, contact;
    public final List<Allowed> mangadexGroups;
    public final List<Takedown> takedowns;
    private final Map<String, Allowed> allowedById = new HashMap<>();

    private ReadingRules(int revision, String updated, String contact, List<Allowed> groups, List<Takedown> takedowns) {
        this.revision = revision;
        this.updated = updated;
        this.contact = contact;
        this.mangadexGroups = Collections.unmodifiableList(groups);
        this.takedowns = Collections.unmodifiableList(takedowns);
        for (Allowed a : groups) allowedById.put(a.id, a);
    }

    /** Rien d'autorisé, rien de retiré : ce qui sert si le fichier manque. */
    public static ReadingRules empty() {
        return new ReadingRules(0, null, null, new ArrayList<>(), new ArrayList<>());
    }

    /** Lit le fichier ; null s'il est illisible (on garde alors les règles précédentes). */
    public static ReadingRules parse(String json) {
        if (json == null) return null;
        try {
            JSONObject o = new JSONObject(json);
            List<Allowed> groups = new ArrayList<>();
            JSONObject md = o.optJSONObject("mangadex");
            JSONArray ag = md != null ? md.optJSONArray("allowedGroups") : null;
            if (ag != null) {
                for (int i = 0; i < ag.length(); i++) {
                    JSONObject g = ag.optJSONObject(i);
                    String id = g != null ? g.optString("id", "") : "";
                    if (id.isEmpty()) continue;
                    groups.add(new Allowed(id, g.optString("name", id), g.optString("why", "")));
                }
            }
            List<Takedown> tds = new ArrayList<>();
            JSONArray td = o.optJSONArray("takedowns");
            if (td != null) {
                for (int i = 0; i < td.length(); i++) {
                    JSONObject t = td.optJSONObject(i);
                    if (t == null || t.optString("provider", "").isEmpty()) continue;
                    Map<String, String> match = new LinkedHashMap<>();
                    for (Iterator<String> it = t.keys(); it.hasNext(); ) {
                        String k = it.next();
                        if (k.equals("provider") || k.equals("reason") || k.equals("date") || k.equals("all")) continue;
                        String v = t.optString(k, "");
                        if (!v.isEmpty()) match.put(k, v);
                    }
                    tds.add(new Takedown(t.getString("provider"), match, t.optBoolean("all", false),
                            t.optString("reason", ""), t.optString("date", "")));
                }
            }
            return new ReadingRules(o.optInt("revision", 0), o.optString("updated", null),
                    o.optString("contact", null), groups, tds);
        } catch (Exception e) {
            return null;
        }
    }

    /** Le plus récent des deux (révision la plus haute ; à égalité, le premier). */
    public static ReadingRules newest(ReadingRules a, ReadingRules b) {
        if (a == null) return b != null ? b : empty();
        if (b == null) return a;
        return b.revision > a.revision ? b : a;
    }

    public Allowed allowedGroup(String id) {
        return id == null ? null : allowedById.get(id);
    }

    /** Le retrait qui vise ce chapitre, null s'il n'y en a pas. */
    public Takedown takedownFor(ChapterRef c) {
        for (Takedown t : takedowns) if (t.matches(c)) return t;
        return null;
    }
}
