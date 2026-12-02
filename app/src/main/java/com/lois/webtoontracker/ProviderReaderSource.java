package com.lois.webtoontracker;

import android.content.Context;

import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.LicenseMetadata;
import com.lois.webtoontracker.reading.PageRef;
import com.lois.webtoontracker.reading.ProviderException;
import com.lois.webtoontracker.reading.ReaderProvider;
import com.lois.webtoontracker.reading.ReadingPolicy;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Une série d'une source en ligne, pour le lecteur : seulement ses chapitres lisibles dans l'appli
 * (décision de {@link ReadingPolicy}), téléchargés page par page dans {@link ReaderCache} puis découpés
 * en tuiles comme tes créations. La politique est revérifiée juste avant chaque téléchargement : un
 * retrait publié entre-temps arrête la lecture.
 */
final class ProviderReaderSource implements ReaderSource {

    private final Context app;
    final String providerId, seriesId, lang;
    private String title;
    private ReadingPolicy policy;
    private final List<ChapterRef> refs = new ArrayList<>();
    private final List<CreationsDb.Chapter> chapters = new ArrayList<>();

    ProviderReaderSource(Context ctx, String providerId, String seriesId, String title, String lang) {
        app = ctx.getApplicationContext();
        this.providerId = providerId;
        this.seriesId = seriesId;
        this.title = title;
        this.lang = lang;
    }

    @Override
    public void init(Context ctx) throws Exception {
        policy = ReadingProviders.policy(app);
        List<ChapterRef> all = ReadingProviders.chapters(app, providerId, seriesId, lang);
        refs.clear();
        refs.addAll(policy.view(all).readable);
        chapters.clear();
        for (int i = 0; i < refs.size(); i++) chapters.add(model(i));
    }

    /** Index du chapitre de cette source dans la liste, -1 s'il n'est pas lisible ici. */
    int indexOf(String chapterId) {
        for (int i = 0; i < refs.size(); i++) if (refs.get(i).id.equals(chapterId)) return i;
        return -1;
    }

    ChapterRef ref(long key) {
        return key >= 0 && key < refs.size() ? refs.get((int) key) : null;
    }

    private CreationsDb.Chapter model(int i) {
        ChapterRef r = refs.get(i);
        CreationsDb.Chapter c = new CreationsDb.Chapter();
        c.id = i;
        c.position = i;
        c.title = r.label(PepperCarrotProvider.ID.equals(providerId) ? "Épisode" : "Chapitre");
        List<ReaderCache.Page> cached = ReaderCache.read(app, r.key());
        c.pages = cached != null && !cached.isEmpty() ? cached.size() : r.pages;
        int[] p = ReaderProgress.load(app, r.key());
        if (p != null) {
            c.readItem = p[0];
            c.readOffset = p[1];
            c.done = p[2] == 1;
        }
        return c;
    }

    @Override
    public String seriesTitle() {
        return title != null ? title : "";
    }

    @Override
    public List<CreationsDb.Chapter> chapters() {
        return chapters;
    }

    @Override
    public CreationsDb.Chapter chapter(long key) {
        return ref(key) != null ? model((int) key) : null;
    }

    @Override
    public List<CreationsDb.Page> pages(long key) {
        ChapterRef r = ref(key);
        List<CreationsDb.Page> out = new ArrayList<>();
        if (r == null) return out;
        List<ReaderCache.Page> cached = ReaderCache.read(app, r.key());
        if (cached == null) return out;
        for (int i = 0; i < cached.size(); i++) {
            ReaderCache.Page c = cached.get(i);
            if (c == null || c.tiles.length == 0) continue;
            CreationsDb.Page p = new CreationsDb.Page();
            p.id = key * 100_000L + i;
            p.chapterId = key;
            p.position = i;
            p.width = c.width;
            p.tiles = c.tiles;
            p.layout = c.layout;
            out.add(p);
        }
        return out;
    }

