package com.lois.webtoontracker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Découpage des planches en cases (voir {@link PanelLayout}) : calculé à l'import, ou à la première lecture
 * pour les planches importées avant, puis rangé dans la base. Chaque tuile est lue à demi-taille (≈ 20 ms).
 */
final class CreationLayouts {

    private CreationLayouts() {
    }

    /** Le découpage enregistré d'une page, null s'il manque ou date d'une autre version. */
    static List<PanelLayout.Tile> of(CreationsDb.Page p) {
        return PanelLayout.fromJson(p.layout, p.tiles.length);
    }

    static boolean ready(List<CreationsDb.Page> pages) {
        for (CreationsDb.Page p : pages) {
            if (p.tiles.length > 0 && of(p) == null) return false;
        }
        return true;
    }

    /** Calcule ce qui manque dans un chapitre (à appeler hors du fil principal). */
    static void ensure(Context ctx, long chapterId) {
        CreationsDb db = CreationsDb.get(ctx);
        for (CreationsDb.Page p : db.pages(chapterId)) {
            if (p.tiles.length > 0 && of(p) == null) compute(ctx, p);
        }
    }

    /** Analyse les tuiles d'une page et enregistre le résultat ; ne lève jamais d'erreur. */
    static void compute(Context ctx, CreationsDb.Page p) {
        List<PanelLayout.Tile> tiles = new ArrayList<>();
        for (int t = 0; t < p.tiles.length; t++) tiles.add(analyze(CreationsDb.tileFile(ctx, p.id, t), p.width));
        String json = PanelLayout.toJson(tiles);
        if (json != null) CreationsDb.get(ctx).setLayout(p.id, json);
    }

    /** Découpage d'une page à partir de ses fichiers de tuiles (chapitres en ligne, hors de la base). */
    static String layoutJson(List<File> tiles, int width) {
        List<PanelLayout.Tile> out = new ArrayList<>();
        for (File f : tiles) out.add(analyze(f, width));
        return PanelLayout.toJson(out);
    }

    private static PanelLayout.Tile analyze(File f, int width) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = width >= 600 ? 2 : 1;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (b != null) {
                int w = b.getWidth(), h = b.getHeight();
                int[] px = new int[w * h];
                b.getPixels(px, 0, w, 0, 0, w, h);
                b.recycle();
                return PanelLayout.analyze(px, w, h, w / (float) Math.max(1, width));
            }
        } catch (Throwable ignored) {   // fichier manquant, mémoire : la tuile reste entière
        }
        PanelLayout.Tile t = new PanelLayout.Tile();
        t.slices.add(new PanelLayout.Slice());
        return t;
    }
}
