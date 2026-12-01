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
        long copy = CreationZip.importZip(ctx, new ByteArrayInputStream(zip.toByteArray()));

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
    public void foreignZipIsRefused() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            z.putNextEntry(new ZipEntry("../../evil.jpg"));
            z.write(new byte[]{1, 2, 3});
            z.closeEntry();
        }
        try {
            CreationZip.importZip(ctx, new ByteArrayInputStream(bytes.toByteArray()));
            fail("un ZIP sans creation.json doit être refusé");
        } catch (IOException expected) {
            // attendu
        }
        assertTrue(db.series().isEmpty());
        assertFalse(new File(ctx.getCacheDir().getParentFile(), "evil.jpg").exists());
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
}
