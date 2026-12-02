package com.lois.webtoontracker;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Cache des chapitres en ligne déjà téléchargés : les tuiles de chaque page (même format que tes
 * créations) et un petit index (largeur, hauteurs, découpage). Dans le dossier cache de l'appli : Android
 * peut le vider, et on le limite à {@link #MAX_BYTES} en retirant les chapitres lus il y a le plus longtemps.
 */
final class ReaderCache {

    private ReaderCache() {
    }

    static final long MAX_BYTES = 300L * 1024 * 1024;

    /** Une page du cache. */
    static final class Page {
        int width;
        int[] tiles = new int[0];
        String layout;
    }

    static File dir(Context ctx, String key) {
        File d = new File(new File(ctx.getCacheDir(), "reader"), hash(key));
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    static File tile(Context ctx, String key, int page, int tile) {
        return new File(dir(ctx, key), "p" + page + "_" + tile + ".jpg");
    }

    /** Pages connues du chapitre (null : jamais téléchargé), dans l'ordre ; une page manquante est null. */
    static List<Page> read(Context ctx, String key) {
        File f = new File(dir(ctx, key), "index.json");
        if (!f.isFile()) return null;
        try {
            JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            JSONArray a = o.getJSONArray("pages");
            List<Page> out = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject p = a.optJSONObject(i);
                if (p == null) {
                    out.add(null);
                    continue;
                }
                Page x = new Page();
                x.width = p.optInt("w");
                JSONArray t = p.optJSONArray("t");
                x.tiles = new int[t == null ? 0 : t.length()];
                for (int j = 0; j < x.tiles.length; j++) x.tiles[j] = t.optInt(j);
                x.layout = p.has("l") ? p.optString("l", null) : null;
                out.add(x);
            }
            f.setLastModified(System.currentTimeMillis());   // lu : il reste dans le cache
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    static void write(Context ctx, String key, List<Page> pages) {
        try {
            JSONArray a = new JSONArray();
            for (Page p : pages) {
                if (p == null) {
                    a.put(JSONObject.NULL);
                    continue;
                }
                JSONObject o = new JSONObject().put("w", p.width);
                JSONArray t = new JSONArray();
                for (int h : p.tiles) t.put(h);
                o.put("t", t);
                if (p.layout != null) o.put("l", p.layout);
                a.put(o);
            }
            File tmp = new File(dir(ctx, key), "index.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(new JSONObject().put("pages", a).toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(new File(dir(ctx, key), "index.json"))) tmp.delete();
        } catch (Exception ignored) {
            // cache : au pire, la page sera retéléchargée
        }
    }

    /** Toutes les pages sont là, avec leur découpage si on en a besoin. */
    static boolean complete(List<Page> pages, int expected, boolean needLayout) {
        if (pages == null || pages.isEmpty() || (expected > 0 && pages.size() < expected)) return false;
        for (Page p : pages) {
            if (p == null || p.tiles.length == 0) return false;
            if (needLayout && PanelLayout.fromJson(p.layout, p.tiles.length) == null) return false;
        }
        return true;
    }

    /** Garde le cache sous la limite : on retire d'abord les chapitres ouverts il y a le plus longtemps. */
    static void trim(Context ctx) {
        File root = new File(ctx.getCacheDir(), "reader");
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs == null) return;
        long total = 0;
        long[] sizes = new long[dirs.length];
        for (int i = 0; i < dirs.length; i++) total += sizes[i] = size(dirs[i]);
        if (total <= MAX_BYTES) return;
        Integer[] order = new Integer[dirs.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (x, y) -> Long.compare(stamp(dirs[x]), stamp(dirs[y])));
        for (Integer i : order) {
            if (total <= MAX_BYTES * 0.8) break;
            total -= sizes[i];
            File[] fs = dirs[i].listFiles();
            if (fs != null) for (File f : fs) f.delete();
            dirs[i].delete();
        }
    }

    private static long stamp(File dir) {
        File idx = new File(dir, "index.json");
        return idx.isFile() ? idx.lastModified() : dir.lastModified();
    }

    private static long size(File dir) {
        long n = 0;
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    static String hash(String key) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 10; i++) sb.append(String.format(Locale.ROOT, "%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(key.hashCode());
        }
    }
}
