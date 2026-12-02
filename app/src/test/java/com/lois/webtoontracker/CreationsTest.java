package com.lois.webtoontracker;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** « Mes créations » : import de 50 images, ordre, tuiles, reprise de lecture, réordonnancement, ZIP. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "fr-rFR-w412dp-h915dp-xhdpi")
public class CreationsTest {

    private Context ctx;
    private CreationsDb db;
    private File src;

    @Before
    public void setUp() throws Exception {
        ctx = ApplicationProvider.getApplicationContext();
        db = CreationFixtures.freshDb(ctx);
        src = new File(ctx.getCacheDir(), "src-" + System.nanoTime());
    }

    /** Rythme du lecteur : aéré (cases découpées, transitions) ou serré (planches telles qu'importées). */
    private void rhythm(boolean airy) {
        ctx.getSharedPreferences(CreationReaderActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(CreationReaderActivity.PREF_AIRY, airy).commit();
    }

    private long chapter() {
        long s = db.addSeries("Essai", "", "");
        return db.addChapter(s, "Chapitre 1");
    }

    private static boolean near(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) < 20 && Math.abs(Color.green(a) - Color.green(b)) < 20
                && Math.abs(Color.blue(a) - Color.blue(b)) < 20;
    }

    @Test
    public void fiftyImagesAreImportedInNaturalOrder() throws Exception {
        long ch = chapter();
        List<File> files = new ArrayList<>();
        for (int i = 1; i <= 50; i++) files.add(CreationFixtures.panel(src, "planche " + i + ".jpg", 800, 1280, i));
        Collections.shuffle(files, new Random(4));   // l'ordre du sélecteur ne compte pas
        int[] calls = {0};
        long t0 = System.nanoTime();
        int n = CreationImport.importAll(ctx, ch, CreationFixtures.sources(files), (done, total) -> calls[0]++);
        System.out.println("import de 50 planches : " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        assertEquals(50, n);
        assertEquals(50, calls[0]);
        List<CreationsDb.Page> pages = db.pages(ch);
        assertEquals(50, pages.size());
        for (int i = 0; i < 50; i++) {
            CreationsDb.Page p = pages.get(i);
            assertEquals("planche " + (i + 1) + ".jpg", p.name);    // planche 2 avant planche 10
            assertEquals(800, p.width);                              // déjà sous 1080 px : taille gardée
            assertArrayEquals(new int[]{1280}, p.tiles);
            File f = CreationsDb.tileFile(ctx, p.id, 0);
            assertTrue(f.isFile());
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
            assertTrue("contenu de la planche " + (i + 1), near(b.getPixel(20, 20), CreationFixtures.marker(i + 1)));
            b.recycle();
        }
    }

    @Test
    public void wideImagesShrinkAndLongStripsAreTiled() throws Exception {
        long ch = chapter();
        List<File> files = new ArrayList<>();
        files.add(CreationFixtures.panel(src, "a-large.jpg", 2000, 1000, 1));
        files.add(CreationFixtures.panel(src, "b-bande.jpg", 800, 6000, 2));
        files.add(CreationFixtures.panel(src, "c-bande-large.jpg", 1600, 5000, 3));
        assertEquals(3, CreationImport.importAll(ctx, ch, CreationFixtures.sources(files), null));
        List<CreationsDb.Page> pages = db.pages(ch);
        assertEquals(1080, pages.get(0).width);
        assertArrayEquals(new int[]{540}, pages.get(0).tiles);
        assertEquals(800, pages.get(1).width);
        assertArrayEquals(new int[]{2048, 2048, 1904}, pages.get(1).tiles);
        assertEquals(6000, pages.get(1).height);
        assertEquals(1080, pages.get(2).width);
        assertArrayEquals(new int[]{2048, 1327}, pages.get(2).tiles);
        for (CreationsDb.Page p : pages) {
            for (int t = 0; t < p.tiles.length; t++) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(CreationsDb.tileFile(ctx, p.id, t).getAbsolutePath(), o);
                assertEquals(p.width, o.outWidth);
                assertEquals(p.tiles[t], o.outHeight);
            }
        }
    }

