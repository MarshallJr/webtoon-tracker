package com.lois.webtoontracker;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Lecture du découpage d'une planche, pour aérer la lecture verticale comme sur les grands webtoons.
 *
 * <p>Une planche importée contient souvent plusieurs cases serrées. On y cherche les gouttières : des
 * droites (horizontales ou un peu inclinées, jusqu'à ±12 %) presque entièrement sombres ou claires, qui
 * traversent toute la largeur. Une bulle ou un dessin qui chevauche la gouttière l'interrompt : on ne coupe
 * alors pas, la case reste entière. Entre deux planches, on regarde si l'image continue (même dessin de part
 * et d'autre, bulle coupée en deux) ou si une nouvelle scène commence.
 *
 * <p>Pour chaque morceau obtenu, on retient les couleurs de ses bords haut et bas et sa couleur d'accent :
 * le lecteur s'en sert pour dessiner la transition (la scène qui s'éteint dans le noir, la suivante qui en
 * sort). Tout est calculé une fois, à l'import ou à la première lecture, et rangé en JSON dans la base.
 *
 * <p>Pur Java (tableau de pixels ARGB) : testable sans Android.
 */
public final class PanelLayout {

    static final int VERSION = 1;
    /** Morceau le plus court qu'on accepte de séparer, en largeurs de planche. */
    static final float MIN_SLICE = 0.18f;
    /** Échantillons de couleur le long d'un bord de morceau. */
    static final int EDGE = 24;
    /** Échantillons le long des lignes extrêmes d'une tuile (continuité entre planches). */
    static final int ROW = 54;

    private static final int DARK = 50, BRIGHT = 232;
    private static final float LINE = 0.9f;
    /** En dessous de cette épaisseur (px de la tuile), une gouttière doit être sombre ou claire à 93 %. */
    private static final float THIN = 16f, THIN_LINE = 0.93f;
    /** Au-delà de cette épaisseur (px de la tuile), une bande doit être noire (ou blanche) pour séparer deux cases. */
    private static final float THICK = 40f;
    private static final int SLOPES = 25;
    private static final float MAX_SLOPE = 0.12f;

    private PanelLayout() {
    }

    /** Une gouttière : la droite y = y + s·(x − largeur/2), en pixels de la tuile, et sa couleur. */
    public static final class Cut {
        public final float y, s;
        public final int color;

        Cut(float y, float s, int color) {
            this.y = y;
            this.s = s;
            this.color = color;
        }

        public float at(float x, int width) {
            return y + s * (x - width / 2f);
        }

        public float min(int width) {
            return Math.min(at(0, width), at(width, width));
        }

        public float max(int width) {
            return Math.max(at(0, width), at(width, width));
        }
    }

    /** Un morceau de tuile entre deux gouttières (ou les bords). */
    public static final class Slice {
        public int accent;                    // 0 : pas de couleur franche
        public final int[] top = new int[EDGE], bottom = new int[EDGE];

        /** Couleur moyenne d'un bord. */
        public int mean(boolean bottomEdge) {
            return average(bottomEdge ? bottom : top);
        }
    }

    public static final class Tile {
        public boolean gutterTop, gutterBottom;
        public final List<Cut> cuts = new ArrayList<>();
        public final List<Slice> slices = new ArrayList<>();
        final int[] rowTop = new int[ROW], rowTop2 = new int[ROW], rowBottom = new int[ROW], rowBottom2 = new int[ROW];
    }

    // ------------------------------------------------------------------ analyse

