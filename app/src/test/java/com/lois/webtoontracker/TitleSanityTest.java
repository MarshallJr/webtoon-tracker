package com.lois.webtoontracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** Titres incohérents : libellés d'interface, bouton du navigateur, titre de page, romanisation. */
public class TitleSanityTest {

    private static Detector.TextNode page(String t, int top) {
        return new Detector.TextNode(t, top, 0, true);
    }

    private static Detector.TextNode chrome(String t, int top) {
        return new Detector.TextNode(t, top, 0, false);
    }

    @Test
    public void interfaceLabelsAreNotTitles() {
        for (String s : new String[]{"Previous chapter", "Next Chapter", "Chapitre précédent", "Chapitre suivant",
                "Activer/désactiver les boucliers Brave", "Brave Shields", "Liste des chapitres", "Back to top",
                "Report chapter", "Nouvel onglet", "« Previous", "Toggle reader mode", "Page 1 of 164",
                "Page 1 of 129", "12 / 129", "Page 3 sur 20", "Image 1 of 50", "Chapter 14 - Page 2", "Vol. 2", "P. 4/18"}) {
            assertTrue(s, TitleSanity.isJunk(s));
        }
        for (String s : new String[]{"The Rising of the Shield Hero", "Back to the Peak", "Next Life of the Saint",
                "Brave Hero", "Last Chapter of the Demon King", "Le Retour de la Secte du Mont Hua", "No. 6",
                "Solo Leveling: Ragnarok", "86 Eighty-Six", "The 100th Regression of the Max-Level Player", "Page Turner"}) {
            assertFalse(s, TitleSanity.isJunk(s));
        }
    }

    @Test
    public void browserButtonsAreIgnored() {
        List<Detector.TextNode> nodes = Arrays.asList(
                chrome("https://onisaga.com/read/91827/14", 60),
                chrome("Activer/désactiver les boucliers Brave", 60),
                page("Previous chapter", 300),
                page("Onisaga", 330),
                page("The Return of the Disaster-Class Hero", 420),
                page("Chapter 14", 470));
        Detector.Result r = Detector.detect("com.brave.browser", nodes, 2400);
        assertNotNull(r);
        assertEquals("The Return of the Disaster-Class Hero", r.title);
        assertEquals(14.0, r.chapter, 0.0);
        assertNull(Detector.detect("com.android.chrome", Arrays.asList(page("https://onisaga.com/read/91827/14", 60),
                page("Previous chapter", 300), page("Chapter 14", 470), page("Next chapter", 500)), 2400));
    }

    /** Liseuse : le compteur de pages n'est pas le titre ; une nouvelle série par chapitre, c'est fini. */
    @Test
    public void pageCounterIsNotATitle() {
        List<Detector.TextNode> withTitle = Arrays.asList(
                page("Page 1 of 164", 80), page("Solo Leveling: Ragnarok", 120), page("Chapter 15", 160));
        Detector.Result r = Detector.detect("com.some.reader", withTitle, 2400);
        assertNotNull(r);
        assertEquals("Solo Leveling: Ragnarok", r.title);
        assertNull(Detector.detect("com.some.reader",
                Arrays.asList(page("Page 1 of 164", 80), page("Chapter 15", 160)), 2400));
    }

    @Test
    public void pageTitleGivesTheSeries() {
        assertEquals("The Return of the Disaster-Class Hero",
                TitleSanity.fromPageTitle("The Return of the Disaster-Class Hero Chapter 14 - Onisaga", "onisaga.com"));
        assertEquals("Solo Leveling", TitleSanity.fromPageTitle("Read Solo Leveling Chapter 120 Online | MangaSite", "mangasite.net"));
        assertEquals("Eleceed", Repair.pageName("<meta property=\"og:title\" content=\"Eleceed - Chapter 300 | Site\"/>", "site.com"));
        assertNull(TitleSanity.fromPageTitle("Onisaga - Read Manga Online Free", "onisaga.com"));
    }

    @Test
    public void romanizationGivesWayToEnglish() {
        String romaji = "Yeokdaegeum Cheonjae Ranker-ui Gwihwan";
        assertTrue(TitleSanity.isRomanization(romaji, romaji, null));
        assertEquals("The Return of the Genius Ranker", TitleSanity.englishName(null, romaji,
                Arrays.asList("역대급 천재 랭커의 귀환", "The Return of the Genius Ranker")));
        assertFalse(TitleSanity.isRomanization("Solo Leveling", "Na Honjaman Level Up", "Solo Leveling"));
        assertNull(TitleSanity.englishName(null, "Na Honjaman Level Up", Arrays.asList("나 혼자만 레벨업")));
    }
}
