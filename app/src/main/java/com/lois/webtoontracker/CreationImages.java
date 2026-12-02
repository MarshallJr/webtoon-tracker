package com.lois.webtoontracker;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Chargement en arrière-plan des images de « Mes créations » (fichiers locaux), réduites à la largeur
 * affichée, avec un cache mémoire borné (un sixième de la mémoire de l'appli, 64 Mo au plus).
 */
public final class CreationImages {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(
            (int) Math.min(64L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6)) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
            return b.getByteCount();
        }
    };

    private CreationImages() {
    }

    /**
     * Affiche le fichier dans l'image, décodé pour une largeur d'au moins {@code width} px. Une vue
     * recyclée entre-temps n'affiche pas l'ancienne image.
     */
    public static void load(File f, int width, ImageView target) {
        if (f == null) {
            target.setTag(R.id.creation_image_key, null);
            target.setImageDrawable(null);
            return;
        }
        String key = f.getAbsolutePath() + '@' + width + '#' + f.lastModified();
        target.setTag(R.id.creation_image_key, key);
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);
        POOL.execute(() -> {
            if (!key.equals(target.getTag(R.id.creation_image_key))) return;   // déjà sortie de l'écran
            Bitmap b = decode(f, width);
            if (b == null) return;
            CACHE.put(key, b);
            MAIN.post(() -> {
                if (!key.equals(target.getTag(R.id.creation_image_key))) return;
                target.setImageBitmap(b);
                if (Anim.on()) {
                    target.setAlpha(0f);
                    target.animate().alpha(1f).setDuration(120).start();
                }
            });
        });
    }

    /** Décodage réduit (puissance de 2) sans descendre sous la largeur demandée. */
    static Bitmap decode(File f, int width) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (o.outWidth <= 0) return null;
            int sample = 1;
            while (o.outWidth / (sample * 2) >= Math.max(1, width)) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), d);
        } catch (OutOfMemoryError e) {
            CACHE.evictAll();
            return null;
        }
    }

    interface Ready {
        void on(Bitmap b);
    }

    /**
     * « Écho » d'un bord de case pour les transitions du lecteur : la bande [y0, y1] de la tuile (en px de
     * la tuile), très réduite (≈ 64 px de large, donc floue une fois étirée), retournée pour prolonger la
     * case, avec une transparence qui s'éteint en s'éloignant d'elle.
     *
     * @param fromTop true : la case est au-dessus (l'écho descend sous elle), false : elle est en dessous
     */
    static void echo(File f, int tileW, int tileH, float y0, float y1, boolean fromTop, float alpha,
                     android.view.View target, int tag, Ready ready) {
        String key = "echo:" + f.getAbsolutePath() + '#' + f.lastModified() + ':' + Math.round(y0) + '-'
                + Math.round(y1) + (fromTop ? 'v' : '^');
        target.setTag(tag, key);
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            ready.on(cached);
            return;
        }
        POOL.execute(() -> {
            if (!key.equals(target.getTag(tag))) return;
            Bitmap b = makeEcho(f, tileW, tileH, y0, y1, fromTop, alpha);
            if (b == null) return;
            CACHE.put(key, b);
            MAIN.post(() -> {
                if (key.equals(target.getTag(tag))) ready.on(b);
            });
        });
    }

    private static Bitmap makeEcho(File f, int tileW, int tileH, float y0, float y1, boolean fromTop, float alpha) {
        try {
            int sample = 1;
            while (tileW / (sample * 2) >= 48) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap full = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (full == null) return null;
            float k = full.getHeight() / (float) Math.max(1, tileH);
            int a = Math.max(0, Math.min(full.getHeight() - 1, Math.round(y0 * k)));
            int z = Math.max(a + 1, Math.min(full.getHeight(), Math.round(y1 * k)));
            int w = full.getWidth(), h = z - a;
            int[] px = new int[w * h];
            full.getPixels(px, 0, w, 0, a, w, h);
            full.recycle();
            int[] out = new int[w * h];
            for (int y = 0; y < h; y++) {
                int src = h - 1 - y;   // miroir : la ligne qui touche la case est contre la transition
                float d = h <= 1 ? 0 : y / (float) (h - 1);
                float fade = fromTop ? (1 - d) : d;   // opaque contre la case, transparent en s'en éloignant
                int al = Math.round(255 * alpha * (float) Math.pow(Math.max(0, fade), 1.4));
                for (int x = 0; x < w; x++) out[y * w + x] = (px[src * w + x] & 0x00FFFFFF) | (al << 24);
            }
            return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
        } catch (Throwable e) {
            return null;
        }
    }

    /** Après une suppression ou un réordonnancement : les vignettes sont relues. */
    public static void clear() {
        CACHE.evictAll();
    }
}
