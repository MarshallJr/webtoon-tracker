package com.lois.webtoontracker;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Une série de « Mes créations » en un fichier ZIP : creation.json (textes, ordre, dimensions) + les
 * images déjà compressées. Importer un tel export crée toujours une copie, sans rien écraser ; un simple
 * ZIP d'images est lu aussi (voir {@link #importZip}).
 */
public final class CreationZip {

    private static final String MANIFEST = "creation.json";
    private static final String COVER = "cover.jpg";
    private static final Pattern PAGE = Pattern.compile("pages/\\d{1,5}/\\d{1,5}_\\d{1,4}\\.jpg");

    private CreationZip() {
    }

    public static void export(Context ctx, long seriesId, OutputStream os) throws IOException {
        CreationsDb db = CreationsDb.get(ctx);
        CreationsDb.Series s = db.series(seriesId);
        if (s == null) throw new IOException("série introuvable");
        List<CreationsDb.Chapter> chapters = db.chapters(seriesId);
        try (ZipOutputStream z = new ZipOutputStream(os)) {
            z.setLevel(Deflater.NO_COMPRESSION);   // les JPEG sont déjà compressés
            JSONObject root = new JSONObject();
            try {
                root.put("format", 1);
                JSONObject js = new JSONObject();
                js.put("title", s.title);
                js.put("author", s.author == null ? "" : s.author);
                js.put("summary", s.summary == null ? "" : s.summary);
                root.put("series", js);
                JSONArray people = new JSONArray();
                for (CreationsDb.Person p : db.characters(seriesId)) {
                    people.put(new JSONObject().put("name", p.name).put("role", p.role == null ? "" : p.role)
                            .put("notes", p.notes == null ? "" : p.notes));
                }
                root.put("characters", people);
                JSONArray chs = new JSONArray();
                for (CreationsDb.Chapter ch : chapters) {
                    JSONArray pages = new JSONArray();
                    for (CreationsDb.Page p : db.pages(ch.id)) {
                        if (p.tiles.length == 0) continue;
                        JSONArray tiles = new JSONArray();
                        for (int t : p.tiles) tiles.put(t);
                        pages.put(new JSONObject().put("name", p.name == null ? "" : p.name).put("width", p.width)
                                .put("tiles", tiles));
                    }
                    chs.put(new JSONObject().put("title", ch.title).put("pages", pages));
                }
                root.put("chapters", chs);
            } catch (JSONException e) {
                throw new IOException(e);
            }
            z.putNextEntry(new ZipEntry(MANIFEST));
            z.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            File cover = CreationsDb.coverFile(ctx, seriesId);
            if (s.hasCover && cover.exists()) put(z, COVER, cover);
            for (int c = 0; c < chapters.size(); c++) {
                int pi = 0;
                for (CreationsDb.Page p : db.pages(chapters.get(c).id)) {
                    if (p.tiles.length == 0) continue;
                    for (int t = 0; t < p.tiles.length; t++) {
                        put(z, "pages/" + c + "/" + pi + "_" + t + ".jpg", CreationsDb.tileFile(ctx, p.id, t));
                    }
                    pi++;
                }
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private static void put(ZipOutputStream z, String name, File f) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            copy(in, z);
        }
        z.closeEntry();
    }

    /** Ce qu'un import a produit, pour le message affiché ensuite. */
    public static final class Result {
        public final long seriesId;
        public final boolean appended;   // chapitres ajoutés à une série qui existait déjà
        public final int chapters, pages;

        Result(long seriesId, boolean appended, int chapters, int pages) {
            this.seriesId = seriesId;
            this.appended = appended;
            this.chapters = chapters;
            this.pages = pages;
        }
    }

    /**
     * Importe un ZIP. Deux formes sont comprises :
     * - un export de l'appli (creation.json) : une nouvelle série, copie complète ;
     * - un simple ZIP d'images : un chapitre par dossier (ou un seul si les images sont à la racine), images
     *   rangées par nom, retaillées et découpées comme à l'import depuis la galerie. Le nom du ZIP donne la
     *   série et le chapitre (« Index_des_Cendres_Chapitre_01.zip ») ; si la série existe déjà, ou si
     *   {@code targetSeries} est donné, les chapitres lui sont ajoutés.
     */
    public static Result importZip(Context ctx, InputStream in, String zipName, long targetSeries,
                                   CreationImport.Progress progress) throws IOException {
        File tmp = new File(ctx.getCacheDir(), "creation-import-" + System.nanoTime());
        if (!tmp.mkdirs()) throw new IOException("dossier temporaire");
        try {
            String json = null;
            List<String> images = new ArrayList<>();   // nom d'origine de img_0, img_1…
            try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in))) {
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) {
                    String n = e.getName().replace('\\', '/');
                    if (e.isDirectory()) continue;
                    if (MANIFEST.equals(n)) {
                        ByteArrayOutputStream b = new ByteArrayOutputStream();
                        copyLimited(z, b, 4 * 1024 * 1024);
                        json = b.toString("UTF-8");
                    } else if (COVER.equals(n) || PAGE.matcher(n).matches()) {   // export de l'appli
                        try (OutputStream out = new FileOutputStream(new File(tmp, n.replace('/', '_')))) {
                            copy(z, out);
                        }
                    } else if (isImage(n) && images.size() < MAX_IMAGES) {
                        // jamais le nom du ZIP comme chemin : img_<n> dans le dossier temporaire
                        try (OutputStream out = new FileOutputStream(new File(tmp, "img_" + images.size()))) {
                            copyLimited(z, out, MAX_IMAGE_BYTES);
                        }
                        images.add(n);
                    }
                }
            }
            if (json != null) {
                long id = create(ctx, new JSONObject(json), tmp);
                CreationsDb.Series s = CreationsDb.get(ctx).series(id);
                return new Result(id, false, s.chapters, s.pages);
            }
            if (images.isEmpty()) throw new IOException("Aucune image dans ce fichier");
            return fromImages(ctx, tmp, images, zipName, targetSeries, progress);
        } catch (JSONException e) {
            throw new IOException("creation.json illisible", e);
        } finally {
            File[] left = tmp.listFiles();
            if (left != null) for (File f : left) f.delete();
            tmp.delete();
        }
    }

    private static final int MAX_IMAGES = 2000;
    private static final int MAX_IMAGE_BYTES = 128 * 1024 * 1024;
    private static final Pattern CHAPTER = Pattern.compile(
            "^(.*?)[\\s\\-–—·:.,]*\\b(chapitres?|chapters?|chap|ch|épisodes?|episodes?|ép|ep)\\.?\\s*0*(\\d+)\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static boolean isImage(String path) {
        if (path.startsWith("__MACOSX/") || path.contains("/__MACOSX/")) return false;
        String base = path.substring(path.lastIndexOf('/') + 1);
        if (base.startsWith(".")) return false;   // fichiers cachés, ._ de macOS
        String low = base.toLowerCase(Locale.ROOT);
        return low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp")
                || low.endsWith(".heic") || low.endsWith(".heif") || low.endsWith(".bmp");
    }

    /** « Index_des_Cendres_Chapitre_01.zip » → « Index des Cendres Chapitre 01 ». */
    static String cleanName(String name) {
        if (name == null) return "";
        String n = name.trim();
        int dot = n.lastIndexOf('.');
        if (dot > 0 && n.length() - dot <= 5) n = n.substring(0, dot);
        return n.replace('_', ' ').replaceAll("\\s+", " ").trim();
    }

    /** {série, chapitre} : « Index des Cendres Chapitre 01 » → {« Index des Cendres », « Chapitre 1 »} ; chapitre null sinon. */
    static String[] splitName(String cleaned) {
        Matcher m = CHAPTER.matcher(cleaned);
        if (!m.matches()) return new String[]{cleaned, null};
        String kind = m.group(2).toLowerCase(Locale.ROOT);
        String label = kind.startsWith("e") || kind.startsWith("é") ? "Épisode " : "Chapitre ";
        return new String[]{m.group(1).trim(), label + Integer.parseInt(m.group(3))};
    }

    /** Clé de comparaison souple : sans accents, ponctuation ni article de tête (« L’Index » = « Index »). */
    static String looseKey(String title) {
        String n = java.text.Normalizer.normalize(title == null ? "" : title, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        return n.replaceFirst("^(l|le|la|les|the|un|une) ", "");
    }

    private static Result fromImages(Context ctx, File tmp, List<String> images, String zipName, long targetSeries,
                                     CreationImport.Progress progress) throws IOException {
        CreationsDb db = CreationsDb.get(ctx);
        Map<String, List<Integer>> folders = new TreeMap<>(NaturalOrder.INSTANCE);
        for (int i = 0; i < images.size(); i++) {
            String n = images.get(i);
            String folder = n.contains("/") ? n.substring(0, n.lastIndexOf('/')) : "";
            folders.computeIfAbsent(folder, k -> new ArrayList<>()).add(i);
        }
        String[] fromZip = splitName(cleanName(zipName));
        long sid = -1;
        boolean appended = false;
        if (targetSeries > 0 && db.series(targetSeries) != null) {
            sid = targetSeries;
            appended = true;
        } else {
            String title = fromZip[0].isEmpty() ? "Sans titre" : fromZip[0];
            String key = looseKey(title);
            for (CreationsDb.Series s : db.series()) {
                if (!key.isEmpty() && key.equals(looseKey(s.title))) {
                    sid = s.id;
                    appended = true;
                    break;
                }
            }
            if (sid < 0) sid = db.addSeries(title, "", "");
        }
        int total = images.size(), chapters = 0, pages = 0;
        int[] done = {0};
        for (Map.Entry<String, List<Integer>> g : folders.entrySet()) {
            String folder = g.getKey();
            String title = null;
            if (folder.isEmpty()) {
                title = fromZip[1];
            } else {
                String last = cleanName(folder.substring(folder.lastIndexOf('/') + 1) + ".x");
                String[] p = splitName(last);
                title = p[1] != null ? p[1] : folders.size() > 1 ? last : fromZip[1];
            }
            if (title == null || title.isEmpty()) title = "Chapitre " + (db.chapters(sid).size() + 1);
            long cid = db.addChapter(sid, title);
            List<CreationImport.Source> sources = new ArrayList<>();
            for (int i : g.getValue()) {
                String n = images.get(i);
                File f = new File(tmp, "img_" + i);
                sources.add(new CreationImport.Source(n.substring(n.lastIndexOf('/') + 1), () -> new FileInputStream(f)));
            }
            int base = done[0];
            int ok = CreationImport.importAll(ctx, cid, sources, (d, t) -> {
                done[0] = base + d;
                if (progress != null) progress.on(done[0], total);
            });
            if (ok == 0) {
                db.deleteChapter(ctx, cid);
            } else {
                chapters++;
                pages += ok;
            }
        }
        if (pages == 0) {
            if (!appended) db.deleteSeries(ctx, sid);
            throw new IOException("Aucune image lisible dans ce fichier");
        }
        return new Result(sid, appended, chapters, pages);
    }

    private static long create(Context ctx, JSONObject root, File tmp) throws JSONException, IOException {
        CreationsDb db = CreationsDb.get(ctx);
        JSONObject js = root.getJSONObject("series");
        String title = uniqueTitle(db, js.optString("title", "Sans titre").trim());
        long sid = db.addSeries(title, js.optString("author", ""), js.optString("summary", ""));
        JSONArray people = root.optJSONArray("characters");
        for (int i = 0; people != null && i < people.length(); i++) {
            JSONObject p = people.getJSONObject(i);
            db.addCharacter(sid, p.optString("name", "?"), p.optString("role", ""), p.optString("notes", ""));
        }
        JSONArray chs = root.optJSONArray("chapters");
        for (int c = 0; chs != null && c < chs.length(); c++) {
            JSONObject ch = chs.getJSONObject(c);
            long cid = db.addChapter(sid, ch.optString("title", "Chapitre " + (c + 1)));
            JSONArray pages = ch.optJSONArray("pages");
            for (int p = 0; pages != null && p < pages.length(); p++) {
                JSONObject pg = pages.getJSONObject(p);
                JSONArray th = pg.optJSONArray("tiles");
                if (th == null || th.length() == 0) continue;
                int[] tiles = new int[th.length()];
                long pid = db.reservePage(cid, pg.optString("name", ""));
                boolean ok = true;
                for (int t = 0; t < tiles.length && ok; t++) {
                    tiles[t] = th.optInt(t);
                    File src = new File(tmp, "pages_" + c + "_" + p + "_" + t + ".jpg");
                    ok = tiles[t] > 0 && move(src, CreationsDb.tileFile(ctx, pid, t));
                }
                if (ok) {
                    db.completePage(pid, pg.optInt("width", CreationImport.MAX_WIDTH), tiles);
                } else {
                    CreationsDb.Page dead = new CreationsDb.Page();
                    dead.id = pid;
                    dead.tiles = tiles;
                    db.deletePage(ctx, dead);
                }
            }
        }
        if (move(new File(tmp, COVER), CreationsDb.coverFile(ctx, sid))) db.setHasCover(sid, true);
        return sid;
    }

    static String uniqueTitle(CreationsDb db, String title) {
        if (title.isEmpty()) title = "Sans titre";
        if (!db.titleExists(title)) return title;
        String t = title + " (copie)";
        for (int i = 2; db.titleExists(t); i++) t = title + " (copie " + i + ")";
        return t;
    }

    private static boolean move(File from, File to) throws IOException {
        if (!from.isFile()) return false;
        if (from.renameTo(to)) return true;
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            copy(in, out);
        }
        from.delete();
        return true;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void copyLimited(InputStream in, OutputStream out, int max) throws IOException {
        byte[] buf = new byte[16 * 1024];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) throw new IOException("creation.json trop gros");
            out.write(buf, 0, n);
        }
    }
}
