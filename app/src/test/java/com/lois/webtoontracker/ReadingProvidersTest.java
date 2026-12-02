package com.lois.webtoontracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.ChapterProvider;
import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.LicenseMetadata;
import com.lois.webtoontracker.reading.PageRef;
import com.lois.webtoontracker.reading.ProviderException;
import com.lois.webtoontracker.reading.ProviderRegistry;
import com.lois.webtoontracker.reading.ReadingPolicy;
import com.lois.webtoontracker.reading.ReadingRules;
import com.lois.webtoontracker.reading.SeriesRef;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Droits, règles de lecture, retraits, et classement des chapitres MangaDex / Pepper&Carrot. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReadingProvidersTest {

    static final String EDITOR = "b4cda6fa-04a2-41be-86f9-0dc5b27dff80";        // validé
    static final String OTHER_OFFICIAL = "06a9fecb-b608-4f19-b93c-7caab06b7f44"; // official, pas validé
    static final String FANS = "11111111-2222-3333-4444-555555555555";
    static final String SERIES = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";

    static ReadingRules rules(String takedowns) {
        return ReadingRules.parse("{\"revision\":3,\"contact\":\"https://example.org/retrait\","
                + "\"mangadex\":{\"allowedGroups\":[{\"id\":\"" + EDITOR + "\",\"name\":\"Merryweather Media\"},"
                + "{\"id\":\"2fa874b2-87c8-4062-9daf-91a201459dc0\",\"name\":\"Vertical\"}]},"
                + "\"takedowns\":[" + (takedowns == null ? "" : takedowns) + "]}");
    }

    static JSONObject group(String id, String name, boolean official, boolean exLicensed) throws Exception {
        return new JSONObject().put("id", id).put("type", "scanlation_group").put("attributes",
                new JSONObject().put("name", name).put("official", official).put("exLicensed", exLicensed)
                        .put("website", "https://example.org/" + name.replace(' ', '-')));
    }

    static JSONObject chapter(String id, String num, String lang, int pages, String ext, JSONObject... groups)
            throws Exception {
        JSONArray rel = new JSONArray();
        for (JSONObject g : groups) rel.put(g);
        JSONObject a = new JSONObject().put("chapter", num).put("title", "Titre " + num).put("translatedLanguage", lang)
                .put("pages", pages).put("externalUrl", ext == null ? JSONObject.NULL : ext)
                .put("publishAt", "2024-05-10T15:20:00+00:00");
        return new JSONObject().put("id", id).put("type", "chapter").put("attributes", a).put("relationships", rel);
    }

    static String uuid(int n) {
        return String.format("%08d-0000-4000-8000-000000000000", n);
    }

    // ------------------------------------------------------------------ LicenseMetadata

    @Test
    public void modeFollowsTheLegalBasis() {
        assertEquals(LicenseMetadata.Mode.INTEGRATED, LicenseMetadata.openLicense("CC BY 4.0", null).build().mode());
        assertEquals(LicenseMetadata.Mode.INTEGRATED, LicenseMetadata.rightsHolder("Éditeur").build().mode());
        assertEquals(LicenseMetadata.Mode.INTEGRATED, LicenseMetadata.personal().build().mode());
        assertEquals(LicenseMetadata.Mode.REDIRECT,
                LicenseMetadata.officialPlatform("WEBTOON", "https://www.webtoons.com/fr/x").build().mode());
        assertEquals("une plateforme sans adresse ne redirige nulle part", LicenseMetadata.Mode.CATALOG_ONLY,
                LicenseMetadata.officialPlatform("WEBTOON", "javascript:alert(1)").build().mode());
        LicenseMetadata fan = LicenseMetadata.unverified("Traduction non officielle").build();
        assertEquals(LicenseMetadata.Mode.CATALOG_ONLY, fan.mode());
        assertFalse(fan.readableInApp());
        LicenseMetadata gone = LicenseMetadata.openLicense("CC BY 4.0", null).build().withdrawn("Demande de l'auteur");
        assertEquals(LicenseMetadata.Basis.WITHDRAWN, gone.basis);
        assertEquals(LicenseMetadata.Mode.CATALOG_ONLY, gone.mode());
    }

    @Test
    public void attributionListsCreditsLicenseAndSource() {
        LicenseMetadata m = PepperCarrotProvider.license("ep01_Potion-of-Flight", "fr").build();
        assertEquals("David Revoy · contributeurs de Pepper&Carrot · CC BY 4.0", m.attribution());
        assertTrue(m.credits.get(1).url.endsWith("/fr/webcomic/ep01_Potion-of-Flight__sources.html"));
    }

    // ------------------------------------------------------------------ registre

    @Test
    public void registryIndexesEachInterfaceUnderOneId() {
        ProviderRegistry r = new ProviderRegistry().register(new PepperCarrotProvider(url -> "[]"));
        assertNotNull(r.catalog(PepperCarrotProvider.ID));
        assertNotNull(r.chapters(PepperCarrotProvider.ID));
        assertNotNull(r.reader(PepperCarrotProvider.ID));
        assertNull("un catalogue seul n'a pas de lecteur", new ProviderRegistry().register(catalogOnly("x")).reader("x"));
        ProviderRegistry mixed = new ProviderRegistry().register(new Mixed());
        assertNotNull(mixed.catalog("a"));
        assertNotNull(mixed.chapters("a"));
        assertNull(mixed.reader("a"));
        try {
            new ProviderRegistry().register("pas une source");
            fail("objet quelconque accepté");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    private static CatalogProvider catalogOnly(String id) {
        return new CatalogProvider() {
            public String id() {
                return id;
            }

            public String name() {
                return id;
            }

            public List<SeriesRef> search(String q, int o) {
                return Collections.emptyList();
            }

            public SeriesRef series(String s) {
                return null;
            }
        };
    }

    private static final class Mixed implements CatalogProvider, ChapterProvider {
        public String id() {
            return "a";
        }

        public String name() {
            return "a";
        }

        public List<SeriesRef> search(String q, int o) {
            return null;
        }

        public SeriesRef series(String s) {
            return null;
        }

        public List<ChapterRef> chapters(String s, String l) {
            return null;
        }
    }

    // ------------------------------------------------------------------ règles et retraits

    @Test
    public void rulesParseAllowlistTakedownsAndKeepTheNewest() {
        ReadingRules r = rules("{\"provider\":\"mangadex\",\"group\":\"" + EDITOR + "\",\"reason\":\"Demande de l'éditeur\"},"
                + "{\"provider\":\"peppercarrot\",\"chapter\":\"ep02_Rainbow-potions\"},{\"provider\":\"x\"}");
        assertNotNull(r);
        assertEquals(3, r.revision);
        assertNotNull(r.allowedGroup(EDITOR));
        assertNull(r.allowedGroup(FANS));
        assertEquals(3, r.takedowns.size());
        assertNull(ReadingRules.parse("pas du json"));
        ReadingRules older = ReadingRules.parse("{\"revision\":1}");
        assertEquals(3, ReadingRules.newest(older, r).revision);
        assertEquals(3, ReadingRules.newest(r, older).revision);
        assertEquals(0, ReadingRules.newest(null, null).revision);

        ChapterRef c = new ChapterRef("x", "s", "1", LicenseMetadata.personal().build());
        assertNull("un retrait sans cible ne retire pas toute la source", r.takedownFor(c));
    }

    @Test
    public void bundledRulesAllowOnlyTheThreeValidatedPublishers() throws Exception {
        android.content.Context ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        ReadingRulesStore.setForTests(null);
        ReadingRules r = ReadingRulesStore.get(ctx);
        assertTrue(r.revision >= 1);
        assertEquals(3, r.mangadexGroups.size());
        assertNotNull(r.allowedGroup(EDITOR));
        assertNull("Bilibili Comics reste à valider", r.allowedGroup(OTHER_OFFICIAL));
        assertNotNull(r.contact);
        ReadingRulesStore.setForTests(rules(null));
    }

    @Test
    public void policyShowsReadableCountsHiddenAndAppliesTakedowns() throws Exception {
        ReadingRules base = rules(null);
        List<ChapterRef> list = new ArrayList<>();
        JSONObject ed = group(EDITOR, "Merryweather Media", true, false);
        list.add(MangaDexProvider.classify(SERIES, chapter(uuid(1), "1", "en", 20, null, ed), base));
        list.add(MangaDexProvider.classify(SERIES, chapter(uuid(2), "2", "en", 22, null, ed), base));
        list.add(MangaDexProvider.classify(SERIES, chapter(uuid(3), "3", "en", 0, "https://mangaplus.shueisha.co.jp/viewer/1",
                group(uuid(90), "MangaPlus", true, false)), base));
        list.add(MangaDexProvider.classify(SERIES, chapter(uuid(4), "3", "fr", 18, null, group(FANS, "Fans", false, false)), base));

        ReadingPolicy.View v = new ReadingPolicy(base).view(list);
        assertEquals(2, v.readable.size());
        assertEquals(1, v.redirectCount());
        assertEquals(1, v.unverified);
        assertEquals(0, v.withdrawn);

        ReadingPolicy withdrawn = new ReadingPolicy(rules("{\"provider\":\"mangadex\",\"chapter\":\"" + uuid(2)
                + "\",\"reason\":\"Demande de l'éditeur\"}"));
        ReadingPolicy.View w = withdrawn.view(list);
        assertEquals(1, w.readable.size());
        assertEquals(1, w.withdrawn);
        assertFalse(withdrawn.canRead(list.get(1)));
        assertEquals("Demande de l'éditeur", withdrawn.effective(list.get(1)).note);

        ReadingPolicy wholeGroup = new ReadingPolicy(rules("{\"provider\":\"mangadex\",\"group\":\"" + EDITOR + "\"}"));
        assertEquals(0, wholeGroup.view(list).readable.size());
    }

    // ------------------------------------------------------------------ MangaDex

    @Test
    public void mangadexReadsOnlyValidatedOfficialUploads() throws Exception {
        ReadingRules r = rules(null);
        JSONObject ed = group(EDITOR, "Merryweather Media", true, false);
        ChapterRef ok = MangaDexProvider.classify(SERIES, chapter(uuid(1), "1", "en", 20, null, ed), r);
        assertTrue(ok.license.readableInApp());
        assertEquals(LicenseMetadata.Basis.RIGHTS_HOLDER, ok.license.basis);
        assertEquals("crédits : l'éditeur puis MangaDex", "Merryweather Media", ok.license.credits.get(0).name);
        assertEquals("MangaDex", ok.license.credits.get(1).name);
        assertEquals(EDITOR, ok.extra.get("group"));
        assertEquals(20, ok.pages);
        assertTrue(ok.publishedAt > 0);

        ChapterRef notValidated = MangaDexProvider.classify(SERIES,
                chapter(uuid(2), "1", "en", 20, null, group(OTHER_OFFICIAL, "Bilibili Comics", true, false)), r);
        assertEquals(LicenseMetadata.Basis.UNVERIFIED, notValidated.license.basis);

        ChapterRef exLicensed = MangaDexProvider.classify(SERIES, chapter(uuid(3), "1", "en", 20, null,
                group("2fa874b2-87c8-4062-9daf-91a201459dc0", "Vertical", false, true)), r);
        assertFalse("ancienne licence, même dans la liste", exLicensed.license.readableInApp());

        ChapterRef mixed = MangaDexProvider.classify(SERIES, chapter(uuid(4), "1", "en", 20, null, ed,
                group(FANS, "Fans", false, false)), r);
        assertFalse("un groupe non officiel suffit à refuser", mixed.license.readableInApp());

        ChapterRef fans = MangaDexProvider.classify(SERIES, chapter(uuid(5), "1", "fr", 20, null, group(FANS, "Fans", false, false)), r);
        assertEquals(LicenseMetadata.Mode.CATALOG_ONLY, fans.license.mode());

        ChapterRef ext = MangaDexProvider.classify(SERIES, chapter(uuid(6), "1", "en", 0,
                "https://mangaplus.shueisha.co.jp/viewer/123", group(uuid(91), "MangaPlus", true, false)), r);
        assertEquals(LicenseMetadata.Mode.REDIRECT, ext.license.mode());
        assertEquals("https://mangaplus.shueisha.co.jp/viewer/123", ext.license.redirectUrl);

        JSONObject removed = chapter(uuid(7), "1", "en", 20, null, ed);
        removed.getJSONObject("attributes").put("isUnavailable", true);
        assertNull("retiré par MangaDex : rien", MangaDexProvider.classify(SERIES, removed, r));
        assertNull("sans pages ni lien : rien", MangaDexProvider.classify(SERIES, chapter(uuid(8), "1", "en", 0, null, ed), r));
        assertNull("identifiant invalide", MangaDexProvider.classify(SERIES, chapter("../x", "1", "en", 20, null, ed), r));
    }

    @Test
    public void mangadexPrefersTheReadersLanguageForTheSameChapter() throws Exception {
        ReadingRules r = rules(null);
        JSONObject ed = group(EDITOR, "Merryweather Media", true, false);
        List<ChapterRef> l = new ArrayList<>();
        l.add(MangaDexProvider.classify(SERIES, chapter(uuid(1), "1", "en", 20, null, ed), r));
        l.add(MangaDexProvider.classify(SERIES, chapter(uuid(2), "1", "fr", 20, null, ed), r));
        l.add(MangaDexProvider.classify(SERIES, chapter(uuid(3), "2", "en", 20, null, ed), r));
        l.add(MangaDexProvider.classify(SERIES, chapter(uuid(4), "2", "en", 20, null,
                group("2fa874b2-87c8-4062-9daf-91a201459dc0", "Deuxième éditeur", true, false)), r));
        List<ChapterRef> out = MangaDexProvider.preferLanguage(l, "fr");
        assertEquals("un exemplaire par chapitre", 2, out.size());
        assertEquals("fr", out.get(0).language);
        assertEquals("en", out.get(1).language);
        assertEquals("le premier éditeur", uuid(3), out.get(1).id);
    }

    @Test
    public void mangadexPagesComeFromAtHomeAndExpire() throws Exception {
        ReadingRulesStore.setForTests(rules(null));
        String atHome = "{\"result\":\"ok\",\"baseUrl\":\"https://abc.mangadex.network:443/token\","
                + "\"chapter\":{\"hash\":\"h123\",\"data\":[\"1.png\",\"2.png\"],\"dataSaver\":[\"1.jpg\",\"2.jpg\"]}}";
        List<String> asked = new ArrayList<>();
        MangaDexProvider md = new MangaDexProvider(null, url -> {
            asked.add(url);
            return atHome;
        });
        ChapterRef ok = MangaDexProvider.classify(SERIES, chapter(uuid(1), "1", "en", 2, null,
                group(EDITOR, "Merryweather Media", true, false)), rules(null));
        List<PageRef> pages = md.pages(ok);
        assertEquals(MangaDex.API + "/at-home/server/" + uuid(1), asked.get(0));
        assertEquals("https://abc.mangadex.network:443/token/data/h123/1.png", pages.get(0).url);
        assertTrue(pages.get(1).expiresAt > System.currentTimeMillis());
        assertTrue(pages.get(1).expired(System.currentTimeMillis() + 15 * 60_000L));

        ChapterRef fans = MangaDexProvider.classify(SERIES, chapter(uuid(2), "1", "fr", 2, null,
                group(FANS, "Fans", false, false)), rules(null));
        try {
            md.pages(fans);
            fail("pages d'une traduction de fans demandées");
        } catch (ProviderException expected) {
            assertEquals(1, asked.size());
        }
    }

    // ------------------------------------------------------------------ Pepper&Carrot

    static final String EPISODES = "[{\"translated_languages\":[\"de\",\"en\",\"fr\"],\"total_pages\":4,"
            + "\"name\":\"ep01_Potion-of-Flight\"},{\"translated_languages\":[\"en\",\"ja\"],\"total_pages\":6,"
            + "\"name\":\"ep02_Rainbow-potions\"},{\"translated_languages\":[\"fr\"],\"total_pages\":3,"
            + "\"name\":\"../evil\"}]";

    @Test
    public void pepperCarrotEpisodesInFrenchOrEnglishWithCredits() throws Exception {
        PepperCarrotProvider pc = new PepperCarrotProvider(url -> {
            assertEquals(PepperCarrotProvider.INDEX, url);
            return EPISODES;
        });
        List<ChapterRef> eps = pc.chapters(PepperCarrotProvider.SERIES, "fr");
        assertEquals("le nom de dossier douteux est écarté", 2, eps.size());
        ChapterRef e1 = eps.get(0), e2 = eps.get(1);
        assertEquals("1", e1.number);
        assertEquals("Potion of Flight", e1.title);
        assertEquals("fr", e1.language);
        assertEquals("en", e2.language);
        assertEquals("pages + crédits", 5, e1.pages);
        assertEquals(LicenseMetadata.Basis.OPEN_LICENSE, e1.license.basis);
        assertEquals("CC BY 4.0", e1.license.licenseName);
        assertTrue(e1.license.readableInApp());

        List<PageRef> pages = pc.pages(e1);
        assertEquals(5, pages.size());
        assertEquals("https://www.peppercarrot.com/0_sources/ep01_Potion-of-Flight/low-res/"
                + "fr_Pepper-and-Carrot_by-David-Revoy_E01P00.jpg", pages.get(0).url);
        assertTrue(pages.get(4).url.endsWith("_E01P04.jpg"));
        assertEquals(0, pages.get(4).expiresAt);
        assertEquals(1, pc.search("pepper", 0).size());
        assertEquals(0, pc.search("one piece", 0).size());
    }
}