    @Test
    public void unreadableFilesAreSkipped() throws Exception {
        long ch = chapter();
        List<File> files = new ArrayList<>();
        files.add(CreationFixtures.panel(src, "01.jpg", 600, 900, 1));
        File txt = new File(src, "02.txt");
        try (FileOutputStream out = new FileOutputStream(txt)) {
            out.write("pas une image".getBytes());
        }
        files.add(txt);
        files.add(CreationFixtures.panel(src, "03.jpg", 600, 900, 3));
        assertEquals(2, CreationImport.importAll(ctx, ch, CreationFixtures.sources(files), null));
        List<CreationsDb.Page> pages = db.pages(ch);
        assertEquals(2, pages.size());
        assertEquals("01.jpg", pages.get(0).name);
        assertEquals("03.jpg", pages.get(1).name);
    }

    @Test
    public void naturalOrder() {
        List<String> names = new ArrayList<>(List.of("page10.png", "Page2.png", "page1.png", "page 3.png",
                "chapitre1-010.jpg", "chapitre1-9.jpg", "Écran 2.jpg", "ecran 10.jpg"));
        names.sort(NaturalOrder.INSTANCE);
        assertEquals(List.of("chapitre1-9.jpg", "chapitre1-010.jpg", "Écran 2.jpg", "ecran 10.jpg", "page 3.png",
                "page1.png", "Page2.png", "page10.png"), names);
    }

    @Test
    public void orderAndProgressAreKept() throws Exception {
        long s = db.addSeries("Ordre", "", "");
        long c1 = db.addChapter(s, "Un"), c2 = db.addChapter(s, "Deux"), c3 = db.addChapter(s, "Trois");
        List<File> files = new ArrayList<>();
        for (int i = 1; i <= 5; i++) files.add(CreationFixtures.panel(src, i + ".jpg", 400, 600, i));
        CreationImport.importAll(ctx, c1, CreationFixtures.sources(files), null);

        List<Long> reversed = new ArrayList<>();
        for (CreationsDb.Page p : db.pages(c1)) reversed.add(0, p.id);
        db.orderPages(reversed);
        List<CreationsDb.Page> pages = db.pages(c1);
        assertEquals("5.jpg", pages.get(0).name);
        assertEquals("1.jpg", pages.get(4).name);

        db.orderChapters(List.of(c3, c1, c2));
        List<CreationsDb.Chapter> chs = db.chapters(s);
        assertEquals(c3, chs.get(0).id);
        assertEquals(c1, chs.get(1).id);

        assertEquals(c3, db.resumeChapter(s).id);   // rien lu : le premier de la liste
        db.saveProgress(c1, 3, -150, false);
        CreationsDb.Chapter ch = db.chapter(c1);
        assertTrue(ch.started());
        assertEquals(3, ch.readItem);
        assertEquals(-150, ch.readOffset);
        assertEquals(c1, db.series(s).lastChapter);
        assertEquals(c1, db.resumeChapter(s).id);
        db.saveProgress(c1, 4, 0, true);             // fini : on passe au suivant dans l'ordre
        assertFalse(db.chapter(c1).started());
        assertEquals(c2, db.resumeChapter(s).id);
    }

