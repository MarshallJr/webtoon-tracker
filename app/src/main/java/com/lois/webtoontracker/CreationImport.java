package com.lois.webtoontracker;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Import des images d'un chapitre : rangées par nom (tri naturel), ramenées à 1080 px de large au plus,
 * recompressées en JPEG et découpées en tuiles de 2048 px de haut. Une longue bande verticale ne passe
 * donc jamais en entier en mémoire, ni à l'import ni à la lecture.
 */
public final class CreationImport {

    static final int MAX_WIDTH = 1080;
    static final int TILE_HEIGHT = 2048;
    static final int QUALITY = 88;
    static final int COVER_WIDTH = 600;

    private CreationImport() {
    }

    public interface Opener {
        InputStream open() throws IOException;
    }

    public interface Progress {
        void on(int done, int total);
    }

    public static final class Source {
        final String name;
        final Opener opener;

        public Source(String name, Opener opener) {
            this.name = name;
            this.opener = opener;
        }
    }

    /** Images choisies dans le sélecteur : leur nom de fichier sert à les ranger. */
    public static List<Source> fromUris(Context ctx, List<Uri> uris) {
        List<Source> out = new ArrayList<>();
        for (Uri u : uris) {
            out.add(new Source(displayName(ctx, u), () -> {
                InputStream in = ctx.getContentResolver().openInputStream(u);
                if (in == null) throw new IOException("illisible : " + u);
                return in;
            }));
        }
        return out;
    }

