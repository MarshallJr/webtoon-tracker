package com.lois.webtoontracker;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.TextView;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Labels de la bibliothèque, posés d'un appui long : ton avis (Top, Bien, Bof, Trash) ou où tu en es
 * (À lire, En pause, Abandonné). Un seul par série ; la clé est stockée, le nom et la couleur viennent d'ici.
 */
final class Marks {

    private Marks() {
    }

    static final class Mark {
        final String key, label;
        final int color;

        Mark(String key, String label, int color) {
            this.key = key;
            this.label = label;
            this.color = color;
        }
    }

    /** Dans l'ordre d'affichage : l'avis, du meilleur au pire, puis le statut. */
    static final List<Mark> ALL = Collections.unmodifiableList(Arrays.asList(
            new Mark("top", "Top", 0xFFF5C451),        // or
            new Mark("bien", "Bien", 0xFF3DD68C),      // vert
            new Mark("bof", "Bof", 0xFFFF9A4D),        // orange
            new Mark("trash", "Trash", 0xFFFF5C6C),    // rouge
            new Mark("alire", "À lire", 0xFF5AA9FF),   // bleu
            new Mark("pause", "En pause", 0xFFA9A6C2), // gris lavande
            new Mark("abandon", "Abandonné", 0xFFC08562) // rouille
    ));

    static Mark of(String key) {
        if (key == null) return null;
        for (Mark m : ALL) if (m.key.equals(key)) return m;
        return null;
    }

    /** Une clé connue, ou null (valeur inconnue d'une sauvegarde : ignorée). */
    static String clean(String key) {
        Mark m = of(key);
        return m != null ? m.key : null;
    }

    /** Pastille teintée : fond et contour de la couleur du label, texte clair dans sa couleur. */
    static void bindPill(TextView pill, String key) {
        Mark m = of(key);
        pill.setVisibility(m != null ? View.VISIBLE : View.GONE);
        if (m == null) return;
        pill.setText(m.label);
        pill.setTextColor(m.color);
        float d = pill.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(999 * d);
        bg.setColor(blend(m.color, 0xFF0B0A12, 0.78f));   // fond sombre teinté, lisible sur une couverture
        bg.setStroke(Math.max(1, Math.round(d)), withAlpha(m.color, 0xB0));
        pill.setBackground(bg);
    }

    /** Petit rond de la couleur du label (puces de filtre). */
    static GradientDrawable dot(int color, float density) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        int s = Math.round(10 * density);
        g.setSize(s, s);
        return g;
    }

    static ColorStateList tint(int color) {
        return ColorStateList.valueOf(color);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    /** Mélange : t = part de b. */
    static int blend(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) * (1 - t) + Color.red(b) * t),
                Math.round(Color.green(a) * (1 - t) + Color.green(b) * t),
                Math.round(Color.blue(a) * (1 - t) + Color.blue(b) * t));
    }
}
