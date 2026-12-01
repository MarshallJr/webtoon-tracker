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
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Une série de « Mes créations » en un fichier ZIP : creation.json (textes, ordre, dimensions) + les
 * images déjà compressées. Importer un ZIP crée toujours une copie, sans rien écraser.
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

    /** Crée une nouvelle série à partir du ZIP et renvoie son id. */
    public static long importZip(Context ctx, InputStream in) throws IOException {
        File tmp = new File(ctx.getCacheDir(), "creation-import-" + System.nanoTime());
        if (!tmp.mkdirs()) throw new IOException("dossier temporaire");
        try {
            String json = null;
            try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in))) {
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) {
                    String n = e.getName();
                    if (e.isDirectory()) continue;
                    if (MANIFEST.equals(n)) {
                        ByteArrayOutputStream b = new ByteArrayOutputStream();
                        copyLimited(z, b, 4 * 1024 * 1024);
                        json = b.toString("UTF-8");
                    } else if (COVER.equals(n) || PAGE.matcher(n).matches()) {   // rien d'autre n'est écrit
                        try (OutputStream out = new FileOutputStream(new File(tmp, n.replace('/', '_')))) {
                            copy(z, out);
                        }
                    }
                }
            }
            if (json == null) throw new IOException("Ce fichier ne vient pas de « Mes créations »");
            return create(ctx, new JSONObject(json), tmp);
        } catch (JSONException e) {
            throw new IOException("creation.json illisible", e);
        } finally {
            File[] left = tmp.listFiles();
            if (left != null) for (File f : left) f.delete();
            tmp.delete();
        }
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