    /**
     * @param px    pixels ARGB d'une version réduite de la tuile (la moitié de sa taille suffit)
     * @param scale taille réduite / taille réelle (0,5 pour une demi-taille)
     */
    public static Tile analyze(int[] px, int w, int h, float scale) {
        int[] lum = new int[w * h];
        for (int i = 0; i < lum.length; i++) lum[i] = luminance(px[i]);
        float[] score = new float[h];
        float[] slope = new float[h];
        int[] xs = new int[(w + 1) / 2];
        for (int i = 0; i < xs.length; i++) xs[i] = i * 2;
        int[] off = new int[xs.length];
        for (int k = 0; k < SLOPES; k++) {
            float s = -MAX_SLOPE + 2 * MAX_SLOPE * k / (SLOPES - 1);
            for (int i = 0; i < xs.length; i++) off[i] = Math.round(s * (xs[i] - w / 2f));
            for (int y = 0; y < h; y++) {
                int valid = 0, dark = 0, bright = 0;
                for (int i = 0; i < xs.length; i++) {
                    int yy = y + off[i];
                    if (yy < 0 || yy >= h) continue;
                    valid++;
                    int l = lum[yy * w + xs[i]];
                    if (l < DARK) dark++;
                    else if (l > BRIGHT) bright++;
                }
                if (valid < 0.95f * xs.length) continue;   // droite qui sort de l'image
                float sc = Math.max(dark, bright) / (float) valid;
                if (sc > score[y] || (sc == score[y] && Math.abs(s) < Math.abs(slope[y]))) {
                    score[y] = sc;
                    slope[y] = s;
                }
            }
        }

        Tile t = new Tile();
        t.gutterTop = h >= 3 && score[0] >= LINE && score[1] >= LINE && score[2] >= LINE;
        t.gutterBottom = h >= 3 && score[h - 1] >= LINE && score[h - 2] >= LINE && score[h - 3] >= LINE;

        int fullW = Math.round(w / scale), fullH = Math.round(h / scale);
        int edge = Math.round(0.06f * w);
        float minSlice = MIN_SLICE * fullW;
        float last = 0;
        int y = 0;
        while (y < h) {
            if (score[y] < LINE) {
                y++;
                continue;
            }
            int a = y;
            while (y < h && score[y] >= LINE) y++;
            int b = y - 1;
            if (b - a + 1 < 2 || a <= edge || b >= h - 1 - edge) continue;   // trop fine, ou bord de tuile
            // dans la bande : la droite la plus nette, la plus horizontale, la plus centrale
            int best = a;
            float center = (a + b) / 2f;
            for (int k = a; k <= b; k++) {
                boolean better = score[k] > score[best]
                        || (score[k] == score[best] && Math.abs(slope[k]) < Math.abs(slope[best]))
                        || (score[k] == score[best] && Math.abs(slope[k]) == Math.abs(slope[best])
                        && Math.abs(k - center) < Math.abs(best - center));
                if (better) best = k;
            }
            // une gouttière fine doit être franche : sinon c'est plutôt l'ombre d'un décor ou l'intérieur
            // d'une fenêtre sombre traversée par ses bords lumineux
            if ((b - a + 1) / scale < THIN && score[best] < THIN_LINE) continue;
            // franchement sombre (ou claire) : pas un dégradé de ciel qui frôle le seuil
            int mean = lineMean(lum, w, h, best, slope[best]);
            if (mean > DARK - 10 && mean < BRIGHT + 8) continue;
            // une large bande sombre qui n'est pas noire, c'est un fond (nuit, ciel), pas une gouttière
            if ((b - a + 1) / scale >= THICK && mean > 25 && mean < 235) continue;
            Cut c = new Cut(best / scale, slope[best], lineColor(px, w, h, best, slope[best]));
            if (c.min(fullW) <= 0 || c.max(fullW) >= fullH) continue;
            if (c.y - last < minSlice || fullH - c.y < minSlice) continue;   // pas de lamelle
            t.cuts.add(c);
            last = c.y;
        }

        // bords et accent de chaque morceau
        for (int i = 0; i <= t.cuts.size(); i++) {
            Cut above = i == 0 ? null : t.cuts.get(i - 1);
            Cut below = i == t.cuts.size() ? null : t.cuts.get(i);
            Slice s = new Slice();
            sampleEdge(px, w, h, above != null ? above.y * scale + 4 : 2, above != null ? above.s : 0, s.top);
            sampleEdge(px, w, h, below != null ? below.y * scale - 4 : h - 3, below != null ? below.s : 0, s.bottom);
            int y0 = above == null ? 0 : Math.round(above.max(fullW) * scale);
            int y1 = below == null ? h : Math.round(below.min(fullW) * scale);
            s.accent = accent(px, w, Math.max(0, y0), Math.min(h, Math.max(y0 + 1, y1)));
            t.slices.add(s);
        }
        sampleEdge(px, w, h, 0, 0, t.rowTop);
        sampleEdge(px, w, h, Math.min(h - 1, 3), 0, t.rowTop2);
        sampleEdge(px, w, h, h - 1, 0, t.rowBottom);
        sampleEdge(px, w, h, Math.max(0, h - 4), 0, t.rowBottom2);
        return t;
    }

