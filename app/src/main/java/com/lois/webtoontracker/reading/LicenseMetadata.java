package com.lois.webtoontracker.reading;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Droits d'un contenu, et ce qu'ils permettent dans l'appli. Immuable.
 *
 * <p>Le mode de lecture n'est jamais choisi par une source : il découle de la base juridique
 * ({@link Basis}). Une source ne peut donc pas ouvrir la lecture intégrée d'un contenu non vérifié, même
 * par erreur : seules une licence libre, une publication par l'ayant droit ou une création personnelle
 * le permettent.
 */
public final class LicenseMetadata {

    /** Ce que l'appli fait du contenu. */
    public enum Mode {
        /** Lu dans le lecteur de l'appli, crédits affichés. */
        INTEGRATED,
        /** Référencé ; la lecture se fait sur la plateforme officielle. */
        REDIRECT,
        /** Fiche seulement : ni pages, ni lien de lecture. */
        CATALOG_ONLY
    }

    /** Sur quoi repose le droit de lire (ou l'absence de droit). */
    public enum Basis {
        /** Licence libre qui autorise la diffusion (CC BY, CC BY-SA…). */
        OPEN_LICENSE,
        /** Mis en ligne par l'éditeur ou l'auteur lui-même, et validé dans les règles de lecture. */
        RIGHTS_HOLDER,
        /** Tes propres créations. */
        PERSONAL,
        /** Publié sur une plateforme officielle : on y renvoie. */
        OFFICIAL_PLATFORM,
        /** Aucun droit établi (traduction de fans, source inconnue…). */
        UNVERIFIED,
        /** Retiré à la demande d'un ayant droit ou d'un groupe. */
        WITHDRAWN
    }

    /** Une ligne de crédits : rôle, nom, lien facultatif. */
    public static final class Credit {
        public final String role, name, url;

        public Credit(String role, String name, String url) {
            this.role = role;
            this.name = name;
            this.url = url;
        }

        @Override
        public String toString() {
            return role == null || role.isEmpty() ? name : role + " : " + name;
        }
    }

    public final Basis basis;
    public final String licenseName, licenseUrl;   // « CC BY 4.0 » et son texte
    public final String sourceName, sourceUrl;     // d'où vient le contenu (pour le créditer)
    public final String redirectUrl;               // plateforme officielle (mode REDIRECT)
    public final String note;                      // explication lisible du mode
    public final List<Credit> credits;

    private LicenseMetadata(Builder b) {
        basis = b.basis;
        licenseName = b.licenseName;
        licenseUrl = b.licenseUrl;
        sourceName = b.sourceName;
        sourceUrl = b.sourceUrl;
        redirectUrl = b.redirectUrl;
        note = b.note;
        credits = Collections.unmodifiableList(new ArrayList<>(b.credits));
    }

    public Mode mode() {
        switch (basis) {
            case OPEN_LICENSE:
            case RIGHTS_HOLDER:
            case PERSONAL:
                return Mode.INTEGRATED;
            case OFFICIAL_PLATFORM:
                return isHttp(redirectUrl) ? Mode.REDIRECT : Mode.CATALOG_ONLY;
            default:
                return Mode.CATALOG_ONLY;
        }
    }

    public boolean readableInApp() {
        return mode() == Mode.INTEGRATED;
    }

    /** Une ligne pour le lecteur : « David Revoy · CC BY 4.0 · Pepper&Carrot ». */
    public String attribution() {
        StringBuilder sb = new StringBuilder();
        for (Credit c : credits) {
            if (c.name == null || c.name.isEmpty()) continue;
            if (sb.indexOf(c.name) >= 0) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(c.name);
        }
        if (licenseName != null) sb.append(sb.length() > 0 ? " · " : "").append(licenseName);
        if (sourceName != null && sb.indexOf(sourceName) < 0) sb.append(sb.length() > 0 ? " · " : "").append(sourceName);
        return sb.toString();
    }

    /** Le même contenu, retiré : plus de pages ni de lien. */
    public LicenseMetadata withdrawn(String reason) {
        return toBuilder().basis(Basis.WITHDRAWN).redirect(null)
                .note(reason == null || reason.isEmpty() ? "Retiré à la demande de l'ayant droit" : reason).build();
    }

    public Builder toBuilder() {
        Builder b = new Builder(basis).license(licenseName, licenseUrl).source(sourceName, sourceUrl)
                .redirect(redirectUrl).note(note);
        b.credits.addAll(credits);
        return b;
    }

    // ------------------------------------------------------------------ fabriques

    public static Builder openLicense(String name, String url) {
        return new Builder(Basis.OPEN_LICENSE).license(name, url);
    }

    public static Builder rightsHolder(String publisher) {
        return new Builder(Basis.RIGHTS_HOLDER).note("Mis en ligne par " + publisher);
    }

    public static Builder personal() {
        return new Builder(Basis.PERSONAL).note("Ta création");
    }

    public static Builder officialPlatform(String platform, String url) {
        return new Builder(Basis.OFFICIAL_PLATFORM).source(platform, url).redirect(url)
                .note("À lire sur " + platform);
    }

    public static Builder unverified(String why) {
        return new Builder(Basis.UNVERIFIED).note(why);
    }

    public static final class Builder {
        private Basis basis;
        private String licenseName, licenseUrl, sourceName, sourceUrl, redirectUrl, note;
        private final List<Credit> credits = new ArrayList<>();

        public Builder(Basis basis) {
            if (basis == null) throw new IllegalArgumentException("basis");
            this.basis = basis;
        }

        Builder basis(Basis b) {
            basis = b;
            return this;
        }

        public Builder license(String name, String url) {
            licenseName = name;
            licenseUrl = url;
            return this;
        }

        public Builder source(String name, String url) {
            sourceName = name;
            sourceUrl = url;
            return this;
        }

        public Builder redirect(String url) {
            redirectUrl = url;
            return this;
        }

        public Builder note(String n) {
            note = n;
            return this;
        }

        public Builder credit(String role, String name, String url) {
            if (name != null && !name.trim().isEmpty()) credits.add(new Credit(role, name.trim(), url));
            return this;
        }

        public LicenseMetadata build() {
            return new LicenseMetadata(this);
        }
    }

    static boolean isHttp(String url) {
        return url != null && url.matches("(?i)^https?://\\S+$");
    }
}
