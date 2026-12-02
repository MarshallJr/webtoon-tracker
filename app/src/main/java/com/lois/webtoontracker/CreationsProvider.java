package com.lois.webtoontracker;

import android.content.Context;

import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.ChapterProvider;
import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.LicenseMetadata;
import com.lois.webtoontracker.reading.SeriesRef;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tes créations vues comme une source : fiches et chapitres, droits « création personnelle ». Les pages
 * sont déjà sur le téléphone : la lecture passe par {@link CreationsReaderSource}, sans téléchargement.
 */
final class CreationsProvider implements CatalogProvider, ChapterProvider {

    static final String ID = "creations";
    private final Context app;

    CreationsProvider(Context app) {
        this.app = app;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Mes créations";
    }

    @Override
    public List<SeriesRef> search(String query, int offset) {
        List<SeriesRef> out = new ArrayList<>();
        if (offset > 0) return out;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (CreationsDb.Series s : CreationsDb.get(app).series()) {
            if (q.isEmpty() || s.title.toLowerCase(Locale.ROOT).contains(q)) out.add(toRef(s));
        }
        return out;
    }

    @Override
    public SeriesRef series(String seriesId) {
        try {
            CreationsDb.Series s = CreationsDb.get(app).series(Long.parseLong(seriesId));
            return s != null ? toRef(s) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static SeriesRef toRef(CreationsDb.Series s) {
        SeriesRef r = new SeriesRef(ID, String.valueOf(s.id), s.title);
        r.author = s.author;
        r.description = s.summary;
        r.license = license(s.author);
        return r;
    }

    static LicenseMetadata license(String author) {
        return LicenseMetadata.personal().credit("Auteur", author == null || author.isEmpty() ? "Toi" : author, null).build();
    }

    @Override
    public List<ChapterRef> chapters(String seriesId, String language) {
        List<ChapterRef> out = new ArrayList<>();
        long id;
        try {
            id = Long.parseLong(seriesId);
        } catch (NumberFormatException e) {
            return out;
        }
        CreationsDb db = CreationsDb.get(app);
        CreationsDb.Series s = db.series(id);
        if (s == null) return out;
        LicenseMetadata lic = license(s.author);
        List<CreationsDb.Chapter> chapters = db.chapters(id);
        for (int i = 0; i < chapters.size(); i++) {
            CreationsDb.Chapter ch = chapters.get(i);
            ChapterRef c = new ChapterRef(ID, seriesId, String.valueOf(ch.id), lic);
            c.number = String.valueOf(i + 1);
            c.title = ch.title;
            c.pages = ch.pages;
            out.add(c);
        }
        return out;
    }
}
