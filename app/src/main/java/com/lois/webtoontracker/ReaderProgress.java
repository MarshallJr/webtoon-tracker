package com.lois.webtoontracker;

import android.content.Context;
import android.content.SharedPreferences;

/** Où tu en es dans les chapitres en ligne : tuile, ligne, lu ; rangé sous la clé du chapitre. */
final class ReaderProgress {

    private ReaderProgress() {
    }

    private static final String PREFS = "reader_progress";

    static void save(Context ctx, String key, int tile, int line, boolean done) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean wasDone = p.getString(key, "").endsWith(",1");
        p.edit().putString(key, tile + "," + line + "," + (done || wasDone ? 1 : 0)).apply();
    }

    /** {tuile, ligne, lu (0/1)}, ou null. */
    static int[] load(Context ctx, String key) {
        String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null);
        if (s == null) return null;
        String[] parts = s.split(",");
        if (parts.length < 3) return null;
        try {
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