    @Override
    public File tileFile(CreationsDb.Page page, int tile) {
        ChapterRef r = ref(page.chapterId);
        return ReaderCache.tile(app, r != null ? r.key() : "?", page.position, tile);
    }

    @Override
    public boolean ready(long key, boolean airy) {
        ChapterRef r = ref(key);
        if (r == null) return true;   // rien à préparer
        return ReaderCache.complete(ReaderCache.read(app, r.key()), 0, airy);
    }

    @Override
    public void prepare(Context ctx, long key, boolean airy) throws Exception {
        ChapterRef r = ref(key);
        if (r == null) return;
        if (!policy.canRead(r)) throw new ProviderException("Ce chapitre n'est plus lisible ici", 0, false);
        ReaderProvider rp = ReadingProviders.registry(app).reader(providerId);
        if (rp == null) throw new ProviderException("Lecture indisponible pour cette source", 0, false);

        List<ReaderCache.Page> cache = ReaderCache.read(app, r.key());
        List<PageRef> refsNow = null;
        if (!ReaderCache.complete(cache, 0, false)) {
            refsNow = rp.pages(r);
            if (refsNow.isEmpty()) throw new ProviderException("Chapitre vide", 0, false);
            List<ReaderCache.Page> pages = new ArrayList<>();
            for (int i = 0; i < refsNow.size(); i++) pages.add(cache != null && i < cache.size() ? cache.get(i) : null);
            File tmp = new File(ReaderCache.dir(app, r.key()), "download.tmp");
            for (int i = 0; i < refsNow.size(); i++) {
                ReaderCache.Page have = pages.get(i);
                if (have != null && have.tiles.length > 0 && ReaderCache.tile(app, r.key(), i, 0).isFile()) continue;
                PageRef page = refsNow.get(i);
                try {
                    if (page.expired(System.currentTimeMillis())) throw new ProviderException("adresse expirée", 0, true);
                    rp.download(page, tmp);
                } catch (ProviderException e) {
                    if (!e.retryable) throw e;
                    refsNow = rp.pages(r);   // nouvelle adresse (serveur en panne ou expirée), un seul essai
                    if (i >= refsNow.size()) throw e;
                    rp.download(refsNow.get(i), tmp);
                }
                final int pageIndex = i;
                int[] res = CreationImport.writeTiles(() -> new FileInputStream(tmp),
                        t -> ReaderCache.tile(app, r.key(), pageIndex, t));
                ReaderCache.Page p = new ReaderCache.Page();
                p.width = res[0];
                p.tiles = new int[res.length - 1];
                System.arraycopy(res, 1, p.tiles, 0, p.tiles.length);
                pages.set(i, p);
                ReaderCache.write(app, r.key(), pages);   // à chaque page : une coupure ne perd rien
            }
            tmp.delete();
            cache = pages;
        }
        if (airy) {
            boolean changed = false;
            for (int i = 0; i < cache.size(); i++) {
                ReaderCache.Page p = cache.get(i);
                if (p == null || PanelLayout.fromJson(p.layout, p.tiles.length) != null) continue;
                List<File> files = new ArrayList<>();
                for (int t = 0; t < p.tiles.length; t++) files.add(ReaderCache.tile(app, r.key(), i, t));
                p.layout = CreationLayouts.layoutJson(files, p.width);
                changed = true;
            }
            if (changed) ReaderCache.write(app, r.key(), cache);
        }
        ReaderCache.trim(app);
    }

    @Override
    public void saveProgress(long key, int tile, int line, boolean done) {
        ChapterRef r = ref(key);
        if (r != null) ReaderProgress.save(app, r.key(), tile, line, done);
    }

    @Override
    public LicenseMetadata license(long key) {
        ChapterRef r = ref(key);
        return r == null ? null : policy.effective(r);
    }

    @Override
    public String takedownContact() {
        return policy != null ? policy.rules().contact : null;
    }

    @Override
    public String emptyText() {
        return "Ce chapitre n'a pas pu être chargé. Vérifie ta connexion et réessaie.";
    }
}
