package com.lois.webtoontracker;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Répare les séries enregistrées sous un titre incohérent :
 *  - un identifiant de site (« 2879576 ») ou un libellé d'interface lu à l'écran (« Previous chapter »,
 *    « Activer/désactiver les boucliers Brave ») : le vrai nom se relit dans les adresses des chapitres
 *    lus, sinon (en tâche de fond, avec réseau) dans le titre de la page du chapitre ;
 *  - la romanisation AniList (« Yeokdaegeum Cheonjae Ranker-ui Gwihwan ») : remplacée par le nom anglais
 *    de la même fiche (titre officiel ou synonyme), sinon par un nom anglais ou français déjà connu.
 * Le nom incohérent reste un alias pour les romanisations (la lecture sous ce nom tombe au bon endroit),
 * jamais pour un libellé d'interface.
 */
public final class Repair {

    private Repair() {}

    private static final long PAGE_RETRY_MS = 7L * 24 * 3600 * 1000;

    static boolean looksBroken(String title) {
        String letters = title.replaceAll("[^\\p{L}]", "");
        return letters.length() < 3 || title.matches(".*\\d{5,}.*") && letters.length() < 6
                || TitleSanity.isJunk(title);
    }

    /** Hors-ligne (au lancement de l'appli). @return nombre de séries corrigées */
    public static int run(Context ctx) {
        return run(ctx, false);
    }

    /** @param online peut aussi lire le titre des pages de chapitres (tâche de fond) */
    public static synchronized int run(Context ctx, boolean online) {
        DbHelper db = DbHelper.get(ctx);
        int fixed = 0;
        for (DbHelper.Series s : db.getSeries()) {
            DbHelper.Meta m = db.getMeta(s.title);
            String target;
            boolean junk = looksBroken(s.title);
            if (junk) {
                target = fromUrls(db, s.title, m);
                if (target == null) target = fromNeighbours(db, s.title);
                if (target == null && online) target = fromPages(ctx, db, s.title, m);
            } else {
                target = betterName(ctx, s.title, m);
            }
            if (target == null || target.equalsIgnoreCase(s.title) || looksBroken(target)) continue;
            rename(ctx, s.title, db.resolveTitle(target), junk);
            fixed++;
        }
        if (fixed > 0) {
            NoteWriter.write(ctx);
            WidgetProvider.updateAll(ctx);
            CoverWorker.enqueueIfNeeded(ctx);   // fiche, image et alertes du bon titre
        }
        return fixed;
    }

    /**
     * Renomme une série (fusionne si le nom existe déjà). Pour un titre incohérent, la fiche, la note
     * publique et l'image automatique trouvées sous ce faux nom sont oubliées : elles seront recherchées
     * sous le bon titre.
     */
    static void rename(Context ctx, String from, String to, boolean junk) {
        DbHelper db = DbHelper.get(ctx);
        if (junk) {
            db.setDetails(from, null);
            db.setScore(from, 0);
            if (Covers.isUserPick(ctx, from)) Covers.merge(ctx, from, to);
            else Covers.delete(ctx, from);
        } else {
            Covers.merge(ctx, from, to);
        }
        Progress.move(ctx, from, to);
        db.renameSeries(from, to);
        if (junk) db.removeAlias(from);
    }

    // ------------------------------------------------------------------ Titre incohérent → vrai nom

    /** Le nom de la série dans l'adresse d'un des chapitres lus (la plus récente d'abord). */
    private static String fromUrls(DbHelper db, String title, DbHelper.Meta m) {
        List<String> urls = new ArrayList<>();
        if (m != null && m.lastUrl != null) urls.add(m.lastUrl);
        urls.addAll(db.readUrls(title, 30));
        for (String u : urls) {
            UrlTitle.Hit h = UrlTitle.extract(u);
            if (h != null && h.title != null && !looksBroken(h.title)) return h.title;
        }
        return null;
    }

    private static final long NEIGHBOUR_MS = 8L * 3600 * 1000;
    private static final double NEIGHBOUR_CHAPTERS = 3;

    /**
     * Faux titre sans adresse exploitable (appli de lecture, page sans nom) : les chapitres lus juste
     * avant ou après, sur la même source et à quelques chapitres près, appartiennent-ils tous à une seule
     * vraie série ? Alors c'est elle (« Page 1 of 129 », chapitre 14 → Solo Leveling: Ragnarok, lue au
     * chapitre 13 sur le même site une heure plus tôt). Plusieurs séries possibles : on ne choisit pas.
     */
    static String fromNeighbours(DbHelper db, String junk) {
        List<DbHelper.Entry> mine = db.getHistory(junk);
        if (mine.isEmpty()) return null;
        long first = Long.MAX_VALUE, last = 0;
        for (DbHelper.Entry e : mine) {
            first = Math.min(first, e.readAt);
            last = Math.max(last, e.readAt);
        }
        java.util.Set<String> found = new java.util.LinkedHashSet<>();
        for (DbHelper.Series s : db.getSeries()) {
            if (s.title.equalsIgnoreCase(junk) || looksBroken(s.title)) continue;
            if (s.lastReadAt < first - NEIGHBOUR_MS) continue;                 // rien lu à ce moment-là
            for (DbHelper.Entry o : db.getHistory(s.title)) {
                if (o.readAt > last + NEIGHBOUR_MS || o.readAt < first - NEIGHBOUR_MS) continue;
                if (matchesAny(o, mine)) {
                    found.add(s.title);
                    break;
                }
            }
        }
        return found.size() == 1 ? found.iterator().next() : null;
    }

