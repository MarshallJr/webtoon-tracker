package com.lois.webtoontracker;

import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;
import androidx.work.testing.WorkManagerTestInitHelper;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

/** Captures des écrans de « Mes créations » (build/shots), avec une série d'essai dessinée par les tests. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "fr-rFR-w412dp-h915dp-xhdpi")
public class CreationShotsTest {

    private Context ctx;
    private long series;

    @Before
    public void setUp() throws Exception {
        ctx = ApplicationProvider.getApplicationContext();
        Shots.OUT.mkdirs();
        try {
            android.animation.ValueAnimator.class.getMethod("setDurationScale", float.class).invoke(null, 0f);
        } catch (Throwable ignored) {
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx);
        Shots.preloadFonts(ctx);
        CreationFixtures.freshDb(ctx);
        series = CreationFixtures.seedComic(ctx, 8, 3);   // planches de deux cases, puis cases pleines
        CreationsDb db = CreationsDb.get(ctx);
        long second = db.addSeries("Carnet de croquis", "", "");
        db.addChapter(second, "Chapitre 1");
        long first = db.chapters(series).get(0).id;
        db.saveProgress(first, 4, -300, false);   // lecture en cours
    }

    private <T extends Activity> T open(Class<T> cls, Intent intent) {
        T a = Robolectric.buildActivity(cls, intent).setup().get();
        Shots.idle(1500);
        return a;
    }

    @Test
    public void list() throws Exception {
        CreationsActivity a = open(CreationsActivity.class, new Intent(ctx, CreationsActivity.class));
        RecyclerView list = a.findViewById(R.id.crList);
        assertTrue(list.getAdapter().getItemCount() == 2);
        Shots.screen(a, "creations_list");
    }

    @Test
    public void series() throws Exception {
        CreationActivity a = open(CreationActivity.class, new Intent(ctx, CreationActivity.class)
                .putExtra(CreationActivity.EXTRA_SERIES, series));
        Shots.screen(a, "creations_series");
        Shots.page(a.findViewById(R.id.cScroll), "creations_series_full", 0xFF0B0A12);
    }

    @Test
    public void pages() throws Exception {
        long ch = CreationsDb.get(ctx).chapters(series).get(0).id;
        ChapterPagesActivity a = open(ChapterPagesActivity.class, new Intent(ctx, ChapterPagesActivity.class)
                .putExtra(ChapterPagesActivity.EXTRA_CHAPTER, ch));
        Shots.screen(a, "creations_pages");
    }

    @Test
    public void reader() throws Exception {
        long ch = CreationsDb.get(ctx).chapters(series).get(0).id;
        CreationReaderActivity a = open(CreationReaderActivity.class, new Intent(ctx, CreationReaderActivity.class)
                .putExtra(CreationReaderActivity.EXTRA_CHAPTER, ch).putExtra(CreationReaderActivity.EXTRA_PAGE, 2));
        Shots.screen(a, "creations_reader");
        RecyclerView list = a.findViewById(R.id.rdList);
        RecyclerView.Adapter<?> ad = list.getAdapter();
        int gap = -1;   // une transition au milieu de l'écran, entre deux cases
        for (int i = 4; i < ad.getItemCount() && gap < 0; i++) {
            if (ad.getItemViewType(i) == CreationReaderActivity.GAP) gap = i;
        }
        assertTrue("transitions entre les cases", gap > 0);
        ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(gap - 1,
                -Math.round(260 * a.getResources().getDisplayMetrics().density));
        Shots.idle(900);
        Shots.screen(a, "creations_reader_gap");
        int end = list.getAdapter().getItemCount() - 1;   // fin du chapitre 1, la fin de sa dernière planche au-dessus
        ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(end,
                Math.round(140 * a.getResources().getDisplayMetrics().density));
        Shots.idle(800);
        Shots.screen(a, "creations_reader_end");
        assertTrue("chapitre 2 accroché", list.getAdapter().getItemCount() > end + 1);
        ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(end + 1, 0);
        Shots.idle(600);
        Shots.screen(a, "creations_reader_next");
    }
}
