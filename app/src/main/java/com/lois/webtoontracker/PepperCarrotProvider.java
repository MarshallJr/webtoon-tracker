package com.lois.webtoontracker;

import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.ChapterProvider;
import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.LicenseMetadata;
import com.lois.webtoontracker.reading.PageRef;
import com.lois.webtoontracker.reading.ProviderException;
import com.lois.webtoontracker.reading.ReaderProvider;
import com.lois.webtoontracker.reading.SeriesRef;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pepper&Carrot, de David Revoy : webcomic sous licence Creative Commons Attribution 4.0, lu en entier
 * dans l'appli. Index officiel des épisodes (peppercarrot.com/0_sources/episodes.json, documenté pour les
 * applications), pages en basse définition (lecture sur téléphone, bande passante du site ménagée),
 * français d'abord, sinon anglais. Crédits sur chaque épisode, avec le lien vers ses crédits complets
 * (traducteurs, correcteurs) et la mention des modifications (pages redimensionnées et découpées).
 */
final class PepperCarrotProvider implements CatalogProvider, ChapterProvider, ReaderProvider {

    static final String ID = "peppercarrot";
    static final String SERIES = "pepper-carrot";
    static final String SOURCES = "https://www.peppercarrot.com/0_sources/";
    static final String INDEX = SOURCES + "episodes.json";
    static final String LICENSE = "CC BY 4.0";
    static final String LICENSE_URL = "https://creativecommons.org/licenses/by/4.0/deed.fr";
    private static final String UA = "WebtoonTracker/6.8 (Android; lecture de Pepper&Carrot)";
    private static final long INDEX_TTL = 12 * 3_600_000L;
    private static final Pattern EP = Pattern.compile("^ep(\\d+)_(.+)$");

    /** Accès réseau (remplacé dans les tests). */
    interface Http {
        String get(String url) throws Exception;
    }

    private final Http http;
    private String index;
    private long indexAt;

    PepperCarrotProvider() {
        this(PepperCarrotProvider::fetchText);
    }

    PepperCarrotProvider(Http http) {
        this.http = http;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Pepper&Carrot";
    }

