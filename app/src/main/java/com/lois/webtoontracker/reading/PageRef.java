package com.lois.webtoontracker.reading;

/** Une page à télécharger. L'adresse peut expirer (MangaDex@Home : 15 min) : la source en redonne une. */
public final class PageRef {
    public final int index;
    public final String url;
    public final long expiresAt;   // ms, 0 : n'expire pas

    public PageRef(int index, String url, long expiresAt) {
        this.index = index;
        this.url = url;
        this.expiresAt = expiresAt;
    }

    public boolean expired(long now) {
        return expiresAt > 0 && now >= expiresAt;
    }
}