    @Test
    public void zipRoundTripCreatesACopy() throws Exception {
        long s = CreationFixtures.seedSeries(ctx, 4, 2);
        File strip = CreationFixtures.panel(src, "bande.jpg", 700, 5000, 9);
        long c2 = db.chapters(s).get(1).id;
        CreationImport.importAll(ctx, c2, CreationFixtures.sources(List.of(strip)), null);
        CreationImport.saveCover(ctx, s, () -> new java.io.FileInputStream(strip));

        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        CreationZip.export(ctx, s, zip);
        CreationZip.Result r = CreationZip.importZip(ctx, new ByteArrayInputStream(zip.toByteArray()),
                "Les Veilleurs du Phare.zip", -1, null);
        assertFalse(r.appended);
        long copy = r.seriesId;

        assertNotEquals(s, copy);
        CreationsDb.Series a = db.series(s), b = db.series(copy);
        assertEquals(a.title + " (copie)", b.title);
        assertEquals(a.author, b.author);
        assertEquals(a.summary, b.summary);
        assertTrue(b.hasCover);
        assertTrue(CreationsDb.coverFile(ctx, copy).isFile());
        assertEquals(2, db.characters(copy).size());
        assertEquals("Maëlle", db.characters(copy).get(1).name);
        List<CreationsDb.Chapter> ca = db.chapters(s), cb = db.chapters(copy);
        assertEquals(ca.size(), cb.size());
        for (int i = 0; i < ca.size(); i++) {
            assertEquals(ca.get(i).title, cb.get(i).title);
            List<CreationsDb.Page> pa = db.pages(ca.get(i).id), pb = db.pages(cb.get(i).id);
            assertEquals(pa.size(), pb.size());
            for (int j = 0; j < pa.size(); j++) {
                assertEquals(pa.get(j).name, pb.get(j).name);
                assertArrayEquals(pa.get(j).tiles, pb.get(j).tiles);
                for (int t = 0; t < pb.get(j).tiles.length; t++) {
                    assertTrue(CreationsDb.tileFile(ctx, pb.get(j).id, t).isFile());
                }
            }
        }
        assertEquals(7, db.series(s).pages);    // l'original n'a pas bougé
    }

    @Test
    public void zipWithoutReadableImagesIsRefused() throws Exception {
        java.util.Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
        entries.put("../../evil.jpg", new byte[]{1, 2, 3});   // jamais écrit à ce chemin, et illisible
        entries.put("notes.txt", "rien".getBytes());
        try {
            CreationZip.importZip(ctx, new ByteArrayInputStream(zipOf(entries)), "Archive.zip", -1, null);
            fail("aucune image lisible : refusé");
        } catch (IOException expected) {
            // attendu
        }
        assertTrue(db.series().isEmpty());   // la série créée pour l'occasion est retirée
        assertFalse(new File(ctx.getCacheDir().getParentFile(), "evil.jpg").exists());
        java.util.Map<String, byte[]> textOnly = new java.util.LinkedHashMap<>();
        textOnly.put("LISEZ-MOI.txt", "rien".getBytes());
        try {
            CreationZip.importZip(ctx, new ByteArrayInputStream(zipOf(textOnly)), "Archive.zip", -1, null);
            fail("aucune image : refusé");
        } catch (IOException expected) {
            assertEquals("Aucune image dans ce fichier", expected.getMessage());
        }
    }

