package com.lois.webtoontracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Découpage des planches en cases : gouttières droites ou inclinées, bulles qui chevauchent, continuité. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34)
public class PanelLayoutTest {

    private File dir;

    @Before
    public void setUp() {
        Context ctx = ApplicationProvider.getApplicationContext();
        dir = new File(ctx.getCacheDir(), "layout-" + System.nanoTime());
    }

    private PanelLayout.Tile analyze(File f) {
        int[] size = new int[2];
        int[] px = CreationFixtures.pixels(f, size);
        return PanelLayout.analyze(px, size[0], size[1], 1f);
    }

    @Test
    public void straightGutterSplitsThePage() throws Exception {
        PanelLayout.Tile t = analyze(CreationFixtures.comicPage(dir, "a.jpg", 1080, 1800, 1, 880, 0f, false));
        assertEquals(1, t.cuts.size());
        assertEquals(880, t.cuts.get(0).y, 10);
        assertEquals(0f, t.cuts.get(0).s, 0.011f);
        assertEquals(2, t.slices.size());
        assertTrue("couleur de la gouttière sombre", PanelLayout.luminance(t.cuts.get(0).color) < 60);
    }

    @Test
    public void slantedGutterIsFollowed() throws Exception {
        PanelLayout.Tile t = analyze(CreationFixtures.comicPage(dir, "b.jpg", 1080, 1800, 2, 900, 0.06f, false));
        assertEquals(1, t.cuts.size());
        PanelLayout.Cut c = t.cuts.get(0);
        assertEquals(0.06f, c.s, 0.011f);
        assertEquals(900 - 0.06f * 540, c.at(0, 1080), 12);     // la ligne suit la gouttière d'un bord à l'autre
        assertEquals(900 + 0.06f * 540, c.at(1080, 1080), 12);
    }

    @Test
    public void bubbleOverTheGutterKeepsThePanelsTogether() throws Exception {
        PanelLayout.Tile t = analyze(CreationFixtures.comicPage(dir, "c.jpg", 1080, 1800, 3, 880, 0f, true));
        assertTrue(t.cuts.isEmpty());
        assertEquals(1, t.slices.size());
    }

    @Test
    public void fullBleedPanelIsLeftWhole() throws Exception {
        File f = CreationFixtures.panel(dir, "d.jpg", 800, 1280, 4);
        PanelLayout.Tile t = analyze(f);
        assertTrue(t.cuts.isEmpty());
        int[] size = new int[2];
        int[] px = CreationFixtures.pixels(f, size);
        StringBuilder rows = new StringBuilder();
        for (int y = size[1] - 3; y < size[1]; y++) {
            int dark = 0;
            for (int x = 0; x < size[0]; x++) if (PanelLayout.luminance(px[y * size[0] + x]) < 50) dark++;
            rows.append(y).append(':').append(dark * 100 / size[0]).append("% ");
        }
        assertTrue("toits noirs en bas : gouttière basse (" + rows + ")", t.gutterBottom);
    }

    @Test
    public void transitionsOnlyBetweenDifferentScenes() throws Exception {
        PanelLayout.Tile page = analyze(CreationFixtures.comicPage(dir, "e.jpg", 1080, 1800, 5, 880, 0f, false));
        PanelLayout.Tile other = analyze(CreationFixtures.comicPage(dir, "f.jpg", 1080, 1800, 9, 880, 0f, false));
        assertTrue("changement de scène", PanelLayout.transitionBetween(page, other));

        // une même image coupée en deux : le dessin continue d'une tuile à l'autre
        File whole = CreationFixtures.comicPage(dir, "g.jpg", 1080, 1800, 6, 600, 0f, false);
        int[] size = new int[2];
        int[] px = CreationFixtures.pixels(whole, size);
        int w = size[0], cut = 1300;
        int[] upper = new int[w * cut], lower = new int[w * (size[1] - cut)];
        System.arraycopy(px, 0, upper, 0, upper.length);
        System.arraycopy(px, w * cut, lower, 0, lower.length);
        PanelLayout.Tile a = PanelLayout.analyze(upper, w, cut, 1f);
        PanelLayout.Tile b = PanelLayout.analyze(lower, w, size[1] - cut, 1f);
        assertFalse("image continue : pas de transition", PanelLayout.transitionBetween(a, b));
    }

    @Test
    public void jsonRoundTrip() throws Exception {
        List<PanelLayout.Tile> tiles = new ArrayList<>();
        tiles.add(analyze(CreationFixtures.comicPage(dir, "h.jpg", 1080, 1800, 7, 880, 0.04f, false)));
        tiles.add(analyze(CreationFixtures.panel(dir, "i.jpg", 800, 1280, 8)));
        String json = PanelLayout.toJson(tiles);
        assertNotNull(json);
        List<PanelLayout.Tile> back = PanelLayout.fromJson(json, 2);
        assertNotNull(back);
        assertEquals(tiles.get(0).cuts.size(), back.get(0).cuts.size());
        assertEquals(tiles.get(0).cuts.get(0).y, back.get(0).cuts.get(0).y, 0.11f);
        assertEquals(tiles.get(0).cuts.get(0).s, back.get(0).cuts.get(0).s, 0.0002f);
        assertEquals(tiles.get(0).slices.get(1).accent, back.get(0).slices.get(1).accent);
        assertEquals(tiles.get(1).gutterBottom, back.get(1).gutterBottom);
        assertEquals(PanelLayout.transitionBetween(tiles.get(0), tiles.get(1)),
                PanelLayout.transitionBetween(back.get(0), back.get(1)));
        assertNull("autre nombre de tuiles : à recalculer", PanelLayout.fromJson(json, 3));
        assertNull(PanelLayout.fromJson("{\"v\":0,\"t\":[]}", 0));
    }
}
