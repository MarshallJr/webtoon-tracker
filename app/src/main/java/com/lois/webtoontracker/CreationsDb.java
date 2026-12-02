package com.lois.webtoontracker;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * « Mes créations » : tes propres séries (personnages, chapitres, pages) dans une base à part.
 * Rien n'y touche la bibliothèque, les statistiques ni la sauvegarde JSON ; les images sont dans
 * files/creations (une page = une ou plusieurs tuiles JPEG de 1080 px de large au plus).
 */
public final class CreationsDb extends SQLiteOpenHelper {

    private static final String NAME = "creations.db";
    private static final int VERSION = 2;   // 2 : découpage des planches (pages.layout)
    private static CreationsDb instance;

    public static synchronized CreationsDb get(Context ctx) {
        if (instance == null) instance = new CreationsDb(ctx.getApplicationContext());
        return instance;
    }

    private CreationsDb(Context ctx) {
        super(ctx, NAME, null, VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE series(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, author TEXT,"
                + " summary TEXT, has_cover INTEGER NOT NULL DEFAULT 0, last_chapter INTEGER NOT NULL DEFAULT 0,"
                + " created INTEGER NOT NULL, updated INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE characters(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " series_id INTEGER NOT NULL REFERENCES series(id) ON DELETE CASCADE,"
                + " position INTEGER NOT NULL, name TEXT NOT NULL, role TEXT, notes TEXT)");
        db.execSQL("CREATE TABLE chapters(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " series_id INTEGER NOT NULL REFERENCES series(id) ON DELETE CASCADE,"
                + " position INTEGER NOT NULL, title TEXT NOT NULL, created INTEGER NOT NULL,"
                + " read_item INTEGER NOT NULL DEFAULT 0, read_offset INTEGER NOT NULL DEFAULT 0,"
                + " read_at INTEGER NOT NULL DEFAULT 0, read_done INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE pages(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " chapter_id INTEGER NOT NULL REFERENCES chapters(id) ON DELETE CASCADE,"
                + " position INTEGER NOT NULL, name TEXT, width INTEGER NOT NULL DEFAULT 0,"
                + " height INTEGER NOT NULL DEFAULT 0, tiles TEXT NOT NULL DEFAULT '', layout TEXT)");
        db.execSQL("CREATE INDEX chapters_series ON chapters(series_id, position)");
        db.execSQL("CREATE INDEX pages_chapter ON pages(chapter_id, position)");
        db.execSQL("CREATE INDEX characters_series ON characters(series_id, position)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) db.execSQL("ALTER TABLE pages ADD COLUMN layout TEXT");   // recalculé à la première lecture
    }

    // ------------------------------------------------------------------ modèles

    public static final class Series {
        public long id, lastChapter, updated;
        public String title, author, summary;
        public boolean hasCover;
        public int chapters, pages;
    }

    public static final class Chapter {
        public long id, seriesId, readAt;
        public int position, pages, readItem, readOffset;
        public String title;
        public boolean done;

        /** Commencé mais pas fini. */
        public boolean started() {
            return !done && (readItem > 0 || readOffset != 0);
        }
    }

    public static final class Page {
        public long id, chapterId;
        public int position, width, height;
        public String name;
        public int[] tiles = new int[0];   // hauteur de chaque tuile (même largeur pour toutes)
        public String layout;              // découpage en cases (PanelLayout, JSON), null : pas encore lu
    }

    public static final class Person {
        public long id, seriesId;
        public String name, role, notes;
    }

    // ------------------------------------------------------------------ fichiers

    public static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "creations");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    public static File tileFile(Context ctx, long pageId, int tile) {
        return new File(dir(ctx), "p" + pageId + "_" + tile + ".jpg");
    }

    public static File coverFile(Context ctx, long seriesId) {
        return new File(dir(ctx), "cover_" + seriesId + ".jpg");
    }

    private void deletePageFiles(Context ctx, Page p) {
        for (int i = 0; i < Math.max(1, p.tiles.length); i++) tileFile(ctx, p.id, i).delete();
    }

    // ------------------------------------------------------------------ séries

    public List<Series> series() {
        List<Series> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT s.id, s.title, s.author, s.summary, s.has_cover,"
                + " s.last_chapter, s.updated,"
                + " (SELECT COUNT(*) FROM chapters ch WHERE ch.series_id = s.id),"
                + " (SELECT COUNT(*) FROM pages p JOIN chapters ch ON p.chapter_id = ch.id WHERE ch.series_id = s.id)"
                + " FROM series s ORDER BY s.updated DESC", null)) {
            while (c.moveToNext()) out.add(seriesFrom(c));
        }
        return out;
    }

    public Series series(long id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT s.id, s.title, s.author, s.summary, s.has_cover,"
                + " s.last_chapter, s.updated,"
                + " (SELECT COUNT(*) FROM chapters ch WHERE ch.series_id = s.id),"
                + " (SELECT COUNT(*) FROM pages p JOIN chapters ch ON p.chapter_id = ch.id WHERE ch.series_id = s.id)"
                + " FROM series s WHERE s.id = ?", new String[]{String.valueOf(id)})) {
            return c.moveToFirst() ? seriesFrom(c) : null;
        }
    }

    private static Series seriesFrom(Cursor c) {
        Series s = new Series();
        s.id = c.getLong(0);
        s.title = c.getString(1);
        s.author = c.getString(2);
        s.summary = c.getString(3);
        s.hasCover = c.getInt(4) != 0;
        s.lastChapter = c.getLong(5);
        s.updated = c.getLong(6);
        s.chapters = c.getInt(7);
        s.pages = c.getInt(8);
        return s;
    }

    public boolean titleExists(String title) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM series WHERE title = ? COLLATE NOCASE",
                new String[]{title})) {
            return c.moveToFirst();
        }
    }

    public long addSeries(String title, String author, String summary) {
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("title", title);
        v.put("author", author);
        v.put("summary", summary);
        v.put("created", now);
        v.put("updated", now);
        return getWritableDatabase().insert("series", null, v);
    }

    public void updateSeries(long id, String title, String author, String summary) {
        ContentValues v = new ContentValues();
        v.put("title", title);
        v.put("author", author);
        v.put("summary", summary);
        v.put("updated", System.currentTimeMillis());
        getWritableDatabase().update("series", v, "id = ?", new String[]{String.valueOf(id)});
    }

    public void setHasCover(long id, boolean has) {
        ContentValues v = new ContentValues();
        v.put("has_cover", has ? 1 : 0);
        getWritableDatabase().update("series", v, "id = ?", new String[]{String.valueOf(id)});
    }

    private void touch(SQLiteDatabase db, long seriesId) {
        db.execSQL("UPDATE series SET updated = ? WHERE id = ?", new Object[]{System.currentTimeMillis(), seriesId});
    }

    public void deleteSeries(Context ctx, long id) {
        for (Chapter ch : chapters(id)) {
            for (Page p : pages(ch.id)) deletePageFiles(ctx, p);
        }
        coverFile(ctx, id).delete();
        getWritableDatabase().delete("series", "id = ?", new String[]{String.valueOf(id)});
    }

    // ------------------------------------------------------------------ personnages

    public List<Person> characters(long seriesId) {
        List<Person> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, series_id, name, role, notes FROM characters"
                + " WHERE series_id = ? ORDER BY position, id", new String[]{String.valueOf(seriesId)})) {
            while (c.moveToNext()) {
                Person ch = new Person();
                ch.id = c.getLong(0);
                ch.seriesId = c.getLong(1);
                ch.name = c.getString(2);
                ch.role = c.getString(3);
                ch.notes = c.getString(4);
                out.add(ch);
            }
        }
        return out;
    }

    public long addCharacter(long seriesId, String name, String role, String notes) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("series_id", seriesId);
        v.put("position", nextPosition(db, "characters", "series_id", seriesId));
        v.put("name", name);
        v.put("role", role);
        v.put("notes", notes);
        long id = db.insert("characters", null, v);
        touch(db, seriesId);
        return id;
    }

    public void updateCharacter(long id, String name, String role, String notes) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        v.put("role", role);
        v.put("notes", notes);
        getWritableDatabase().update("characters", v, "id = ?", new String[]{String.valueOf(id)});
    }

    public void deleteCharacter(long id) {
        getWritableDatabase().delete("characters", "id = ?", new String[]{String.valueOf(id)});
    }

    // ------------------------------------------------------------------ chapitres

    public List<Chapter> chapters(long seriesId) {
        List<Chapter> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(CHAPTER_SELECT + " WHERE ch.series_id = ?"
                + " ORDER BY ch.position, ch.id", new String[]{String.valueOf(seriesId)})) {
            while (c.moveToNext()) out.add(chapterFrom(c));
        }
        return out;
    }

    public Chapter chapter(long id) {
        try (Cursor c = getReadableDatabase().rawQuery(CHAPTER_SELECT + " WHERE ch.id = ?",
                new String[]{String.valueOf(id)})) {
            return c.moveToFirst() ? chapterFrom(c) : null;
        }
    }

    /** Chapitre suivant (ou précédent) dans l'ordre de la série, null au bout. */
    public Chapter neighbour(Chapter ch, boolean next) {
        List<Chapter> all = chapters(ch.seriesId);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id == ch.id) {
                int j = next ? i + 1 : i - 1;
                return j >= 0 && j < all.size() ? all.get(j) : null;
            }
        }
        return null;
    }

    private static final String CHAPTER_SELECT = "SELECT ch.id, ch.series_id, ch.position, ch.title, ch.read_item,"
            + " ch.read_offset, ch.read_at, ch.read_done,"
            + " (SELECT COUNT(*) FROM pages p WHERE p.chapter_id = ch.id) FROM chapters ch";

    private static Chapter chapterFrom(Cursor c) {
        Chapter ch = new Chapter();
        ch.id = c.getLong(0);
        ch.seriesId = c.getLong(1);
        ch.position = c.getInt(2);
        ch.title = c.getString(3);
        ch.readItem = c.getInt(4);
        ch.readOffset = c.getInt(5);
        ch.readAt = c.getLong(6);
        ch.done = c.getInt(7) != 0;
        ch.pages = c.getInt(8);
        return ch;
    }

    public long addChapter(long seriesId, String title) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("series_id", seriesId);
        v.put("position", nextPosition(db, "chapters", "series_id", seriesId));
        v.put("title", title);
        v.put("created", System.currentTimeMillis());
        long id = db.insert("chapters", null, v);
        touch(db, seriesId);
        return id;
    }

    public void renameChapter(long id, String title) {
        ContentValues v = new ContentValues();
        v.put("title", title);
        getWritableDatabase().update("chapters", v, "id = ?", new String[]{String.valueOf(id)});
    }

    public void deleteChapter(Context ctx, long id) {
        for (Page p : pages(id)) deletePageFiles(ctx, p);
        getWritableDatabase().delete("chapters", "id = ?", new String[]{String.valueOf(id)});
    }

    /** Range les chapitres dans l'ordre donné. */
    public void orderChapters(List<Long> ids) {
        reorder("chapters", ids);
    }

    /** Où tu t'es arrêté : première case visible et son décalage ; le chapitre devient « en cours ». */
    public void saveProgress(long chapterId, int item, int offset, boolean done) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        db.execSQL("UPDATE chapters SET read_item = ?, read_offset = ?, read_at = ?,"
                + " read_done = CASE WHEN ? THEN 1 ELSE read_done END WHERE id = ?",
                new Object[]{item, offset, now, done ? 1 : 0, chapterId});
        db.execSQL("UPDATE series SET last_chapter = ?, updated = ? WHERE id ="
                + " (SELECT series_id FROM chapters WHERE id = ?)", new Object[]{chapterId, now, chapterId});
    }

    /** Chapitre à rouvrir : le dernier lu s'il n'est pas fini, sinon le suivant, sinon le premier. */
    public Chapter resumeChapter(long seriesId) {
        List<Chapter> all = chapters(seriesId);
        if (all.isEmpty()) return null;
        Series s = series(seriesId);
        for (int i = 0; s != null && i < all.size(); i++) {
            Chapter ch = all.get(i);
            if (ch.id != s.lastChapter) continue;
            if (!ch.done) return ch;
            return i + 1 < all.size() ? all.get(i + 1) : ch;
        }
        return all.get(0);
    }

    // ------------------------------------------------------------------ pages

    public List<Page> pages(long chapterId) {
        List<Page> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, chapter_id, position, name, width, height, tiles,"
                + " layout FROM pages WHERE chapter_id = ? ORDER BY position, id", new String[]{String.valueOf(chapterId)})) {
            while (c.moveToNext()) {
                Page p = new Page();
                p.id = c.getLong(0);
                p.chapterId = c.getLong(1);
                p.position = c.getInt(2);
                p.name = c.getString(3);
                p.width = c.getInt(4);
                p.height = c.getInt(5);
                p.tiles = parseTiles(c.getString(6));
                p.layout = c.getString(7);
                out.add(p);
            }
        }
        return out;
    }

    static int[] parseTiles(String s) {
        if (s == null || s.isEmpty()) return new int[0];
        String[] parts = s.split(",");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    static String joinTiles(int[] tiles) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < tiles.length; i++) {
            if (i > 0) b.append(',');
            b.append(tiles[i]);
        }
        return b.toString();
    }

    /** Réserve une page en fin de chapitre (ses fichiers s'écrivent ensuite sous son id). */
    public long reservePage(long chapterId, String name) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("chapter_id", chapterId);
        v.put("position", nextPosition(db, "pages", "chapter_id", chapterId));
        v.put("name", name);
        return db.insert("pages", null, v);
    }

    public void completePage(long pageId, int width, int[] tiles) {
        int h = 0;
        for (int t : tiles) h += t;
        ContentValues v = new ContentValues();
        v.put("width", width);
        v.put("height", h);
        v.put("tiles", joinTiles(tiles));
        getWritableDatabase().update("pages", v, "id = ?", new String[]{String.valueOf(pageId)});
    }

    public void setLayout(long pageId, String layout) {
        ContentValues v = new ContentValues();
        v.put("layout", layout);
        getWritableDatabase().update("pages", v, "id = ?", new String[]{String.valueOf(pageId)});
    }

    public void deletePage(Context ctx, Page p) {
        deletePageFiles(ctx, p);
        getWritableDatabase().delete("pages", "id = ?", new String[]{String.valueOf(p.id)});
    }

    /** Range les pages dans l'ordre donné. */
    public void orderPages(List<Long> ids) {
        reorder("pages", ids);
    }

    /** Pages réservées dont l'import n'a pas abouti (appli fermée en plein import, image illisible). */
    public void dropUnfinished(Context ctx, long chapterId) {
        for (Page p : pages(chapterId)) {
            if (p.tiles.length == 0) deletePage(ctx, p);
        }
    }

    // ------------------------------------------------------------------ outils

    private static int nextPosition(SQLiteDatabase db, String table, String parent, long parentId) {
        try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(position), -1) + 1 FROM " + table + " WHERE " + parent + " = ?",
                new String[]{String.valueOf(parentId)})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    private void reorder(String table, List<Long> ids) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < ids.size(); i++) {
                db.execSQL("UPDATE " + table + " SET position = ? WHERE id = ?", new Object[]{i, ids.get(i)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
