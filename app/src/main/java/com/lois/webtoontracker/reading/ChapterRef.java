package com.lois.webtoontracker.reading;

import java.util.HashMap;
import java.util.Map;

/** Un chapitre d'une série, avec ses droits. Les valeurs propres à une source vont dans {@link #extra}. */
public final class ChapterRef {
    public final String providerId, seriesId, id;
    public final LicenseMetadata license;
    public String number, title, language;
    public int pages;              // nombre de pages annoncé (0 : inconnu)
    public long publishedAt;       // ms, 0 : inconnu
    public final Map<String, String> extra = new HashMap<>();

    public ChapterRef(String providerId, String seriesId, String id, LicenseMetadata license) {
        if (license == null) throw new IllegalArgumentException("license");
        this.providerId = providerId;
        this.seriesId = seriesId;
        this.id = id;
        this.license = license;
    }

    /** « Chapitre 12 · Titre », « Épisode 3 », ou le titre seul. */
    public String label(String word) {
        String n = number == null || number.isEmpty() ? null : word + " " + number;
        if (title == null || title.isEmpty()) return n != null ? n : word;
        return n != null ? n + " · " + title : title;
    }

    /** Clé stable (progression, cache, retraits). */
    public String key() {
        return providerId + ":" + id;
    }
}
