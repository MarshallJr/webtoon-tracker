package com.lois.webtoontracker.reading;

/** Une série vue par une source. */
public final class SeriesRef {
    public final String providerId, id, title;
    public String author, description, coverUrl, url, language;
    /** Éditeur qui publie la série sur la source (MangaDex : groupe validé). */
    public String publisher;
    /** Note publique sur 100 (0 : inconnue). */
    public int score;
    /** Chapitres lisibles dans l'appli (0 : pas encore compté). */
    public int chapters;
    /** Droits valables pour toute la série (licence libre…), null : chapitre par chapitre. */
    public LicenseMetadata license;

    public SeriesRef(String providerId, String id, String title) {
        this.providerId = providerId;
        this.id = id;
        this.title = title;
    }
}