    @Override
    public List<SeriesRef> search(String query, int offset) {
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT);
        if (offset > 0 || !(q.isEmpty() || "pepper&carrot pepper carrot david revoy hereva".contains(q.trim()))) {
            return Collections.emptyList();
        }
        return Collections.singletonList(series(SERIES));
    }

    @Override
    public SeriesRef series(String seriesId) {
        if (!SERIES.equals(seriesId)) return null;
        SeriesRef s = new SeriesRef(ID, SERIES, "Pepper&Carrot");
        s.author = "David Revoy";
        s.language = "fr";
        s.url = "https://www.peppercarrot.com/fr/";
        s.description = "Les aventures de Pepper, jeune sorcière, et de son chat Carrot dans le monde d'Hereva. "
                + "Un webcomic libre, traduit par des bénévoles dans des dizaines de langues.";
        s.license = license(null, null).build();
        return s;
    }

    /** Licence et crédits d'un épisode (dir null : la série). */
    static LicenseMetadata.Builder license(String dir, String lang) {
        String l = lang == null ? "fr" : lang;
        LicenseMetadata.Builder b = LicenseMetadata.openLicense(LICENSE, LICENSE_URL)
                .source("Pepper&Carrot", dir == null ? "https://www.peppercarrot.com/" + l + "/"
                        : "https://www.peppercarrot.com/" + l + "/webcomic/" + dir + ".html")
                .note("Pages redimensionnées et découpées pour la lecture verticale")
                .credit("Dessin et scénario", "David Revoy", "https://www.davidrevoy.com");
        if (dir != null) {
            b.credit("Traduction, correction et univers", "contributeurs de Pepper&Carrot",
                    "https://www.peppercarrot.com/" + l + "/webcomic/" + dir + "__sources.html");
        }
        return b;
    }

    @Override
    public List<ChapterRef> chapters(String seriesId, String language) throws ProviderException {
        if (!SERIES.equals(seriesId)) return new ArrayList<>();
        return parseIndex(index(), language == null ? "fr" : language);
    }

    /** episodes.json → épisodes, du plus ancien au plus récent, dans la langue voulue (sinon anglais). */
    static List<ChapterRef> parseIndex(String json, String pref) throws ProviderException {
        List<ChapterRef> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject e = a.optJSONObject(i);
                if (e == null) continue;
                String dir = e.optString("name", "");
                Matcher m = EP.matcher(dir);
                if (!dir.matches("[A-Za-z0-9_-]+") || !m.matches()) continue;
                int total = e.optInt("total_pages", 0);
                JSONArray langs = e.optJSONArray("translated_languages");
                String lang = pick(langs, pref);
                if (total <= 0 || lang == null) continue;
                String num = m.group(1);
                ChapterRef c = new ChapterRef(ID, SERIES, dir, license(dir, lang).build());
                c.number = String.valueOf(Integer.parseInt(num));
                c.title = m.group(2).replace('-', ' ').trim();
                c.language = lang;
                c.pages = total + 1;   // + la page de crédits
                c.extra.put("num", num);
                c.extra.put("total", String.valueOf(total));
                out.add(c);
            }
        } catch (Exception e) {
            throw new ProviderException("Index Pepper&Carrot illisible", 0, true);
        }
        return out;
    }

    private static String pick(JSONArray langs, String pref) {
        if (langs == null) return null;
        String en = null, first = null;
        for (int i = 0; i < langs.length(); i++) {
            String l = langs.optString(i, "");
            if (!l.matches("[a-z]{2,3}")) continue;
            if (l.equals(pref)) return l;
            if (l.equals("en")) en = l;
            if (first == null) first = l;
        }
        return en != null ? en : first;
    }

    private synchronized String index() throws ProviderException {
        if (index != null && System.currentTimeMillis() - indexAt < INDEX_TTL) return index;
        try {
            index = http.get(INDEX);
            indexAt = System.currentTimeMillis();
            return index;
        } catch (Exception e) {
            if (index != null) return index;   // hors ligne : l'index d'avant
            throw new ProviderException("Pepper&Carrot injoignable", e);
        }
    }

    // ------------------------------------------------------------------ lecture

    @Override
    public List<PageRef> pages(ChapterRef ch) throws ProviderException {
        if (!ch.license.readableInApp()) throw new ProviderException("Épisode non lisible", 0, false);
        String num = ch.extra.get("num");
        int total;
        try {
            total = Integer.parseInt(ch.extra.get("total"));
        } catch (Exception e) {
            throw new ProviderException("Épisode incomplet", 0, false);
        }
        List<PageRef> out = new ArrayList<>();
        for (int p = 0; p <= total; p++) out.add(new PageRef(p, pageUrl(ch.id, ch.language, num, p), 0));
        return out;
    }

    /** Couverture d'un épisode (sans numéro de page). */
    static String coverUrl(String dir, String lang, String num) {
        return SOURCES + dir + "/low-res/" + lang + "_Pepper-and-Carrot_by-David-Revoy_E" + num + ".jpg";
    }

    /** Page p (00 = titre, la dernière = crédits) en basse définition. */
    static String pageUrl(String dir, String lang, String num, int p) {
        return SOURCES + dir + "/low-res/" + lang + "_Pepper-and-Carrot_by-David-Revoy_E" + num
                + "P" + String.format(Locale.ROOT, "%02d", p) + ".jpg";
    }

    @Override
    public void download(PageRef page, File dest) throws ProviderException {
        try {
            if (!fetchFile(page.url, dest)) {   // quelques pages animées sont des GIF
                if (!fetchFile(page.url.replaceFirst("\\.jpg$", ".gif"), dest)) {
                    throw new ProviderException("Page introuvable", 404, false);
                }
            }
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderException("Téléchargement impossible", e);
        }
    }

    private static boolean fetchFile(String url, File dest) throws Exception {
        HttpURLConnection c = open(url);
        try {
            int code = c.getResponseCode();
            if (code == 404) return false;
            if (code != 200) throw new ProviderException("Pepper&Carrot HTTP " + code, code, code >= 500);
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[32768];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if ((total += n) > 30L * 1024 * 1024) throw new ProviderException("Page trop grande", code, false);
                }
            }
            return true;
        } finally {
            c.disconnect();
        }
    }

    private static String fetchText(String url) throws Exception {
        HttpURLConnection c = open(url);
        try {
            if (c.getResponseCode() != 200) throw new ProviderException("HTTP " + c.getResponseCode(), c.getResponseCode(), true);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (bo.size() + n > 2_000_000) throw new ProviderException("Index trop grand", 200, false);
                    bo.write(buf, 0, n);
                }
                return new String(bo.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", UA);
        return c;
    }
}
