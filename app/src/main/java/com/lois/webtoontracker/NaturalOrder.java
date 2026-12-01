package com.lois.webtoontracker;

import java.util.Comparator;

/**
 * Tri « naturel » des noms de fichiers : page2 avant page10, 001 = 1, sans tenir compte des majuscules
 * ni des accents. Sert à ranger les images importées d'un chapitre.
 */
public final class NaturalOrder implements Comparator<String> {

    public static final NaturalOrder INSTANCE = new NaturalOrder();

    private NaturalOrder() {
    }

    @Override
    public int compare(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        String x = fold(a), y = fold(b);
        int i = 0, j = 0;
        while (i < x.length() && j < y.length()) {
            char cx = x.charAt(i), cy = y.charAt(j);
            if (isDigit(cx) && isDigit(cy)) {
                int si = i, sj = j;
                while (si < x.length() && x.charAt(si) == '0') si++;   // zéros de tête ignorés
                while (sj < y.length() && y.charAt(sj) == '0') sj++;
                int ei = si, ej = sj;
                while (ei < x.length() && isDigit(x.charAt(ei))) ei++;
                while (ej < y.length() && isDigit(y.charAt(ej))) ej++;
                int lx = ei - si, ly = ej - sj;
                if (lx != ly) return lx < ly ? -1 : 1;                // plus de chiffres = plus grand
                for (int k = 0; k < lx; k++) {
                    char dx = x.charAt(si + k), dy = y.charAt(sj + k);
                    if (dx != dy) return dx < dy ? -1 : 1;
                }
                int zx = si - i, zy = sj - j;                          // à égalité : 1 avant 01
                if (zx != zy) return zx < zy ? -1 : 1;
                i = ei;
                j = ej;
            } else {
                if (cx != cy) return cx < cy ? -1 : 1;
                i++;
                j++;
            }
        }
        int rest = (x.length() - i) - (y.length() - j);
        if (rest != 0) return rest < 0 ? -1 : 1;
        return a.compareTo(b);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static String fold(String s) {
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}+", "").toLowerCase(java.util.Locale.ROOT);
    }
}
