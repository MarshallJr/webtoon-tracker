package com.lois.webtoontracker.reading;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le seul endroit qui décide de ce qu'on affiche et de ce qu'on lit : les droits annoncés par la source,
 * puis les retraits. Un chapitre sans droit établi n'est ni lu, ni lié, ni listé : il est seulement compté.
 */
public final class ReadingPolicy {

    private final ReadingRules rules;

    public ReadingPolicy(ReadingRules rules) {
        this.rules = rules != null ? rules : ReadingRules.empty();
    }

    public ReadingRules rules() {
        return rules;
    }

    /** Les droits réels du chapitre : ceux de la source, sauf retrait. */
    public LicenseMetadata effective(ChapterRef c) {
        ReadingRules.Takedown t = rules.takedownFor(c);
        return t != null ? c.license.withdrawn(t.reason) : c.license;
    }

    public boolean canRead(ChapterRef c) {
        return effective(c).readableInApp();
    }

    /** Ce que voit l'utilisateur pour une série. */
    public static final class View {
        /** Chapitres lisibles dans l'appli, dans l'ordre. */
        public final List<ChapterRef> readable = new ArrayList<>();
        /** Plateforme officielle → ses chapitres (dans l'ordre). */
        public final Map<String, List<ChapterRef>> elsewhere = new LinkedHashMap<>();
        /** Chapitres sans droit établi : comptés, jamais affichés. */
        public int unverified;
        /** Chapitres retirés à la demande d'un ayant droit. */
        public int withdrawn;

        public int redirectCount() {
            int n = 0;
            for (List<ChapterRef> l : elsewhere.values()) n += l.size();
            return n;
        }
    }

    public View view(List<ChapterRef> chapters) {
        View v = new View();
        for (ChapterRef c : chapters) {
            LicenseMetadata m = effective(c);
            switch (m.mode()) {
                case INTEGRATED:
                    v.readable.add(c);
                    break;
                case REDIRECT: {
                    String k = m.sourceName != null ? m.sourceName : "Plateforme officielle";
                    List<ChapterRef> l = v.elsewhere.get(k);
                    if (l == null) v.elsewhere.put(k, l = new ArrayList<>());
                    l.add(c);
                    break;
                }
                default:
                    if (m.basis == LicenseMetadata.Basis.WITHDRAWN) v.withdrawn++;
                    else v.unverified++;
            }
        }
        return v;
    }
}