    static String displayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return last != null ? last : uri.toString();
    }

    /**
     * Ajoute les images à la suite du chapitre, dans l'ordre naturel de leurs noms. Une image illisible
     * est sautée sans bloquer les autres. Renvoie le nombre de pages ajoutées.
     */
    public static int importAll(Context ctx, long chapterId, List<Source> sources, Progress progress) {
        List<Source> sorted = new ArrayList<>(sources);
        sorted.sort((a, b) -> NaturalOrder.INSTANCE.compare(a.name, b.name));
        CreationsDb db = CreationsDb.get(ctx);
        int ok = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Source s = sorted.get(i);
            long pageId = db.reservePage(chapterId, s.name);
            try {
                int[] result = writeTiles(ctx, pageId, s.opener);
                int[] tiles = new int[result.length - 1];
                System.arraycopy(result, 1, tiles, 0, tiles.length);
                db.completePage(pageId, result[0], tiles);
                CreationsDb.Page done = new CreationsDb.Page();   // découpage en cases pour la lecture
                done.id = pageId;
                done.width = result[0];
                done.tiles = tiles;
                CreationLayouts.compute(ctx, done);
                ok++;
            } catch (Throwable e) {   // OutOfMemoryError compris : on passe à l'image suivante
                for (int t = 0; CreationsDb.tileFile(ctx, pageId, t).delete(); t++) {
                    // tuiles déjà écrites
                }
                CreationsDb.Page p = new CreationsDb.Page();
                p.id = pageId;
                db.deletePage(ctx, p);
            }
            if (progress != null) progress.on(i + 1, sorted.size());
        }
        return ok;
    }

    /** Où ranger la tuile n° t d'une image. */
    interface TileFiles {
        File file(int tile);
    }

    /** Écrit les tuiles d'une image ; renvoie {largeur, hauteur tuile 1, hauteur tuile 2…}. */
    static int[] writeTiles(Context ctx, long pageId, Opener op) throws IOException {
        return writeTiles(op, t -> CreationsDb.tileFile(ctx, pageId, t));
    }

    /** Pareil, vers des fichiers choisis par l'appelant (cache du lecteur pour les chapitres en ligne). */
    static int[] writeTiles(Opener op, TileFiles out) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = op.open()) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int w = bounds.outWidth, h = bounds.outHeight;
        if (w <= 0 || h <= 0) throw new IOException("pas une image");
        int tw = Math.min(w, MAX_WIDTH);
        float scale = tw / (float) w;
        int outH = Math.max(1, Math.round(h * scale));
        int count = (outH + TILE_HEIGHT - 1) / TILE_HEIGHT;
        int[] result = new int[count + 1];
        result[0] = tw;
        int sample = 1;
        while (w / (sample * 2) >= tw) sample *= 2;   // on décode au moins à la taille voulue

        if (count > 1 && writeWithRegions(out, op, w, h, tw, outH, count, sample, result)) return result;

        // Image ordinaire (ou décodeur par zones indisponible) : décodage entier, en réduisant si besoin
        // pour rester sous ~48 Mo, puis découpe.
        while ((long) (w / sample) * (h / sample) * 4 > 48L * 1024 * 1024) sample *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap full;
        try (InputStream in = op.open()) {
            full = BitmapFactory.decodeStream(in, null, o);
        }
        if (full == null) throw new IOException("décodage impossible");
        try {
            float k = full.getHeight() / (float) outH;   // lignes décodées par ligne de sortie
            for (int t = 0; t < count; t++) {
                int th = t == count - 1 ? outH - t * TILE_HEIGHT : TILE_HEIGHT;
                int y0 = Math.min(full.getHeight() - 1, Math.round(t * TILE_HEIGHT * k));
                int y1 = Math.min(full.getHeight(), Math.max(y0 + 1, Math.round((t * TILE_HEIGHT + th) * k)));
                Bitmap part = Bitmap.createBitmap(full, 0, y0, full.getWidth(), y1 - y0);
                saveTile(part, tw, th, out.file(t));
                if (part != full) part.recycle();
                result[t + 1] = th;
            }
        } finally {
            full.recycle();
        }
        return result;
    }

    @SuppressWarnings("deprecation")
    private static boolean writeWithRegions(TileFiles out, Opener op, int w, int h, int tw, int outH,
                                            int count, int sample, int[] result) {
        try (InputStream in = op.open()) {
            BitmapRegionDecoder rd = BitmapRegionDecoder.newInstance(in, false);
            if (rd == null) return false;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                float k = h / (float) outH;   // lignes source par ligne de sortie
                for (int t = 0; t < count; t++) {
                    int th = t == count - 1 ? outH - t * TILE_HEIGHT : TILE_HEIGHT;
                    int y0 = Math.min(h - 1, Math.round(t * TILE_HEIGHT * k));
                    int y1 = Math.min(h, Math.max(y0 + 1, Math.round((t * TILE_HEIGHT + th) * k)));
                    Bitmap part = rd.decodeRegion(new Rect(0, y0, w, y1), o);
                    if (part == null) return false;
                    saveTile(part, tw, th, out.file(t));
                    part.recycle();
                    result[t + 1] = th;
                }
                return true;
            } finally {
                rd.recycle();
            }
        } catch (Throwable e) {
            return false;
        }
    }

    /** Met à la taille finale, aplatit la transparence sur du blanc et enregistre en JPEG. */
    private static void saveTile(Bitmap src, int w, int h, File f) throws IOException {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Color.WHITE);
        c.drawBitmap(src, new Rect(0, 0, src.getWidth(), src.getHeight()), new Rect(0, 0, w, h),
                new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        try (FileOutputStream fo = new FileOutputStream(f)) {
            if (!out.compress(Bitmap.CompressFormat.JPEG, QUALITY, fo)) throw new IOException("compression");
        } finally {
            out.recycle();
        }
    }

    // ------------------------------------------------------------------ couverture

    /** Couverture choisie à la main, 600 px de large. */
    public static void saveCover(Context ctx, long seriesId, Opener op) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = op.open()) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0) throw new IOException("pas une image");
        int tw = Math.min(bounds.outWidth, COVER_WIDTH);
        int th = Math.max(1, Math.round(bounds.outHeight * tw / (float) bounds.outWidth));
        th = Math.min(th, tw * 3);   // une bande très haute : on garde le haut
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 1;
        while (bounds.outWidth / (o.inSampleSize * 2) >= tw && bounds.outHeight / (o.inSampleSize * 2) > 64) {
            o.inSampleSize *= 2;
        }
        Bitmap b;
        try (InputStream in = op.open()) {
            b = BitmapFactory.decodeStream(in, null, o);
        }
        if (b == null) throw new IOException("décodage impossible");
        int keep = Math.min(b.getHeight(), Math.round(th * b.getWidth() / (float) tw));
        Bitmap top = Bitmap.createBitmap(b, 0, 0, b.getWidth(), Math.max(1, keep));
        saveTile(top, tw, th, CreationsDb.coverFile(ctx, seriesId));
        if (top != b) top.recycle();
        b.recycle();
        CreationsDb.get(ctx).setHasCover(seriesId, true);
    }

    /** Vignette d'une série : sa couverture, sinon le haut de sa première page. */
    public static File thumbFile(Context ctx, CreationsDb.Series s) {
        if (s.hasCover) {
            File f = CreationsDb.coverFile(ctx, s.id);
            if (f.exists()) return f;
        }
        CreationsDb db = CreationsDb.get(ctx);
        for (CreationsDb.Chapter ch : db.chapters(s.id)) {
            for (CreationsDb.Page p : db.pages(ch.id)) {
                if (p.tiles.length > 0) return CreationsDb.tileFile(ctx, p.id, 0);
            }
        }
        return null;
    }
}
