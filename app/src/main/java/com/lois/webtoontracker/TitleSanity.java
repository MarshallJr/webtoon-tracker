package com.lois.webtoontracker;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Garde-fous sur les titres de séries (Java pur, testable) :
 *  - un libellé d'interface lu à l'écran n'est pas un titre (« Previous chapter », bouton
 *    « Activer/désactiver les boucliers Brave » du navigateur, compteur « Page 1 of 164 »…) ;
 *  - le titre d'une page web (« Read X Chapter 14 - Site ») redonne le nom de la série ;
 *  - un nom romanisé (« Yeokdaegeum Cheonjae Ranker-ui Gwihwan ») cède la place au nom anglais
 *    officiel ou, à défaut, à un nom anglais connu de la même fiche AniList.
 */
public final class TitleSanity {

    private TitleSanity() {
    }

    // ------------------------------------------------------------------ Libellés d'interface

    /** Phrases entières qui ne sont jamais un titre (comparées sans accents ni ponctuation finale). */
    private static final Set<String> UI_PHRASES = new HashSet<>(Arrays.asList(
            "previous", "prev", "next", "back", "retour", "menu", "home", "accueil", "settings", "parametres",
            "chapter list", "chapters list", "list of chapters", "liste des chapitres", "tous les chapitres",
            "all chapters", "table of contents", "sommaire", "select chapter", "choose chapter",
            "choisir un chapitre", "go to chapter", "aller au chapitre", "back to top", "retour en haut",
            "report", "report chapter", "signaler", "signaler un probleme", "comments", "commentaires",
            "reading mode", "reader mode", "mode de lecture", "mode lecture", "bookmark", "bookmarks", "favoris",
            "add to library", "ajouter a la bibliotheque", "ajouter aux favoris", "share", "partager",
            "download", "telecharger", "loading", "chargement", "advertisement", "publicite", "close", "fermer",
            "search", "rechercher", "login", "log in", "sign in", "connexion", "se connecter", "new tab",
            "nouvel onglet", "tabs", "onglets", "more options", "plus d'options", "reload", "actualiser"));

    /** « Previous chapter », « Chapitre suivant », « Liste des épisodes », « Back to manga »… */
    private static final Pattern NAV = Pattern.compile(
            "^(?:(?:previous|prev|next|first|last|latest|newest|oldest|older|newer|all|other|more|go to|jump to)"
                    + "\\s+(?:chapters?|chapitres?|episodes?|eps?|pages?|issues?)"
                    + "|(?:chapitres?|episodes?|chapters?|pages?)\\s+(?:precedente?s?|suivante?s?|previous|next|list|liste)"
                    + "|(?:liste|list|table|index)\\s+(?:des\\s+|of\\s+)?(?:chapitres?|chapters?|episodes?)"
                    + "|(?:back to|retour (?:a|au|aux|en|a la|a l'))\\s*(?:the |la |l')?(?:top|home|manga|series|serie|comic|list"
                    + "|accueil|haut|liste|chapitres?|chapters?)"
                    + "|(?:report|signaler)\\s+(?:chapter|this chapter|an? (?:error|issue|problem)|error|issue|un probleme"
                    + "|une erreur|ce chapitre))$");

    /** Interface du navigateur ou de l'accessibilité (contenu, n'importe où dans le texte). */
    private static final Pattern CHROME = Pattern.compile(
            "boucliers? brave|brave shields?|shields (?:up|down)|activer ?/ ?desactiver|^toggle\\b"
                    + "|nouvel onglet|changer d'onglet|fermer l'onglet|new tab|close tab|switch tabs?"
                    + "|barre d'adresse|address bar|search or type|rechercher ou saisir|traduire (?:la|cette) page"
                    + "|translate (?:this )?page|^(?:activer|desactiver|afficher|masquer|appuyez|appuyer|touchez|toucher"
                    + "|double[- ]tap|tap to|swipe|balayez)\\b");

    /**
     * Mots d'un compteur de lecture : « Page 1 of 164 », « Image 3 / 40 », « Chapter 14 - Page 2 »,
     * « Vol. 2 », « Page 1 sur 20 ». Sans eux et sans les nombres, il ne reste rien d'un titre.
     */
    private static final Pattern COUNTER_WORDS = Pattern.compile(
            "\\b(?:pages?|pg|images?|img|planches?|panels?|slides?|scans?|of|sur|de|du|chapters?|chapitres?|ch"
                    + "|episodes?|ep|eps|vol|volumes?|tomes?|parts?|parties?|p)\\b");

    /** Ce texte, lu à l'écran, est-il un libellé d'interface plutôt qu'un titre de série ? */
    public static boolean isJunk(String title) {
        if (title == null) return true;
        String t = norm(title);
        if (t.replaceAll("[^\\p{L}]", "").length() < 2) return true;
        if (t.matches(".*\\d.*") && COUNTER_WORDS.matcher(t).replaceAll(" ").replaceAll("[^\\p{L}]", "").length() < 2) {
            return true;                                                     // « Page 1 of 164 »
        }
        String bare = t.replaceAll("[\\s.!?:…>»<«]+$", "").replaceAll("^[\\s<«>»]+", "").trim();
        return UI_PHRASES.contains(bare) || NAV.matcher(bare).matches() || CHROME.matcher(bare).find();
    }

    // ------------------------------------------------------------------ Titre de page web

