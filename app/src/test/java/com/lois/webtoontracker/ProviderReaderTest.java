package com.lois.webtoontracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;
import androidx.work.testing.WorkManagerTestInitHelper;

import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.ChapterProvider;
import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.LicenseMetadata;
import com.lois.webtoontracker.reading.PageRef;
import com.lois.webtoontracker.reading.ProviderException;
import com.lois.webtoontracker.reading.ProviderRegistry;
import com.lois.webtoontracker.reading.ReaderProvider;
import com.lois.webtoontracker.reading.SeriesRef;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Lecteur et écrans des sources en ligne, avec une source d'essai locale : deux épisodes sous licence
 * libre, un chapitre non vérifié, un chapitre sur plateforme officielle. Captures dans build/shots.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "fr-rFR-w412dp-h915dp-xhdpi")
public class ProviderReaderTest {

    static final String ID = "essai";
    private Context ctx;
    private Fake fake;

    /** Source d'essai : pages dessinées par les tests, « téléchargées » depuis le disque. */
    static final class Fake implements CatalogProvider, ChapterProvider, ReaderProvider {
        final List<File> pages = new ArrayList<>();
        int downloads;

        public String id() {
            return ID;
        }

        public String name() {
            return "Source d'essai";
        }

        public List<SeriesRef> search(String q, int o) {
            return Collections.singletonList(series("s"));
        }

        public SeriesRef series(String s) {
            SeriesRef r = new SeriesRef(ID, "s", "Les Veilleurs du Phare");
            r.author = "Autrice d'essai";
            r.description = "Une série libre d'essai, lue dans l'appli.";
            r.license = LicenseMetadata.openLicense("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/").build();
            return r;
        }

        static LicenseMetadata free() {
            return LicenseMetadata.openLicense("CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/")
                    .source("Source d'essai", "https://example.org").note("Pages découpées pour la lecture verticale")
                    .credit("Dessin et scénario", "Autrice d'essai", "https://example.org/autrice")
                    .credit("Traduction", "Équipe d'essai", "https://example.org/credits").build();
        }

        public List<ChapterRef> chapters(String s, String lang) {
            List<ChapterRef> out = new ArrayList<>();
            for (int i = 1; i <= 2; i++) {
                ChapterRef c = new ChapterRef(ID, s, "a" + i, free());
                c.number = String.valueOf(i);
                c.title = i == 1 ? "La lanterne" : "Marée basse";
                c.language = "fr";
                c.pages = pages.size();
                out.add(c);
            }
            ChapterRef u = new ChapterRef(ID, s, "u1", LicenseMetadata.unverified("Traduction non officielle").build());
            u.number = "3";
            out.add(u);
            ChapterRef r = new ChapterRef(ID, s, "r1", LicenseMetadata.officialPlatform("WEBTOON",
                    "https://www.webtoons.com/fr/").build());
            r.number = "4";
            out.add(r);
            return out;
        }

        public List<PageRef> pages(ChapterRef ch) {
            List<PageRef> out = new ArrayList<>();
            for (int i = 0; i < pages.size(); i++) out.add(new PageRef(i, pages.get(i).getAbsolutePath(), 0));
            return out;
        }

        public void download(PageRef page, File dest) throws ProviderException {
            try {
                downloads++;
                Files.copy(new File(page.url).toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                throw new ProviderException("copie", e);
            }
        }
    }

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
        ctx.getSharedPreferences(CreationReaderActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(CreationReaderActivity.PREF_AIRY, true).commit();
        ctx.getSharedPreferences("reader_progress", Context.MODE_PRIVATE).edit().clear().commit();
        File cache = new File(ctx.getCacheDir(), "reader");
        deleteTree(cache);
        fake = new Fake();
        File dir = new File(ctx.getCacheDir(), "essai-pages");
        for (int i = 1; i <= 3; i++) {
            fake.pages.add(CreationFixtures.comicPage(dir, "p" + i + ".jpg", 1080, 1800, i + 3, 860, i == 2 ? 0.05f : 0f, false));
        }
        ReadingRulesStore.setForTests(ReadingProvidersTest.rules(null));
        ReadingProviders.setForTests(new ProviderRegistry().register(fake)
                .register(new MangaDexProvider(ctx, ProviderReaderTest::mangadex)));
        ReadHereActivity.clearCache(ctx);
    }

    @After
    public void tearDown() {
        ReadingProviders.setForTests(null);
    }

    static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    static final String MANGA_LIST = "{\"result\":\"ok\",\"data\":[" + manga(1, "Sally Sinclair") + "," + manga(2, "Winter Moon")
            + "," + manga(3, "Everywhere & Nowhere") + "],\"total\":3}";

