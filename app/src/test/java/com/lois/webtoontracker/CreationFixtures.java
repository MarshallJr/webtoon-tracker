package com.lois.webtoontracker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Planches dessinées à la volée pour les tests de « Mes créations » (aucune image tierce dans le dépôt). */
final class CreationFixtures {

    private CreationFixtures() {
    }

    /** Couleur témoin du coin haut-gauche de la planche n : permet de vérifier l'ordre après import. */
    static int marker(int n) {
        return Color.rgb((n * 37) % 200 + 30, (n * 91) % 200 + 30, (n * 53) % 200 + 30);
    }

    /** Une planche : ciel en dégradé, lune, toits, bulle « Planche n », carré témoin en haut à gauche. */
    static File panel(File dir, String name, int w, int h, int n) throws Exception {
        dir.mkdirs();
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float hue = (n * 47) % 360;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, Color.HSVToColor(new float[]{hue, 0.55f, 0.35f}),
                Color.rgb(8, 6, 16), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        p.setColor(Color.argb(230, 237, 233, 254));
        c.drawCircle(w * 0.72f, h * 0.22f, w * 0.12f, p);
        p.setColor(Color.rgb(10, 8, 20));
        for (int i = 0; i < 9; i++) {
            float x = i * w / 9f, top = h * (0.55f + ((i * 13 + n) % 5) * 0.04f);
            c.drawRect(x, top, x + w / 9f + 2, h, p);
        }
        p.setColor(Color.WHITE);
        RectF bubble = new RectF(w * 0.12f, h * 0.36f, w * 0.62f, h * 0.36f + w * 0.2f);
        c.drawOval(bubble, p);
        p.setColor(Color.rgb(20, 17, 28));
        p.setTextSize(w * 0.06f);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("Planche " + n, bubble.centerX(), bubble.centerY() + w * 0.02f, p);
        p.setColor(marker(n));
        c.drawRect(0, 0, 48, 48, p);
        File f = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.JPEG, 92, out);
        }
        b.recycle();
        return f;
    }

    /**
     * Une planche de deux cases séparées par une gouttière noire (droite de pente {@code slope}, centrée sur
     * {@code gutterY}). Avec {@code bubbleAcross}, une bulle blanche chevauche la gouttière.
     */
    static File comicPage(File dir, String name, int w, int h, int n, int gutterY, float slope, boolean bubbleAcross)
            throws Exception {
        dir.mkdirs();
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int part = 0; part < 2; part++) {   // deux cases aux ambiances différentes
            float hue = (n * 47 + part * 150) % 360;
            int y0 = part == 0 ? 0 : gutterY - 40, y1 = part == 0 ? gutterY + 40 : h;
            p.setShader(new LinearGradient(0, y0, 0, y1, Color.HSVToColor(new float[]{hue, 0.6f, 0.75f}),
                    Color.HSVToColor(new float[]{hue, 0.5f, 0.35f}), Shader.TileMode.CLAMP));
            c.drawRect(0, y0, w, y1, p);
            p.setShader(null);
            p.setColor(Color.HSVToColor(new float[]{(hue + 40) % 360, 0.3f, 0.95f}));
            float cy = part == 0 ? gutterY * 0.45f : gutterY + (h - gutterY) * 0.5f;
            c.drawCircle(w * (part == 0 ? 0.3f : 0.7f), cy, w * 0.14f, p);
        }
        p.setColor(Color.rgb(6, 5, 10));   // gouttière : bande noire de 16 px le long de la droite
        p.setStrokeWidth(16);
        c.drawLine(0, gutterY + slope * (0 - w / 2f), w, gutterY + slope * (w / 2f), p);
        if (bubbleAcross) {
            p.setColor(Color.WHITE);
            c.drawOval(new RectF(w * 0.55f, gutterY - 70, w * 0.9f, gutterY + 70), p);
        }
        p.setColor(marker(n));
        c.drawRect(0, 0, 48, 48, p);
        File f = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.JPEG, 92, out);
        }
        b.recycle();
        return f;
    }

    /** Pixels ARGB d'un fichier image (pour {@link PanelLayout#analyze}). */
    static int[] pixels(File f, int[] size) {
        Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
        size[0] = b.getWidth();
        size[1] = b.getHeight();
        int[] px = new int[size[0] * size[1]];
        b.getPixels(px, 0, size[0], 0, 0, size[0], size[1]);
        b.recycle();
        return px;
    }

    /** Une série « bande dessinée » : chapitre 1 en planches de deux cases, chapitre 2 en cases pleines. */
    static long seedComic(Context ctx, int pagesCh1, int pagesCh2) throws Exception {
        CreationsDb db = CreationsDb.get(ctx);
        long s = db.addSeries("Les Veilleurs du Phare", "Loïs",
                "Une série d'essai pour vérifier le lecteur : des planches de deux cases dessinées par les tests.");
        File dir = new File(ctx.getCacheDir(), "comic-" + s);
        long c1 = db.addChapter(s, "Chapitre 1 · La lanterne");
        List<File> f1 = new ArrayList<>();
        for (int i = 1; i <= pagesCh1; i++) {
            f1.add(comicPage(dir, "p" + i + ".jpg", 1080, 1800, i, 820 + (i % 3) * 60, (i % 2 == 0) ? 0.05f : 0f, false));
        }
        CreationImport.importAll(ctx, c1, sources(f1), null);
        long c2 = db.addChapter(s, "Chapitre 2 · Marée basse");
        List<File> f2 = new ArrayList<>();
        for (int i = 1; i <= pagesCh2; i++) f2.add(panel(dir, "q" + i + ".jpg", 800, 1280, 20 + i));
        CreationImport.importAll(ctx, c2, sources(f2), null);
        db.addCharacter(s, "Ilan", "Protagoniste", "Gardien du phare, 19 ans. Calme, observateur.");
        return s;
    }

    static List<CreationImport.Source> sources(List<File> files) {
        List<CreationImport.Source> out = new ArrayList<>();
        for (File f : files) out.add(new CreationImport.Source(f.getName(), () -> new FileInputStream(f)));
        return out;
    }

    /** Base « Mes créations » neuve (le singleton garde sinon la base du test précédent). */
    static CreationsDb freshDb(Context ctx) throws Exception {
        java.lang.reflect.Field f = CreationsDb.class.getDeclaredField("instance");
        f.setAccessible(true);
        f.set(null, null);
        CreationImages.clear();
        return CreationsDb.get(ctx);
    }

    /** Une série d'essai : deux chapitres de planches, deux personnages ; renvoie son id. */
    static long seedSeries(Context ctx, int pagesCh1, int pagesCh2) throws Exception {
        CreationsDb db = CreationsDb.get(ctx);
        long s = db.addSeries("Les Veilleurs du Phare", "Loïs",
                "Une série d'essai pour vérifier le lecteur : deux chapitres de planches dessinées par les tests.");
        File dir = new File(ctx.getCacheDir(), "fixtures-" + s);
        long c1 = db.addChapter(s, "Chapitre 1 · La lanterne");
        List<File> f1 = new ArrayList<>();
        for (int i = 1; i <= pagesCh1; i++) f1.add(panel(dir, "p" + i + ".jpg", 800, 1280, i));
        CreationImport.importAll(ctx, c1, sources(f1), null);
        long c2 = db.addChapter(s, "Chapitre 2 · Marée basse");
        List<File> f2 = new ArrayList<>();
        for (int i = 1; i <= pagesCh2; i++) f2.add(panel(dir, "q" + i + ".jpg", 800, 1280, 20 + i));
        CreationImport.importAll(ctx, c2, sources(f2), null);
        db.addCharacter(s, "Ilan", "Protagoniste", "Gardien du phare, 19 ans. Calme, observateur.");
        db.addCharacter(s, "Maëlle", "Cartographe", "Dessine les côtes que la mer efface.");
        return s;
    }
}
