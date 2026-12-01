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

    /** Après une suppression ou un réordonnancement : les vignettes sont relues. */
    public static void clear() {
        CACHE.evictAll();
    }
}
