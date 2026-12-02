package com.lois.webtoontracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.view.View;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

/**
 * Ouvre chaque écran avec des données d'essai, vérifie qu'il s'affiche sans erreur et l'enregistre en
 * PNG (build/shots) pour relire le rendu. Téléphone : 412 × 915 dp.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "fr-rFR-w412dp-h915dp-xhdpi")
public class UiShotsTest {

    private Context ctx;

    @Before
    public void setUp() throws Exception {
        ctx = Shots.prepare();
    }

    private MainActivity main() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        Shots.idle(2500);
        return a;
    }

    @Test
    public void home() throws Exception {
        MainActivity a = main();
        Shots.screen(a, "phone_home");
        Shots.page(a.findViewById(R.id.pageHome), "phone_home_full", 0xFF000000);
    }

    @Test
    public void library() throws Exception {
        MainActivity a = main();
        a.findViewById(R.id.navLibrary).performClick();
        Shots.idle(1500);
        Shots.screen(a, "phone_library");
        Shots.page(a.findViewById(R.id.pageLibrary), "phone_library_full", 0xFF000000);
    }

    @Test
    public void libraryLongPressLabelsAndFilters() throws Exception {
        MainActivity a = main();
        a.findViewById(R.id.navLibrary).performClick();
        Shots.idle(1500);
        androidx.recyclerview.widget.RecyclerView list = a.findViewById(R.id.seriesList);
        View first = list.getLayoutManager().findViewByPosition(2);   // une série sans label
        assertNotNull(first);
        String title = ((android.widget.TextView) first.findViewById(R.id.title)).getText().toString();
        first.performLongClick();
        Shots.idle(800);
        Dialog d = ShadowDialog.getLatestDialog();
        assertNotNull("panneau de l'appui long", d);
        com.google.android.material.chip.ChipGroup marks = d.findViewById(R.id.saMarks);
        assertEquals(Marks.ALL.size(), marks.getChildCount());
        Shots.dialog(d, a, "phone_library_longpress");
        marks.getChildAt(3).performClick();   // Trash
        Shots.idle(1200);
        DbHelper.Series s = null;
        for (DbHelper.Series x : DbHelper.get(ctx).getSeries()) if (x.title.equals(title)) s = x;
        assertEquals("trash", s.mark);
        Shots.screen(a, "phone_library_marked");

        com.google.android.material.chip.ChipGroup chips = a.findViewById(R.id.tagChips);
        com.google.android.material.chip.Chip top = null;
        for (int i = 0; i < chips.getChildCount(); i++) {
            com.google.android.material.chip.Chip c = (com.google.android.material.chip.Chip) chips.getChildAt(i);
            if ("Top".contentEquals(c.getText())) top = c;
        }
        assertNotNull("puce de filtre Top", top);
        top.performClick();
        Shots.idle(800);
        for (int i = 0; i < list.getAdapter().getItemCount(); i++) {
            View v = list.getLayoutManager().findViewByPosition(i);
            if (v != null) assertEquals("Top", ((android.widget.TextView) v.findViewById(R.id.markPill)).getText().toString());
        }
        Shots.screen(a, "phone_library_filter_top");
    }

    @Test
    public void discover() throws Exception {
        MainActivity a = main();
        a.findViewById(R.id.navDiscover).performClick();
        Shots.idle(6000);   // profil, « Pour toi » (cache), première page AniList (réseau de la CI)
        Shots.screen(a, "phone_discover");
    }

    @Test
    public void discoverSheet() throws Exception {
        MainActivity a = main();
        a.findViewById(R.id.navDiscover).performClick();
        Shots.idle(3000);
        org.json.JSONArray fy = new org.json.JSONArray(
                ctx.getSharedPreferences("discover", Context.MODE_PRIVATE).getString("for_you", "[]"));
        a.discoverPage().openMedia(Discover.Media.fromJson(fy.getJSONObject(2)));
        Shots.idle(6000);   // fiche AniList (réseau de la CI)
        Dialog d = ShadowDialog.getLatestDialog();
        assertNotNull("Fiche Découvrir", d);
        Shots.dialog(d, a, "phone_sheet");
    }

    /** Série en cours publiée sur WEBTOON (Tower of God) : le nombre de chapitres vient du flux officiel. */
    @Test
    public void discoverSheetWebtoon() throws Exception {
        org.json.JSONObject real = Fixtures.anilist(Fixtures.TITLES);
        org.json.JSONObject tog = real == null ? null : real.optJSONObject("a6");
        org.junit.Assume.assumeTrue("AniList injoignable", tog != null);
        MainActivity a = main();
        a.findViewById(R.id.navDiscover).performClick();
        Shots.idle(2000);
        Discover.Media m = new Discover.Media();
        m.id = tog.optInt("id");
        m.title = Fixtures.TITLES[6];
        m.cover = tog.optJSONObject("coverImage").optString("extraLarge");
        a.discoverPage().openMedia(m);
        Shots.idle(9000);   // fiche AniList puis flux WEBTOON (réseau de la CI)
        Dialog d = ShadowDialog.getLatestDialog();
        assertNotNull("Fiche Découvrir", d);
        Shots.dialog(d, a, "phone_sheet_webtoon");
    }

    @Test
    public void activity() throws Exception {
        MainActivity a = main();
        a.findViewById(R.id.navActivity).performClick();
        Shots.idle(1500);
        Shots.screen(a, "phone_activity");
        Shots.page(a.findViewById(R.id.pageActivity), "phone_activity_full", 0xFF000000);
    }

    @Test
    public void detail() throws Exception {
        Intent i = new Intent(ctx, DetailActivity.class).putExtra(DetailActivity.EXTRA_TITLE, Fixtures.TITLES[0]);
        DetailActivity d = Robolectric.buildActivity(DetailActivity.class, i).setup().get();
        Shots.idle(2500);
        Shots.screen(d, "phone_detail");
        View scroll = d.findViewById(R.id.dScroll);
        if (scroll != null) Shots.page(scroll, "phone_detail_full", 0xFF07060B);
        com.google.android.material.tabs.TabLayout tabs = d.findViewById(R.id.dTabs);
        tabs.getTabAt(1).select();   // Épisodes
        Shots.idle(1500);
        Shots.page(scroll, "phone_detail_episodes", 0xFF07060B);
        tabs.getTabAt(2).select();   // Mon suivi
        Shots.idle(1200);
        Shots.page(scroll, "phone_detail_tracking", 0xFF07060B);
    }

    @Test
    public void settings() throws Exception {
        MainActivity a = main();
        a.findViewById(R.id.settingsButton).performClick();
        Shots.idle(800);
        Dialog d = ShadowDialog.getLatestDialog();
        assertNotNull("Réglages", d);
        Shots.dialog(d, a, "phone_settings");
    }

    @Test
    public void updates() throws Exception {
        MainActivity a = main();
        a.findViewById(R.id.homeBell).performClick();
        Shots.idle(1000);
        Dialog d = ShadowDialog.getLatestDialog();
        assertNotNull("Nouveautés", d);
        Shots.dialog(d, a, "phone_updates");
    }
}