    private static final Pattern SEPARATORS = Pattern.compile("\\s+[-–—|·•:]{1,2}\\s+|\\s*[|•]\\s*");
    private static final Pattern READ_PREFIX = Pattern.compile("^(?:read|lire|lecture(?: de)?)\\s+", Pattern.CASE_INSENSITIVE);
    private static final Pattern SITE_SUFFIX = Pattern.compile(
            "\\s+(?:online|en ligne|free|gratuit|vf|vostfr|raw|scans?|manga|manhwa|manhua|webtoon)(?:\\s+(?:online|free|en ligne))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SITE_WORDS = Pattern.compile(
            "\\b(?:read|lire|online|en ligne|scans?|free|gratuit|vf|vostfr|mangas?|manhwas?|manhuas?|webtoons?|comics?)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * Nom de la série d'après le titre d'une page de chapitre (balise &lt;title&gt; ou og:title) :
     * « The Return of the Disaster-Class Hero Chapter 14 - Onisaga » → « The Return of the Disaster-Class Hero ».
     * @return null si rien de fiable
     */
    public static String fromPageTitle(String pageTitle, String host) {
        if (pageTitle == null) return null;
        String s = entities(pageTitle).replaceAll("\\s+", " ").trim();
        Matcher ch = Detector.EPISODE.matcher(s);
        boolean hadChapter = ch.find();
        if (hadChapter) s = s.substring(0, ch.start());
        String label = hostLabel(host);
        for (String part : SEPARATORS.split(s)) {
            String p = READ_PREFIX.matcher(part.trim()).replaceFirst("");
            p = SITE_SUFFIX.matcher(p).replaceFirst("");
            p = p.replaceAll("[\\s\\-–—:|·•,]+$", "").replaceAll("^[\\s\\-–—:|·•,]+", "").trim();
            if (p.isEmpty()) continue;
            String k = Titles.key(p);
            if (label != null && (k.equals(label) || k.startsWith(label) && k.length() <= label.length() + 6)) continue;
            if (SITE_WORDS.matcher(p).replaceAll("").replaceAll("[^\\p{L}]", "").length() < 3) continue;
            if (isJunk(p) || p.length() > 120) continue;
            if (!hadChapter && SITE_WORDS.matcher(p).find()) continue;   // sans chapitre, une page de site générique
            return p;
        }
        return null;
    }

    /** « www.onisaga.com » → « onisaga » (clé de comparaison), ou null. */
    static String hostLabel(String host) {
        if (host == null) return null;
        String h = host.toLowerCase(Locale.ROOT).replaceFirst("^(?:www\\.|m\\.)", "");
        int dot = h.indexOf('.');
        String k = Titles.key(dot > 0 ? h.substring(0, dot) : h);
        return k.isEmpty() ? null : k;
    }

    private static String entities(String s) {
        return s.replace("&amp;", "&").replace("&#039;", "'").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&quot;", "\"").replace("&rsquo;", "’").replace("&lsquo;", "‘").replace("&#8217;", "’")
                .replace("&#8211;", "–").replace("&#8212;", "—").replace("&ndash;", "–").replace("&mdash;", "—")
                .replace("&nbsp;", " ").replace("&#160;", " ").replace("&lt;", "<").replace("&gt;", ">");
    }

    // ------------------------------------------------------------------ Nom anglais / romanisation

    private static final Set<String> ENGLISH_WORDS = new HashSet<>(Arrays.asList(
            "the", "of", "a", "an", "to", "in", "on", "is", "my", "i", "im", "and", "for", "with", "who", "from",
            "at", "as", "your", "his", "her", "its", "how", "after", "again", "become", "became", "return",
            "returned", "returns", "back", "when", "this", "that", "by", "be", "was", "are", "into", "all",
            "not", "only", "one", "can", "will", "it", "life", "world", "king", "hero", "lord", "god", "level",
            "reborn", "reincarnated", "becoming", "getting", "got", "being", "max", "genius", "regressor"));

    /** Un titre écrit en anglais (et non une romanisation du coréen ou du japonais) ? */
    public static boolean looksEnglish(String s) {
        if (s == null) return false;
        String letters = s.replaceAll("[^\\p{L}]", "");
        if (letters.length() < 3) return false;
        int latin = letters.replaceAll("[^a-zA-Z]", "").length();
        if (latin < letters.length() * 0.9) return false;
        for (String w : s.toLowerCase(Locale.ROOT).replace("'", "").split("[^a-z]+")) {
            if (ENGLISH_WORDS.contains(w)) return true;
        }
        return false;
    }

    /**
     * Nom anglais d'une fiche AniList : le titre anglais officiel, sinon un synonyme anglais
     * (« Return of the Genius Ranker »). Jamais la romanisation. @return null si aucun
     */
    public static String englishName(String english, String romaji, List<String> synonyms) {
        if (english != null && !english.trim().isEmpty()) return english.trim();
        if (synonyms != null) for (String s : synonyms) {
            if (s == null) continue;
            String t = s.trim();
            if (t.length() >= 3 && t.length() <= 120 && !t.equalsIgnoreCase(romaji) && looksEnglish(t) && !isJunk(t)) return t;
        }
        return null;
    }

    /** Le titre de la série est-il la romanisation AniList (et pas un nom anglais) ? */
    public static boolean isRomanization(String title, String romaji, String english) {
        return title != null && romaji != null && title.trim().equalsIgnoreCase(romaji.trim())
                && (english == null || !english.trim().equalsIgnoreCase(title.trim())) && !looksEnglish(title);
    }

    private static String norm(String s) {
        String t = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return t.toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("\\s+", " ").trim();
    }
}
