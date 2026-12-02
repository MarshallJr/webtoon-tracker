package com.lois.webtoontracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Labels de la bibliothèque : stockage, valeurs inconnues, fusion de doublons, sauvegarde. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MarksTest {

    private final Context ctx = ApplicationProvider.getApplicationContext();

    private DbHelper.Series series(String title) {
        for (DbHelper.Series s : DbHelper.get(ctx).getSeries()) if (s.title.equalsIgnoreCase(title)) return s;
        return null;
    }

    @Test
    public void markIsStoredReplacedAndRemoved() {
        DbHelper db = DbHelper.get(ctx);
        db.insertRead("Label Un", 3, System.currentTimeMillis(), "test", null);
        assertNull(series("Label Un").mark);
        db.setMark("Label Un", "top");
        assertEquals("top", series("Label Un").mark);
        db.setMark("Label Un", "alire");
        assertEquals("un seul label", "alire", series("Label Un").mark);
        db.setMark("Label Un", "inconnu");
        assertNull("clé inconnue : aucun label", series("Label Un").mark);
        db.setMark("Label Un", "bien");
        db.setMark("Label Un", null);
        assertNull(series("Label Un").mark);
    }

    @Test
    public void everyMarkHasALabelAndADistinctColor() {
        java.util.Set<Integer> colors = new java.util.HashSet<>();
        for (Marks.Mark m : Marks.ALL) {
            assertTrue(m.label.length() > 0);
            assertTrue(colors.add(m.color));
            assertEquals(m.key, Marks.clean(m.key));
        }
        assertEquals("Trash", Marks.of("trash").label);
        assertEquals("À lire", Marks.of("alire").label);
    }

    @Test
    public void mergingDuplicatesKeepsTheMark() {
        DbHelper db = DbHelper.get(ctx);
        long now = System.currentTimeMillis();
        db.insertRead("Doublon A", 1, now, "test", null);
        db.insertRead("Doublon B", 2, now, "test", null);
        db.setMark("Doublon A", "bof");
        db.mergeSeries("Doublon A", "Doublon B");
        assertEquals("bof", series("Doublon B").mark);
    }

    @Test
    public void backupCarriesTheMark() throws Exception {
        DbHelper db = DbHelper.get(ctx);
        db.insertRead("Sauvegarde", 7, System.currentTimeMillis(), "test", null);
        db.setMark("Sauvegarde", "trash");
        String json = BackupManager.toJson(ctx);
        assertTrue(json.matches("(?s).*\"mark\"\\s*:\\s*\"trash\".*"));
        db.deleteSeries("Sauvegarde");
        assertNull(series("Sauvegarde"));
        File f = new File(ctx.getCacheDir(), "sauvegarde.json");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        }
        BackupManager.restore(ctx, Uri.fromFile(f));
        assertEquals("trash", series("Sauvegarde").mark);
    }
}