    private static boolean matchesAny(DbHelper.Entry o, List<DbHelper.Entry> mine) {
        if (o.source == null) return false;
        for (DbHelper.Entry e : mine) {
            if (o.source.equalsIgnoreCase(e.source) && Math.abs(o.readAt - e.readAt) <= NEIGHBOUR_MS
                    && Math.abs(o.chapter - e.chapter) <= NEIGHBOUR_CHAPTERS) return true;
        }
        return false;
    }

    private static final Pattern OG_TITLE = Pattern.compile(
            "<meta[^>]+(?:property|name)=[\"'](?:og:title|twitter:title)[\"'][^>]*content=[\"']([^\"'<>]{3,200})[\"']"
                    + "|<meta[^>]+content=[\"']([^\"'<>]{3,200})[\"'][^>]*(?:property|name)=[\"'](?:og:title|twitter:title)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE_TAG = Pattern.compile("<title[^>]*>([^<]{3,200})</title>", Pattern.CASE_INSENSITIVE);

    /** Le titre de la page d'un chapitre lu (une fois par semaine et par série au plus). */
    private static String fromPages(Context ctx, DbHelper db, String title, DbHelper.Meta m) {
        SharedPreferences p = ctx.getSharedPreferences("repairs", Context.MODE_PRIVATE);
        String key = "page_" + title.toLowerCase(java.util.Locale.ROOT);
        long now = System.currentTimeMillis();
        if (now - p.getLong(key, 0) < PAGE_RETRY_MS) return null;
        p.edit().putLong(key, now).apply();
        List<String> urls = new ArrayList<>();
        if (m != null && m.lastUrl != null) urls.add(m.lastUrl);
        for (String u : db.readUrls(title, 5)) if (!urls.contains(u)) urls.add(u);
        for (int i = 0; i < Math.min(2, urls.size()); i++) {
            String url = urls.get(i);
            try {
                String html = SiteChapters.http(url, null);
                String host = new java.net.URL(url).getHost();
                String name = pageName(html, host);
                if (name != null) return name;
            } catch (Exception ignored) {
                // site injoignable : nouvel essai la semaine prochaine
            }
        }
        return null;
    }

    /** Partie testable : nom de série d'après og:title, sinon &lt;title&gt;. */
    static String pageName(String html, String host) {
        if (html == null) return null;
        String head = html.length() > 200_000 ? html.substring(0, 200_000) : html;
        Matcher og = OG_TITLE.matcher(head);
        if (og.find()) {
            String n = TitleSanity.fromPageTitle(og.group(1) != null ? og.group(1) : og.group(2), host);
            if (n != null) return n;
        }
        Matcher t = TITLE_TAG.matcher(head);
        return t.find() ? TitleSanity.fromPageTitle(t.group(1), host) : null;
    }

    // ------------------------------------------------------------------ Romanisation → nom lisible

    /** Nom anglais (ou français) quand la série porte la romanisation AniList ; null sinon. */
    private static String betterName(Context ctx, String title, DbHelper.Meta m) {
        if (m == null || m.detailsJson == null) return null;
        try {
            JSONObject media = new JSONObject(m.detailsJson).optJSONObject("anilist");
            JSONObject t = media == null ? null : media.optJSONObject("title");
            if (t == null) return null;
            String romaji = SeriesInfo.nn(t.optString("romaji", "")), english = SeriesInfo.nn(t.optString("english", ""));
            if (!TitleSanity.isRomanization(title, romaji, english)) return null;
            List<String> syn = new ArrayList<>();
            JSONArray a = media.optJSONArray("synonyms");
            if (a != null) for (int i = 0; i < a.length(); i++) syn.add(a.optString(i, ""));
            String name = TitleSanity.englishName(english, romaji, syn);
            if (name != null) return name;
            String fr = null;
            for (String[] n : SeriesNames.named(ctx, title)) {
                if ("en".equals(n[1]) && TitleSanity.looksEnglish(n[0])) return n[0];
                if (fr == null && "fr".equals(n[1]) && !TitleSanity.isJunk(n[0])) fr = n[0];
            }
            return fr;
        } catch (Exception e) {
            return null;
        }
    }
}
