package com.lois.webtoontracker;

import android.content.Context;

import com.lois.webtoontracker.reading.LicenseMetadata;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Tes créations : base locale, tuiles déjà importées, découpage calculé à la première lecture. */
final class CreationsReaderSource implements ReaderSource {

    private final Context app;
    private final CreationsDb db;
    private final long firstChapter;
    private CreationsDb.Series series;
    private List<CreationsDb.Chapter> all = new ArrayList<>();

    CreationsReaderSource(Context ctx, long chapterId) {
        app = ctx.getApplicationContext();
        db = CreationsDb.get(app);
        firstChapter = chapterId;
        CreationsDb.Chapter ch = db.chapter(chapterId);   // lecture locale : la liste est prête tout de suite
        if (ch != null) {
            series = db.series(ch.seriesId);
            all = db.chapters(ch.seriesId);
        }
    }

    @Override
    public void init(Context ctx) {
        CreationsDb.Chapter ch = db.chapter(firstChapter);
        if (ch == null) return;
        series = db.series(ch.seriesId);
        all = db.chapters(ch.seriesId);
    }

    @Override
    public String seriesTitle() {
        return series != null ? series.title : "";
    }

    @Override
    public List<CreationsDb.Chapter> chapters() {
        return all;
    }

    @Override
    public CreationsDb.Chapter chapter(long key) {
        return db.chapter(key);
    }

    @Override
    public List<CreationsDb.Page> pages(long key) {
        return db.pages(key);
    }

    @Override
    public File tileFile(CreationsDb.Page page, int tile) {
        return CreationsDb.tileFile(app, page.id, tile);
    }

    @Override
    public boolean ready(long key, boolean airy) {
        return !airy || CreationLayouts.ready(db.pages(key));
    }

    @Override
    public void prepare(Context ctx, long key, boolean airy) {
        if (airy) CreationLayouts.ensure(ctx, key);
    }

    @Override
    public void saveProgress(long key, int tile, int line, boolean done) {
        db.saveProgress(key, tile, line, done);
    }

    @Override
    public LicenseMetadata license(long key) {
        return null;
    }

    @Override
    public String takedownContact() {
        return null;
    }

    @Override
    public String emptyText() {
        return "Pas encore de planches : ajoute-les depuis la liste des pages.";
    }
}