    /**
     * Une transition entre la fin d'une tuile et le début de la suivante ? Non si une bulle ou le dessin
     * continuent de l'une à l'autre ; oui s'il y a une gouttière, ou si la scène change nettement.
     */
    public static boolean transitionBetween(Tile a, Tile b) {
        if (a == null || b == null) return false;
        int run = 0;
        for (int i = 0; i < ROW; i++) {   // bulle coupée en deux : blanc des deux côtés au même endroit
            boolean white = luminance(a.rowBottom[i]) > 225 && luminance(b.rowTop[i]) > 225;
            run = white ? run + 1 : 0;
            if (run >= 2) return false;
        }
        if (a.gutterBottom || b.gutterTop) return true;
        float cross = diff(a.rowBottom, b.rowTop);
        float inside = (diff(a.rowBottom, a.rowBottom2) + diff(b.rowTop, b.rowTop2)) / 2f;
        return cross / Math.max(1f, inside) >= 4f;
    }

    /** Écart de couleur entre la fin d'un morceau et le début du suivant, de 0 (même ambiance) à 1. */
    public static float change(Slice above, Slice below) {
        if (above == null || below == null) return 0.5f;
        int a = above.mean(true), b = below.mean(false);
        float d = (Math.abs(r(a) - r(b)) + Math.abs(g(a) - g(b)) + Math.abs(bl(a) - bl(b))) / 3f;
        return Math.min(1f, d / 90f);
    }

    // ------------------------------------------------------------------ JSON

    public static String toJson(List<Tile> tiles) {
        try {
            JSONObject root = new JSONObject();
            root.put("v", VERSION);
            JSONArray ta = new JSONArray();
            for (Tile t : tiles) {
                JSONObject o = new JSONObject();
                o.put("gt", t.gutterTop);
                o.put("gb", t.gutterBottom);
                JSONArray cuts = new JSONArray();
                for (Cut c : t.cuts) {
                    cuts.put(new JSONArray().put(Math.round(c.y * 10) / 10.0).put(Math.round(c.s * 10000) / 10000.0)
                            .put(c.color));
                }
                o.put("c", cuts);
                o.put("r", ints(t.rowTop));
                o.put("r2", ints(t.rowTop2));
                o.put("b", ints(t.rowBottom));
                o.put("b2", ints(t.rowBottom2));
                JSONArray sl = new JSONArray();
                for (Slice s : t.slices) {
                    JSONArray a = new JSONArray().put(s.accent);
                    for (int v : s.top) a.put(v);
                    for (int v : s.bottom) a.put(v);
                    sl.put(a);
                }
                o.put("s", sl);
                ta.put(o);
            }
            root.put("t", ta);
            return root.toString();
        } catch (JSONException e) {
            return null;
        }
    }