    /** MangaDex d'essai : notes, chapitres des éditeurs validés, sinon la liste des séries. */
    static String mangadex(String url) {
        if (url.contains("/statistics/manga")) {
            return "{\"result\":\"ok\",\"statistics\":{\"" + ReadingProvidersTest.uuid(1)
                    + "\":{\"rating\":{\"bayesian\":8.43}},\"" + ReadingProvidersTest.uuid(2)
                    + "\":{\"rating\":{\"bayesian\":null}}}}";
        }
        if (url.contains("/chapter?")) {
            return "{\"result\":\"ok\",\"total\":3,\"data\":[" + sweep(11, "1", 1) + "," + sweep(12, "2", 1) + ","
                    + sweep(13, "1", 2) + "]}";
        }
        return MANGA_LIST;
    }

    static String sweep(int id, String num, int manga) {
        return "{\"id\":\"" + ReadingProvidersTest.uuid(id) + "\",\"type\":\"chapter\",\"attributes\":{\"chapter\":\""
                + num + "\",\"translatedLanguage\":\"en\",\"pages\":12,\"externalUrl\":null},\"relationships\":["
                + "{\"id\":\"" + ReadingProvidersTest.uuid(manga) + "\",\"type\":\"manga\"},{\"id\":\""
                + ReadingProvidersTest.EDITOR + "\",\"type\":\"scanlation_group\",\"attributes\":{\"name\":"
                + "\"Merryweather Media\",\"official\":true,\"exLicensed\":false}}]}";
    }

    static String manga(int n, String title) {
        return "{\"id\":\"" + ReadingProvidersTest.uuid(n) + "\",\"type\":\"manga\",\"attributes\":{\"title\":{\"en\":\""
                + title + "\"},\"originalLanguage\":\"en\",\"status\":\"ongoing\",\"contentRating\":\"safe\","
                + "\"description\":{\"en\":\"Un webcomic original.\"},\"tags\":[],\"links\":{}},\"relationships\":[]}";
    }

    private ActivityController<CreationReaderActivity> openReader(String chapterId) {
        ActivityController<CreationReaderActivity> c = Robolectric.buildActivity(CreationReaderActivity.class,
                CreationReaderActivity.providerIntent(ctx, ID, "s", "Les Veilleurs du Phare", chapterId, "fr")).setup();
        for (int i = 0; i < 100; i++) {   // liste des chapitres, puis téléchargement et découpage
            Shots.idle(150);
            RecyclerView list = c.get().findViewById(R.id.rdList);
            if (c.get().isFinishing() || (list.getAdapter() != null && list.getAdapter().getItemCount() > 0)) break;
        }
        Shots.idle(400);
        return c;
    }

    @Test
    public void readerOpensWithCreditsAndEndsWithLicenseAndTakedown() throws Exception {
        ActivityController<CreationReaderActivity> c = openReader("a1");
        CreationReaderActivity a = c.get();
        assertFalse(a.isFinishing());
        RecyclerView list = a.findViewById(R.id.rdList);
        RecyclerView.Adapter<?> ad = list.getAdapter();
        assertEquals("les crédits ouvrent le chapitre", CreationReaderActivity.HEAD, ad.getItemViewType(0));
        assertEquals(CreationReaderActivity.TILE, ad.getItemViewType(1));
        assertTrue("les 3 pages téléchargées", fake.downloads >= 3);
        int tiles = 0, end = -1;
        for (int i = 0; i < ad.getItemCount(); i++) {
            if (ad.getItemViewType(i) == CreationReaderActivity.TILE) tiles++;
            if (ad.getItemViewType(i) == CreationReaderActivity.END && end < 0) end = i;
        }
        assertEquals("3 pages de deux cases", 6, tiles);
        assertEquals("Les Veilleurs du Phare", ((TextView) a.findViewById(R.id.rdSeries)).getText().toString());
        Shots.screen(a, "provider_reader_head");

        ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(end,
                Math.round(60 * a.getResources().getDisplayMetrics().density));
        Shots.idle(900);
        View endView = ((LinearLayoutManager) list.getLayoutManager()).findViewByPosition(end);
        assertNotNull(endView);
        assertEquals(View.VISIBLE, endView.findViewById(R.id.endCredits).getVisibility());
        String credits = ((TextView) endView.findViewById(R.id.endCreditsText)).getText().toString();
        assertTrue(credits, credits.contains("Dessin et scénario : Autrice d'essai"));
        assertTrue(credits, credits.contains("Pages découpées"));
        assertEquals("Licence CC BY 4.0", ((TextView) endView.findViewById(R.id.endLicense)).getText().toString());
        assertEquals(View.VISIBLE, endView.findViewById(R.id.endTakedown).getVisibility());
        Shots.screen(a, "provider_reader_end");

        for (int i = 0; i < 100 && list.getAdapter().getItemCount() <= end + 1; i++) Shots.idle(150);
        assertTrue("épisode 2 accroché après la fin", list.getAdapter().getItemCount() > end + 1);
        assertEquals(CreationReaderActivity.HEAD, list.getAdapter().getItemViewType(end + 1));
        c.pause().stop().destroy();
    }

