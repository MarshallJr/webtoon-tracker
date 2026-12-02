package com.lois.webtoontracker;

import android.content.Context;
import android.net.ConnectivityManager;

import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.ChapterProvider;
import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.LicenseMetadata;
import com.lois.webtoontracker.reading.PageRef;
import com.lois.webtoontracker.reading.ProviderException;
import com.lois.webtoontracker.reading.ReaderProvider;
import com.lois.webtoontracker.reading.ReadingRules;
import com.lois.webtoontracker.reading.SeriesRef;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * MangaDex : catalogue complet, et lecture intégrée des seuls chapitres qu'un éditeur a mis en ligne
 * lui-même. Un chapitre n'est lisible que si TOUS ses groupes sont :
 * <ol>
 *   <li>marqués « official » par MangaDex,</li>
 *   <li>non « exLicensed » (ancienne licence : aucun droit),</li>
 *   <li>validés à la main dans les règles de lecture ({@link ReadingRules#mangadexGroups}),</li>
 * </ol>
 * et si MangaDex l'héberge (pages, pas de lien externe), sans retrait. Un chapitre avec un lien externe
 * renvoie vers la plateforme officielle. Tout le reste (traductions de fans) n'est ni lu, ni lié, ni listé.
 *
 * <p>Règles de l'API respectées (api.mangadex.org/docs) : vrai User-Agent, débit de {@link MangaDex#get},
 * une adresse MangaDex@Home par chapitre (40/min au plus), signalement de chaque image chargée depuis un
 * serveur hors mangadex.org, crédits de MangaDex et du groupe sur chaque chapitre, retraits honorés, pas
 * de publicité.
 */
final class MangaDexProvider implements CatalogProvider, ChapterProvider, ReaderProvider {

    static final String ID = "mangadex";
    static final String SITE = "https://mangadex.org";
    static final String REPORT = "https://api.mangadex.network/report";
    /** Une adresse MangaDex@Home est garantie 15 min : on la renouvelle un peu avant. */
    static final long AT_HOME_MS = 14 * 60_000L;
    private static final Pattern UUID_RE =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final String RATINGS = "&contentRating%5B%5D=safe&contentRating%5B%5D=suggestive";
    private static final String UA = "WebtoonTracker/6.8 (Android; usage personnel)";
    private static final ExecutorService REPORTS = Executors.newSingleThreadExecutor();

    /** Accès réseau (remplacé dans les tests). */
    interface Http {
        String get(String url) throws Exception;
    }

    private final Context app;
    private final Http http;

    MangaDexProvider(Context app) {
        this(app, url -> MangaDex.get(url, 6000, 10000));
    }

    MangaDexProvider(Context app, Http http) {
        this.app = app;
        this.http = http;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "MangaDex";
    }

    private ReadingRules rules() {
        return app != null ? ReadingRulesStore.get(app) : ReadingRules.empty();
    }

    // ------------------------------------------------------------------ catalogue

    @Override
    public List<SeriesRef> search(String query, int offset) throws ProviderException {
        String url = MangaDex.API + "/manga?title=" + enc(query == null ? "" : query.trim()) + "&limit=" + MangaDex.PAGE
                + "&offset=" + Math.max(0, offset)
                + "&includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist" + RATINGS
                + "&order%5Brelevance%5D=desc";
        return seriesList(json(url));
    }

    @Override
    public SeriesRef series(String seriesId) throws ProviderException {
        if (seriesId == null || !UUID_RE.matcher(seriesId).matches()) return null;
        JSONObject res = json(MangaDex.API + "/manga/" + seriesId
                + "?includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist");
        return toSeries(MangaDex.parse(res.optJSONObject("data")), null);
    }

    /** Les séries des éditeurs validés : celles qu'on peut lire ici (une requête par éditeur). */
    List<SeriesRef> readableSeries() throws ProviderException {
        List<SeriesRef> out = new ArrayList<>();
        Map<String, Boolean> seen = new HashMap<>();
        for (ReadingRules.Allowed g : rules().mangadexGroups) {
            JSONObject res = json(MangaDex.API + "/manga?group=" + g.id + "&limit=100"
                    + "&includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist" + RATINGS
                    + "&order%5BlatestUploadedChapter%5D=desc");
            JSONArray data = res.optJSONArray("data");
            if (data == null) continue;
            for (int i = 0; i < data.length(); i++) {
                SeriesRef s = toSeries(MangaDex.parse(data.optJSONObject(i)), g.name);
                if (s != null && seen.put(s.id, true) == null) out.add(s);
            }
        }
        return out;
    }

    /** Note bayésienne MangaDex (sur 10) de chaque série, ramenée sur 100 ; une requête par lot de 100. */
    Map<String, Integer> scores(List<String> ids) throws ProviderException {
        Map<String, Integer> out = new HashMap<>();
        for (int from = 0; from < ids.size(); from += 100) {
            StringBuilder u = new StringBuilder(MangaDex.API).append("/statistics/manga?");
            List<String> part = ids.subList(from, Math.min(ids.size(), from + 100));
            boolean any = false;
            for (String id : part) {
                if (!UUID_RE.matcher(id).matches()) continue;
                u.append(any ? "&" : "").append("manga%5B%5D=").append(id);
                any = true;
            }
            if (!any) continue;
            JSONObject st = json(u.toString()).optJSONObject("statistics");
            if (st == null) continue;
            for (String id : part) {
                JSONObject one = st.optJSONObject(id);
                JSONObject r = one != null ? one.optJSONObject("rating") : null;
                double b = r == null || r.isNull("bayesian") ? 0 : r.optDouble("bayesian", 0);
                if (b > 0 && !Double.isNaN(b)) out.put(id, (int) Math.round(Math.min(10, b) * 10));
            }
        }
        return out;
    }

    /**
     * Chapitres lisibles ici, par série : on parcourt une fois les chapitres de chaque éditeur validé (100 par
     * requête) avec les mêmes règles que {@link #classify}, et on compte les numéros distincts.
     */
    Map<String, Integer> readableChapterCounts() throws ProviderException {
        ReadingRules r = rules();
        Map<String, java.util.Set<String>> per = new HashMap<>();
        for (ReadingRules.Allowed g : r.mangadexGroups) {
            int total = Integer.MAX_VALUE;
            for (int offset = 0; offset < total && offset + 100 <= 10_000; offset += 100) {
                JSONObject res = json(MangaDex.API + "/chapter?groups%5B%5D=" + g.id + "&limit=100&offset=" + offset
                        + "&translatedLanguage%5B%5D=fr&translatedLanguage%5B%5D=en&includes%5B%5D=scanlation_group"
                        + RATINGS + "&contentRating%5B%5D=erotica&includeExternalUrl=0&includeEmptyPages=0"
                        + "&includeFuturePublishAt=0&includeUnavailable=0&order%5BcreatedAt%5D=asc");
                total = res.optInt("total", 0);
                JSONArray data = res.optJSONArray("data");
                if (data == null || data.length() == 0) break;
                for (int i = 0; i < data.length(); i++) {
                    JSONObject ch = data.optJSONObject(i);
                    String manga = relId(ch, "manga");
                    if (manga == null) continue;
                    ChapterRef c = classify(manga, ch, r);
                    if (c == null || !c.license.readableInApp()) continue;
                    java.util.Set<String> nums = per.get(manga);
                    if (nums == null) per.put(manga, nums = new java.util.HashSet<>());
                    nums.add(c.number != null ? c.number : c.id);
                }
            }
        }
        Map<String, Integer> out = new HashMap<>();
        for (Map.Entry<String, java.util.Set<String>> e : per.entrySet()) out.put(e.getKey(), e.getValue().size());
        return out;
    }

    private static String relId(JSONObject o, String type) {
        JSONArray rel = o == null ? null : o.optJSONArray("relationships");
        if (rel == null) return null;
        for (int i = 0; i < rel.length(); i++) {
            JSONObject x = rel.optJSONObject(i);
            if (x != null && type.equals(x.optString("type"))) {
                String id = x.optString("id", "");
                return UUID_RE.matcher(id).matches() ? id : null;
            }
        }
        return null;
    }

    private List<SeriesRef> seriesList(JSONObject res) {
        List<SeriesRef> out = new ArrayList<>();
        JSONArray data = res.optJSONArray("data");
        if (data != null) for (int i = 0; i < data.length(); i++) {
            SeriesRef s = toSeries(MangaDex.parse(data.optJSONObject(i)), null);
            if (s != null) out.add(s);
        }
        return out;
    }

    /** Fiche commune ; pas de lien vers MangaDex (sa page de titre mène aux traductions de fans). */
    private static SeriesRef toSeries(Discover.Media m, String publisher) {
        if (m == null || m.adult) return null;
        SeriesRef s = new SeriesRef(ID, m.extId, m.title);
        s.author = m.authors.isEmpty() ? publisher : String.join(", ", m.authors);
        s.description = m.description;
        s.coverUrl = m.cover;
        s.publisher = publisher;
        return s;
    }

    // ------------------------------------------------------------------ chapitres

    @Override
    public List<ChapterRef> chapters(String seriesId, String language) throws ProviderException {
        if (seriesId == null || !UUID_RE.matcher(seriesId).matches()) return new ArrayList<>();
        String pref = language == null || language.isEmpty() ? "fr" : language;
        List<ChapterRef> all = new ArrayList<>();
        int total = Integer.MAX_VALUE;
        for (int offset = 0; offset < total && offset + 500 <= 10_000; offset += 500) {
            JSONObject res = json(MangaDex.API + "/manga/" + seriesId + "/feed?limit=500&offset=" + offset
                    + "&translatedLanguage%5B%5D=" + enc(pref) + (pref.equals("en") ? "" : "&translatedLanguage%5B%5D=en")
                    + "&order%5Bvolume%5D=asc&order%5Bchapter%5D=asc&includes%5B%5D=scanlation_group"
                    + RATINGS + "&contentRating%5B%5D=erotica&includeFuturePublishAt=0&includeUnavailable=0");
            total = res.optInt("total", 0);
            JSONArray data = res.optJSONArray("data");
            if (data == null || data.length() == 0) break;
            for (int i = 0; i < data.length(); i++) {
                ChapterRef c = classify(seriesId, data.optJSONObject(i), rules());
                if (c != null) all.add(c);
            }
        }
        return preferLanguage(all, pref);
    }

    /** Un groupe tel que MangaDex le décrit. */
    static final class Group {
        String id, name, website;
        boolean official, exLicensed;
    }

    /** Un chapitre du flux → ses droits ; null s'il n'y a rien à montrer (retiré, vide, illisible). */
    static ChapterRef classify(String seriesId, JSONObject d, ReadingRules rules) {
        if (d == null) return null;
        JSONObject a = d.optJSONObject("attributes");
        String id = d.optString("id", "");
        if (a == null || !UUID_RE.matcher(id).matches()) return null;
        if (a.optBoolean("isUnavailable", false)) return null;
        List<Group> groups = groups(d);
        String ext = str(a, "externalUrl");
        int pages = a.optInt("pages", 0);
        LicenseMetadata lic;
        if (ext != null && ext.matches("(?i)^https?://\\S+$")) {
            String platform = SourceRegistry.name(ext);
            if (platform == null || platform.isEmpty()) platform = groups.isEmpty() ? "la plateforme officielle" : groups.get(0).name;
            LicenseMetadata.Builder b = LicenseMetadata.officialPlatform(platform, ext);
            for (Group g : groups) b.credit("Publication", g.name, g.website);
            lic = b.build();
        } else if (pages > 0) {
            boolean validated = !groups.isEmpty();
            boolean official = !groups.isEmpty();
            for (Group g : groups) {
                official &= g.official && !g.exLicensed;
                validated &= g.official && !g.exLicensed && rules.allowedGroup(g.id) != null;
            }
            if (validated) {
                StringBuilder names = new StringBuilder();
                for (Group g : groups) names.append(names.length() > 0 ? ", " : "").append(g.name);
                LicenseMetadata.Builder b = LicenseMetadata.rightsHolder(names.toString()).source("MangaDex", SITE);
                for (Group g : groups) {
                    b.credit("Publication", g.name, g.website != null ? g.website : SITE + "/group/" + g.id);
                }
                b.credit("Hébergement", "MangaDex", SITE);
                lic = b.build();
            } else {
                lic = LicenseMetadata.unverified(official ? "Éditeur officiel pas encore validé pour la lecture ici"
                        : "Traduction non officielle : non proposée").build();
            }
        } else {
            return null;
        }
        ChapterRef c = new ChapterRef(ID, seriesId, id, lic);
        c.number = str(a, "chapter");
        c.title = str(a, "title");
        c.language = str(a, "translatedLanguage");
        c.pages = pages;
        c.publishedAt = time(str(a, "publishAt"));
        if (!groups.isEmpty()) {
            c.extra.put("group", groups.get(0).id);
            StringBuilder ids = new StringBuilder();
            for (Group g : groups) ids.append(ids.length() > 0 ? "," : "").append(g.id);
            c.extra.put("groups", ids.toString());
        }
        return c;
    }

    static List<Group> groups(JSONObject chapter) {
        List<Group> out = new ArrayList<>();
        JSONArray rel = chapter.optJSONArray("relationships");
        if (rel == null) return out;
        for (int i = 0; i < rel.length(); i++) {
            JSONObject r = rel.optJSONObject(i);
            if (r == null || !"scanlation_group".equals(r.optString("type"))) continue;
            JSONObject ga = r.optJSONObject("attributes");
            Group g = new Group();
            g.id = r.optString("id", "");
            g.name = ga != null ? ga.optString("name", "Groupe") : "Groupe";
            g.website = ga != null ? str(ga, "website") : null;
            g.official = ga != null && ga.optBoolean("official", false);
            g.exLicensed = ga != null && ga.optBoolean("exLicensed", false);
            out.add(g);
        }
        return out;
    }

    /**
     * Un même chapitre lisible plusieurs fois (français et anglais, ou deux éditeurs validés qui publient
     * le même titre) : on n'en garde qu'un, dans la langue préférée, sinon le premier. Les autres chapitres
     * (redirections, non vérifiés) restent tels quels : ils ne servent qu'à compter et rediriger.
     */
    static List<ChapterRef> preferLanguage(List<ChapterRef> all, String pref) {
        Map<String, ChapterRef> best = new LinkedHashMap<>();   // numéro → chapitre retenu
        for (ChapterRef c : all) {
            if (!c.license.readableInApp() || c.number == null) continue;
            ChapterRef had = best.get(c.number);
            if (had == null || (!pref.equals(had.language) && pref.equals(c.language))) best.put(c.number, c);
        }
        List<ChapterRef> out = new ArrayList<>();
        for (ChapterRef c : all) {
            if (c.license.readableInApp() && c.number != null && best.get(c.number) != c) continue;
            out.add(c);
        }
        return out;
    }

    // ------------------------------------------------------------------ lecture

    @Override
    public List<PageRef> pages(ChapterRef chapter) throws ProviderException {
        if (!chapter.license.readableInApp()) throw new ProviderException("Chapitre non lisible ici", 0, false);
        JSONObject res = json(MangaDex.API + "/at-home/server/" + chapter.id);
        String base = str(res, "baseUrl");
        JSONObject ch = res.optJSONObject("chapter");
        if (base == null || ch == null) throw new ProviderException("Réponse MangaDex@Home incomplète", 0, true);
        boolean saver = metered();
        String quality = saver ? "data-saver" : "data";
        JSONArray files = ch.optJSONArray(saver ? "dataSaver" : "data");
        String hash = str(ch, "hash");
        if (files == null || hash == null) throw new ProviderException("Réponse MangaDex@Home incomplète", 0, true);
        long expires = System.currentTimeMillis() + AT_HOME_MS;
        List<PageRef> out = new ArrayList<>();
        for (int i = 0; i < files.length(); i++) {
            out.add(new PageRef(i, base + "/" + quality + "/" + hash + "/" + files.optString(i), expires));
        }
        return out;
    }

    @Override
    public void download(PageRef page, File dest) throws ProviderException {
        long start = System.currentTimeMillis();
        long bytes = 0;
        boolean ok = false, cached = false;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(page.url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            String xc = c.getHeaderField("X-Cache");
            cached = xc != null && xc.toUpperCase(Locale.ROOT).startsWith("HIT");
            if (code != 200) throw new ProviderException("Image HTTP " + code, code, true);
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    bytes += n;
                    if (bytes > 40L * 1024 * 1024) throw new ProviderException("Image trop grande", code, false);
                }
            }
            ok = true;
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("Téléchargement impossible", e);
        } finally {
            if (c != null) c.disconnect();
            report(page.url, ok, cached, bytes, System.currentTimeMillis() - start);
        }
    }

    /** Santé du réseau MangaDex@Home : chaque image d'un serveur hors mangadex.org est signalée. */
    private static void report(String url, boolean success, boolean cached, long bytes, long ms) {
        if (url == null || url.contains("mangadex.org")) return;
        REPORTS.execute(() -> {
            HttpURLConnection c = null;
            try {
                JSONObject body = new JSONObject().put("url", url).put("success", success).put("cached", cached)
                        .put("bytes", success ? bytes : 0).put("duration", ms);
                c = (HttpURLConnection) new URL(REPORT).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("User-Agent", UA);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                c.getResponseCode();
            } catch (Exception ignored) {
                // le signalement est un service rendu, jamais bloquant
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    /** Données mobiles : images compressées (data-saver). */
    private boolean metered() {
        try {
            ConnectivityManager cm = app != null ? app.getSystemService(ConnectivityManager.class) : null;
            return cm != null && cm.isActiveNetworkMetered();
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ outils

    private JSONObject json(String url) throws ProviderException {
        try {
            return new JSONObject(http.get(url));
        } catch (MangaDex.Failure f) {
            throw new ProviderException(f.getMessage(), f.http, f.http == 0 || f.http == 429 || f.http >= 500);
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("MangaDex injoignable", e);
        }
    }

    private static String str(JSONObject o, String k) {
        if (o == null || o.isNull(k)) return null;
        String s = o.optString(k, "").trim();
        return s.isEmpty() ? null : s;
    }

    private static long time(String iso) {
        if (iso == null) return 0;
        try {
            return Instant.parse(iso.replaceFirst("\\+00:00$", "Z")).toEpochMilli();
        } catch (Exception e) {
            return 0;
        }
    }

    private static String enc(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