    /** null si absent, illisible, d'une autre version ou d'un autre nombre de tuiles : à recalculer. */
    public static List<Tile> fromJson(String json, int tileCount) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(json);
            if (root.optInt("v") != VERSION) return null;
            JSONArray ta = root.getJSONArray("t");
            if (ta.length() != tileCount) return null;
            List<Tile> out = new ArrayList<>();
            for (int i = 0; i < ta.length(); i++) {
                JSONObject o = ta.getJSONObject(i);
                Tile t = new Tile();
                t.gutterTop = o.optBoolean("gt");
                t.gutterBottom = o.optBoolean("gb");
                JSONArray cuts = o.getJSONArray("c");
                for (int k = 0; k < cuts.length(); k++) {
                    JSONArray c = cuts.getJSONArray(k);
                    t.cuts.add(new Cut((float) c.getDouble(0), (float) c.getDouble(1), c.getInt(2)));
                }
                read(o.getJSONArray("r"), t.rowTop);
                read(o.getJSONArray("r2"), t.rowTop2);
                read(o.getJSONArray("b"), t.rowBottom);
                read(o.getJSONArray("b2"), t.rowBottom2);
                JSONArray sl = o.getJSONArray("s");
                for (int k = 0; k < sl.length(); k++) {
                    JSONArray a = sl.getJSONArray(k);
                    Slice s = new Slice();
                    s.accent = a.getInt(0);
                    for (int j = 0; j < EDGE; j++) {
                        s.top[j] = a.getInt(1 + j);
                        s.bottom[j] = a.getInt(1 + EDGE + j);
                    }
                    t.slices.add(s);
                }
                if (t.slices.size() != t.cuts.size() + 1) return null;
                out.add(t);
            }
            return out;
        } catch (JSONException e) {
            return null;
        }
    }

    private static JSONArray ints(int[] v) {
        JSONArray a = new JSONArray();
        for (int x : v) a.put(x);
        return a;
    }

    private static void read(JSONArray a, int[] into) throws JSONException {
        for (int i = 0; i < into.length && i < a.length(); i++) into[i] = a.getInt(i);
    }

    // ------------------------------------------------------------------ pixels

    static int luminance(int c) {
        return (r(c) * 77 + g(c) * 150 + bl(c) * 29) >> 8;
    }

    private static int r(int c) {
        return (c >> 16) & 0xFF;
    }

    private static int g(int c) {
        return (c >> 8) & 0xFF;
    }

    private static int bl(int c) {
        return c & 0xFF;
    }

    static int rgb(int r, int g, int b) {
        return 0xFF000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    static int average(int[] colors) {
        long r = 0, g = 0, b = 0;
        for (int c : colors) {
            r += r(c);
            g += g(c);
            b += bl(c);
        }
        int n = Math.max(1, colors.length);
        return rgb((int) (r / n), (int) (g / n), (int) (b / n));
    }

    private static float diff(int[] a, int[] b) {
        float sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += Math.abs(r(a[i]) - r(b[i])) + Math.abs(g(a[i]) - g(b[i])) + Math.abs(bl(a[i]) - bl(b[i]));
        }
        return sum / (3f * a.length);
    }

    /** Couleurs moyennes le long d'une droite (y au centre, pente s), en n tronçons. */
    private static void sampleEdge(int[] px, int w, int h, float yCenter, float s, int[] out) {
        int n = out.length;
        for (int k = 0; k < n; k++) {
            int x0 = k * w / n, x1 = Math.max(x0 + 1, (k + 1) * w / n);
            long r = 0, g = 0, b = 0;
            int cnt = 0;
            for (int x = x0; x < x1; x++) {
                int y = Math.round(yCenter + s * (x - w / 2f));
                if (y < 0 || y >= h) continue;
                int c = px[y * w + x];
                r += r(c);
                g += g(c);
                b += bl(c);
                cnt++;
            }
            out[k] = cnt == 0 ? 0xFF000000 : rgb((int) (r / cnt), (int) (g / cnt), (int) (b / cnt));
        }
    }

    private static int lineMean(int[] lum, int w, int h, int y, float s) {
        long sum = 0;
        int n = 0;
        for (int x = 0; x < w; x += 2) {
            int yy = Math.round(y + s * (x - w / 2f));
            if (yy < 0 || yy >= h) continue;
            sum += lum[yy * w + x];
            n++;
        }
        return n == 0 ? 128 : (int) (sum / n);
    }

    private static int lineColor(int[] px, int w, int h, int y, float s) {
        int[] one = new int[1];
        sampleEdge(px, w, h, y, s, one);
        return one[0];
    }

    /** Couleur franche du morceau (pixels saturés et lumineux), 0 s'il n'y en a pas assez. */
    private static int accent(int[] px, int w, int y0, int y1) {
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int y = y0; y < y1; y += 3) {
            for (int x = 0; x < w; x += 3) {
                int c = px[y * w + x];
                int rr = r(c), gg = g(c), bb = bl(c);
                int max = Math.max(rr, Math.max(gg, bb)), min = Math.min(rr, Math.min(gg, bb));
                if (max < 110 || (max - min) * 255 < 110 * max) continue;   // HSV : valeur et saturation > 0,43
                r += rr;
                g += gg;
                b += bb;
                n++;
            }
        }
        return n < 20 ? 0 : rgb((int) (r / n), (int) (g / n), (int) (b / n));
    }
}
