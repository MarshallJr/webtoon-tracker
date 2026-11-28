package com.lois.webtoontracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.work.testing.WorkManagerTestInitHelper;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/** Séries enregistrées sous un compteur de pages (« Page 1 of 129 ») : rangées dans la vraie série. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RepairTest {

    private Context ctx;
    private DbHelper db;
    private static final long H = 3600_000L;

    @Before
    public void setUp() throws Exception {
        ctx = ApplicationProvider.getApplicationContext();
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx);
        java.lang.reflect.Field f = DbHelper.class.getDeclaredField("instance");
        f.setAccessible(true);
        f.set(null, null);
        ctx.deleteDatabase("webtoons.db");
        db = DbHelper.get(ctx);
    }

    private List<String> titles() {
        List<String> out = new ArrayList<>();
        for (DbHelper.Series s : db.getSeries()) out.add(s.title);
        return out;
    }

    @Test
    public void pageCountersJoinTheSeriesReadJustBefore() {
        long now = System.currentTimeMillis();
        for (int ch = 5; ch <= 13; ch++) db.insertRead("Solo leveling ragnarok", ch, now - (20 - ch) * H / 4, "site.com");
        db.insertRead("Page 1 of 129", 14, now - 2 * H, "site.com");
        db.insertRead("Page 1 of 164", 15, now - H, "site.com");
        db.insertRead("The Devil Butler", 941, now - 20 * H, "app.reader");

        assertEquals(2, Repair.run(ctx));
        List<String> t = titles();
        assertEquals(t.toString(), 2, t.size());
        assertTrue(t.contains("Solo leveling ragnarok"));
        assertTrue(t.contains("The Devil Butler"));
        double last = 0;
        for (DbHelper.Series s : db.getSeries()) if (s.title.equals("Solo leveling ragnarok")) last = s.lastChapter;
        assertEquals(15.0, last, 0.0);
    }

    @Test
    public void ambiguousNeighboursAreLeftAlone() {
        long now = System.currentTimeMillis();
        db.insertRead("Solo leveling ragnarok", 13, now - 2 * H, "site.com");
        db.insertRead("Nano Machine", 12, now - 2 * H, "site.com");
        db.insertRead("Page 1 of 129", 14, now - H, "site.com");
        Repair.run(ctx);
        assertTrue(titles().contains("Page 1 of 129"));   // deux séries possibles : on ne devine pas
    }

    @Test
    public void otherSourceOrFarChaptersAreNotMerged() {
        long now = System.currentTimeMillis();
        db.insertRead("Solo leveling ragnarok", 13, now - 2 * H, "site.com");
        db.insertRead("Previous chapter", 14, now - H, "other.org");
        db.insertRead("Page 2 of 40", 90, now - H, "site.com");
        Repair.run(ctx);
        List<String> t = titles();
        assertTrue(t.contains("Previous chapter"));
        assertTrue(t.contains("Page 2 of 40"));
    }

    @Test
    public void urlGivesTheRealName() {
        long now = System.currentTimeMillis();
        db.insertRead("Previous chapter", 14, now - H, "onisaga.com",
                "https://onisaga.com/manga/the-return-of-the-disaster-class-hero/chapter-14");
        Repair.run(ctx);
        List<String> t = titles();
        assertEquals(t.toString(), 1, t.size());
        assertTrue(t.toString(), !t.get(0).equalsIgnoreCase("Previous chapter"));
    }
}