    @Test
    public void unverifiedChapterIsNeverOpened() {
        ActivityController<CreationReaderActivity> c = openReader("u1");
        assertTrue("chapitre non vérifié : le lecteur se ferme", c.get().isFinishing());
        assertEquals("aucune page demandée", 0, fake.downloads);
    }

    @Test
    public void takedownPublishedLaterStopsReading() {
        ReadingRulesStore.setForTests(ReadingProvidersTest.rules("{\"provider\":\"" + ID + "\",\"chapter\":\"a1\"}"));
        ActivityController<CreationReaderActivity> c = openReader("a1");
        assertTrue(c.get().isFinishing());
        assertEquals(0, fake.downloads);
    }

    @Test
    public void seriesScreenShowsReadableElsewhereAndHidden() throws Exception {
        ActivityController<ProviderSeriesActivity> c = Robolectric.buildActivity(ProviderSeriesActivity.class,
                new android.content.Intent(ctx, ProviderSeriesActivity.class)
                        .putExtra(ProviderSeriesActivity.EXTRA_PROVIDER, ID)
                        .putExtra(ProviderSeriesActivity.EXTRA_SERIES, "s")
                        .putExtra(ProviderSeriesActivity.EXTRA_TITLE, "Les Veilleurs du Phare")).setup();
        Shots.idle(1500);
        ProviderSeriesActivity a = c.get();
        assertEquals(2, ((LinearLayout) a.findViewById(R.id.psChapters)).getChildCount());
        assertEquals(1, ((LinearLayout) a.findViewById(R.id.psElsewhere)).getChildCount());
        String hidden = ((TextView) a.findViewById(R.id.psHidden)).getText().toString();
        assertTrue(hidden, hidden.startsWith("1 chapitre n'est pas proposé"));
        assertEquals("Commencer la lecture", ((TextView) a.findViewById(R.id.psRead)).getText().toString());
        Shots.screen(a, "provider_series");
        c.pause().stop().destroy();
    }

    @Test
    public void readHereShowsAGridWithScoresAndChapterCounts() throws Exception {
        ActivityController<ReadHereActivity> c = Robolectric.buildActivity(ReadHereActivity.class,
                new android.content.Intent(ctx, ReadHereActivity.class)).setup();
        Shots.idle(2500);
        ReadHereActivity a = c.get();
        assertEquals("téléphone : 3 cartes par rangée", 3, a.columns());
        LinearLayout grid = a.findViewById(R.id.rhGrid);
        assertEquals("Pepper&Carrot + 3 séries = 2 rangées", 2, grid.getChildCount());
        LinearLayout row1 = (LinearLayout) grid.getChildAt(0);
        assertEquals(3, row1.getChildCount());
        assertEquals("Pepper&Carrot", text(row1.getChildAt(0), R.id.rcTitle));
        assertEquals("Libre", text(row1.getChildAt(0), R.id.rcBadge));
        View sally = row1.getChildAt(1);
        assertEquals("Sally Sinclair", text(sally, R.id.rcTitle));
        assertEquals("8,4", text(sally, R.id.rcScore));
        assertEquals("2 chapitres", text(sally, R.id.rcMeta));
        View winter = row1.getChildAt(2);
        assertEquals(View.GONE, winter.findViewById(R.id.rcScore).getVisibility());
        assertEquals("1 chapitre", text(winter, R.id.rcMeta));
        LinearLayout row2 = (LinearLayout) grid.getChildAt(1);
        assertEquals("1 carte + 2 places vides", 3, row2.getChildCount());
        assertEquals("pas encore compté : l'éditeur", "Merryweather Media", text(row2.getChildAt(0), R.id.rcMeta));
        Shots.screen(a, "read_here");
        c.pause().stop().destroy();
    }

    private static String text(View v, int id) {
        return ((TextView) v.findViewById(id)).getText().toString();
    }
}