    private static byte[] zipOf(java.util.Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            for (java.util.Map.Entry<String, byte[]> e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue());
                z.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private byte[] jpeg(int w, int h, int n) throws Exception {
        return java.nio.file.Files.readAllBytes(CreationFixtures.panel(src, "tmp-" + n + ".jpg", w, h, n).toPath());
    }

    private byte[] png(int w, int h, int n) throws Exception {
        Bitmap b = BitmapFactory.decodeFile(CreationFixtures.panel(src, "tmp-" + n + ".jpg", w, h, n).getAbsolutePath());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
        b.recycle();
        return out.toByteArray();
    }

    /** Le ZIP tel que fourni : six JPEG numérotés + un LISEZ-MOI, dans le désordre. */
    private byte[] chapterZip(String folder, int count, int first) throws Exception {
        java.util.Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
        entries.put(folder + "LISEZ-MOI.txt", "Importer dans l'ordre".getBytes());
        int[] heights = {1957, 1957, 1496, 1496, 1801, 1801};
        List<Integer> order = new ArrayList<>();
        for (int i = 1; i <= count; i++) order.add(i);
        Collections.shuffle(order, new Random(7));
        for (int i : order) {
            entries.put(String.format(java.util.Locale.ROOT, "%schapitre_01_planche_%02d.jpg", folder, i),
                    jpeg(1080, heights[(i - 1) % heights.length], first + i));
        }
        return zipOf(entries);
    }

    @Test
    public void plainZipOfImagesBecomesAChapter() throws Exception {
        int[] last = {0, 0};
        CreationZip.Result r = CreationZip.importZip(ctx, new ByteArrayInputStream(chapterZip("", 6, 0)),
                "Index_des_Cendres_Chapitre_01.zip", -1, (done, total) -> {
                    last[0] = done;
                    last[1] = total;
                });
        assertFalse(r.appended);
        assertEquals(1, r.chapters);
        assertEquals(6, r.pages);
        assertEquals(6, last[0]);
        assertEquals(6, last[1]);
        assertEquals("Index des Cendres", db.series(r.seriesId).title);
        List<CreationsDb.Chapter> chs = db.chapters(r.seriesId);
        assertEquals(1, chs.size());
        assertEquals("Chapitre 1", chs.get(0).title);
        List<CreationsDb.Page> pages = db.pages(chs.get(0).id);
        int[] heights = {1957, 1957, 1496, 1496, 1801, 1801};
        for (int i = 0; i < 6; i++) {
            assertEquals(String.format(java.util.Locale.ROOT, "chapitre_01_planche_%02d.jpg", i + 1), pages.get(i).name);
            assertEquals(1080, pages.get(i).width);
            assertArrayEquals(new int[]{heights[i]}, pages.get(i).tiles);
            Bitmap b = BitmapFactory.decodeFile(CreationsDb.tileFile(ctx, pages.get(i).id, 0).getAbsolutePath());
            assertTrue("contenu de la planche " + (i + 1), near(b.getPixel(20, 20), CreationFixtures.marker(i + 1)));
            b.recycle();
        }

        // Le chapitre 2, zippé depuis un dossier sur Mac : rangé dans la même série.
        java.util.Map<String, byte[]> second = new java.util.LinkedHashMap<>();
        second.put("Index_des_Cendres_Chapitre_02/p2.jpg", jpeg(1080, 1600, 12));
        second.put("Index_des_Cendres_Chapitre_02/p1.jpg", jpeg(1080, 1600, 11));
        second.put("__MACOSX/Index_des_Cendres_Chapitre_02/._p1.jpg", new byte[]{0, 5, 22, 7});
        CreationZip.Result r2 = CreationZip.importZip(ctx, new ByteArrayInputStream(zipOf(second)),
                "Index_des_Cendres_Chapitre_02.zip", -1, null);
        assertTrue(r2.appended);
        assertEquals(r.seriesId, r2.seriesId);
        assertEquals(1, db.series().size());
        chs = db.chapters(r.seriesId);
        assertEquals(2, chs.size());
        assertEquals("Chapitre 2", chs.get(1).title);
        List<CreationsDb.Page> p2 = db.pages(chs.get(1).id);
        assertEquals(2, p2.size());
        assertEquals("p1.jpg", p2.get(0).name);
    }

    @Test
    public void zipJoinsAnExistingSeriesWrittenDifferently() throws Exception {
        long mine = db.addSeries("L’Index des Cendres", "Loïs", "");
        CreationZip.Result r = CreationZip.importZip(ctx, new ByteArrayInputStream(chapterZip("", 2, 0)),
                "index_des_cendres_ch01.zip", -1, null);
        assertTrue(r.appended);
        assertEquals(mine, r.seriesId);
        assertEquals("Chapitre 1", db.chapters(mine).get(0).title);
    }

    @Test
    public void zipFoldersBecomeChaptersInNaturalOrder() throws Exception {
        java.util.Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
        entries.put("Mon webtoon/Chapitre 10/a.jpg", jpeg(900, 1300, 1));
        entries.put("Mon webtoon/Chapitre 2/b.png", png(1400, 2000, 2));
        entries.put("Mon webtoon/Chapitre 2/a.jpg", jpeg(900, 1300, 3));
        CreationZip.Result r = CreationZip.importZip(ctx, new ByteArrayInputStream(zipOf(entries)),
                "Mon webtoon.zip", -1, null);
        assertEquals("Mon webtoon", db.series(r.seriesId).title);
        List<CreationsDb.Chapter> chs = db.chapters(r.seriesId);
        assertEquals(2, chs.size());
        assertEquals("Chapitre 2", chs.get(0).title);
        assertEquals("Chapitre 10", chs.get(1).title);
        List<CreationsDb.Page> p = db.pages(chs.get(0).id);
        assertEquals("a.jpg", p.get(0).name);
        assertEquals("b.png", p.get(1).name);
        assertEquals(1080, p.get(1).width);                       // PNG de 1400 px ramené à 1080
        assertArrayEquals(new int[]{1543}, p.get(1).tiles);

        long target = db.addSeries("Autre série", "", "");
        CreationZip.Result t = CreationZip.importZip(ctx, new ByteArrayInputStream(chapterZip("", 1, 0)),
                "n'importe quoi.zip", target, null);
        assertEquals(target, t.seriesId);                         // choisi depuis la série : rangé dedans
        assertEquals("Chapitre 1", db.chapters(target).get(0).title);
    }

    @Test
    public void deletingASeriesRemovesItsFiles() throws Exception {
        long s = CreationFixtures.seedSeries(ctx, 3, 1);
        List<File> files = new ArrayList<>();
        for (CreationsDb.Chapter ch : db.chapters(s)) {
            for (CreationsDb.Page p : db.pages(ch.id)) files.add(CreationsDb.tileFile(ctx, p.id, 0));
        }
        assertEquals(4, files.size());
        db.deleteSeries(ctx, s);
        for (File f : files) assertFalse(f.exists());
        assertTrue(db.series().isEmpty());
    }

    @Test
    public void readerResumesWhereYouStopped() throws Exception {
        rhythm(false);   // planches serrées : une case de la liste = une tuile
        long s = CreationFixtures.seedSeries(ctx, 12, 2);
        long ch = db.chapters(s).get(0).id;
        Intent open = new Intent(ctx, CreationReaderActivity.class)
                .putExtra(CreationReaderActivity.EXTRA_CHAPTER, ch).putExtra(CreationReaderActivity.EXTRA_PAGE, -1);

        ActivityController<CreationReaderActivity> first = Robolectric.buildActivity(CreationReaderActivity.class, open).setup();
        Shots.idle(400);
        RecyclerView list = first.get().findViewById(R.id.rdList);
        assertNotNull(list.getAdapter());
        assertEquals(13, list.getAdapter().getItemCount());   // 12 planches + fin du chapitre
        list.scrollBy(0, 5000);
        Shots.idle(200);
        int item = ((LinearLayoutManager) list.getLayoutManager()).findFirstVisibleItemPosition();
        assertTrue("on a défilé", item > 0);
        first.pause().stop().destroy();
        for (int i = 0; i < 50 && !db.chapter(ch).started(); i++) Thread.sleep(40);   // écrit sur un fil à part
        assertEquals(item, db.chapter(ch).readItem);

        ActivityController<CreationReaderActivity> again = Robolectric.buildActivity(CreationReaderActivity.class, open).setup();
        Shots.idle(400);
        RecyclerView list2 = again.get().findViewById(R.id.rdList);
        assertEquals(item, ((LinearLayoutManager) list2.getLayoutManager()).findFirstVisibleItemPosition());
        again.pause().stop().destroy();
    }

    @Test
    public void readerChainsIntoTheNextChapter() throws Exception {
        rhythm(false);
        long s = CreationFixtures.seedSeries(ctx, 3, 2);
        List<CreationsDb.Chapter> chs = db.chapters(s);
        Intent open = new Intent(ctx, CreationReaderActivity.class)
                .putExtra(CreationReaderActivity.EXTRA_CHAPTER, chs.get(0).id).putExtra(CreationReaderActivity.EXTRA_PAGE, 0);
        ActivityController<CreationReaderActivity> c = Robolectric.buildActivity(CreationReaderActivity.class, open).setup();
        Shots.idle(400);
        RecyclerView list = c.get().findViewById(R.id.rdList);
        LinearLayoutManager lm = (LinearLayoutManager) list.getLayoutManager();
        assertEquals(CreationReaderActivity.END, list.getAdapter().getItemViewType(3));   // 3 planches + fin du chapitre

        lm.scrollToPositionWithOffset(3, 0);   // la fin du chapitre 1 arrive : le chapitre 2 est accroché dessous
        Shots.idle(400);
        assertEquals(4 + 3, list.getAdapter().getItemCount());
        for (int i = 0; i < 50 && !db.chapter(chs.get(0).id).done; i++) Thread.sleep(40);
        assertTrue("chapitre 1 lu", db.chapter(chs.get(0).id).done);

        lm.scrollToPositionWithOffset(4, 0);   // première planche du chapitre 2
        Shots.idle(300);
        assertEquals(chs.get(1).title, ((android.widget.TextView) c.get().findViewById(R.id.rdChapter)).getText().toString());
        assertEquals("1 / 2", ((android.widget.TextView) c.get().findViewById(R.id.rdPage)).getText().toString());
        c.pause().stop().destroy();
        for (int i = 0; i < 50 && db.chapter(chs.get(1).id).readAt == 0; i++) Thread.sleep(40);
        assertEquals(chs.get(1).id, db.series(s).lastChapter);   // on rouvrira le chapitre 2
        assertFalse(db.chapter(chs.get(1).id).done);
    }

    @Test
    public void airyReaderCutsPanelsAndKeepsThePlace() throws Exception {
        rhythm(true);
        long s = CreationFixtures.seedComic(ctx, 3, 2);
        long ch = db.chapters(s).get(0).id;
        for (CreationsDb.Page p : db.pages(ch)) assertNotNull("découpage calculé à l'import", CreationLayouts.of(p));
        Intent open = new Intent(ctx, CreationReaderActivity.class)
                .putExtra(CreationReaderActivity.EXTRA_CHAPTER, ch).putExtra(CreationReaderActivity.EXTRA_PAGE, 0);
        ActivityController<CreationReaderActivity> c = Robolectric.buildActivity(CreationReaderActivity.class, open).setup();
        Shots.idle(600);
        RecyclerView list = c.get().findViewById(R.id.rdList);
        RecyclerView.Adapter<?> ad = list.getAdapter();
        int tiles = 0, gaps = 0, ends = 0;
        for (int i = 0; i < ad.getItemCount(); i++) {
            int k = ad.getItemViewType(i);
            if (k == CreationReaderActivity.TILE) tiles++;
            else if (k == CreationReaderActivity.GAP) gaps++;
            else ends++;
        }
        assertEquals("3 planches de 2 cases", 6, tiles);
        assertTrue("une transition dans chaque planche au moins", gaps >= 3);
        assertEquals(1, ends);
        assertEquals(CreationReaderActivity.TILE, ad.getItemViewType(0));
        assertEquals(CreationReaderActivity.GAP, ad.getItemViewType(1));
        assertEquals(CreationReaderActivity.TILE, ad.getItemViewType(2));

        list.scrollBy(0, 2600);
        Shots.idle(300);
        c.get().findViewById(R.id.rdRhythm).performClick();   // serré, au même endroit
        Shots.idle(600);
        assertEquals("3 planches entières puis la fin", CreationReaderActivity.END, list.getAdapter().getItemViewType(3));
        for (int i = 0; i < 3; i++) assertEquals(CreationReaderActivity.TILE, list.getAdapter().getItemViewType(i));
        for (int i = 0; i < 50 && !db.chapter(ch).started(); i++) Thread.sleep(40);
        int tile = db.chapter(ch).readItem;
        assertEquals("même tuile au sommet de l'écran", tile,
                ((LinearLayoutManager) list.getLayoutManager()).findFirstVisibleItemPosition());
        assertFalse(ctx.getSharedPreferences(CreationReaderActivity.PREFS, Context.MODE_PRIVATE)
                .getBoolean(CreationReaderActivity.PREF_AIRY, true));
        c.pause().stop().destroy();
    }
}
