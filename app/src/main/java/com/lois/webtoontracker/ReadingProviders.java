package com.lois.webtoontracker;

import android.content.Context;

import com.lois.webtoontracker.reading.ChapterProvider;
import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.ProviderException;
import com.lois.webtoontracker.reading.ProviderRegistry;
import com.lois.webtoontracker.reading.ReadingPolicy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Les sources de l'appli, branchées une fois :
 * <ul>
 *   <li>{@link MangaDexProvider} : catalogue, et lecture des seuls chapitres d'éditeurs validés ;</li>
 *   <li>{@link PepperCarrotProvider} : webcomic sous licence libre (CC BY 4.0), lecture complète ;</li>
 *   <li>{@link CreationsProvider} : tes créations ;</li>
 *   <li>les plateformes officielles (WEBTOON, Tapas, Piccoma…) restent dans « Où lire » : redirection.</li>
 * </ul>
 * Une nouvelle source : une classe qui implémente CatalogProvider / ChapterProvider / ReaderProvider,
 * ajoutée dans {@link #registry}.
 */
final class ReadingProviders {

    private ReadingProviders() {
    }

    private static ProviderRegistry registry;
    private static final Map<String, Cached> CHAPTERS = new HashMap<>();
    private static final long CHAPTERS_TTL = 10 * 60_000L;

    private static final class Cached {
        final List<ChapterRef> list;
        final long at;

        Cached(List<ChapterRef> list, long at) {
            this.list = list;
            this.at = at;
        }
    }

    static synchronized ProviderRegistry registry(Context ctx) {
        if (registry == null) {
            Context app = ctx.getApplicationContext();
            registry = new ProviderRegistry()
                    .register(new MangaDexProvider(app))
                    .register(new PepperCarrotProvider())
                    .register(new CreationsProvider(app));
        }
        return registry;
    }

    /** Tests : sources de remplacement (null : les vraies). */
    static synchronized void setForTests(ProviderRegistry r) {
        registry = r;
        CHAPTERS.clear();
    }

    static ReadingPolicy policy(Context ctx) {
        ReadingRulesStore.refresh(ctx);
        return new ReadingPolicy(ReadingRulesStore.get(ctx));
    }

    /** Chapitres d'une série, gardés 10 min (l'écran de la série puis le lecteur ne refont pas la requête). */
    static List<ChapterRef> chapters(Context ctx, String provider, String series, String lang) throws ProviderException {
        String key = provider + "|" + series + "|" + lang;
        synchronized (CHAPTERS) {
            Cached c = CHAPTERS.get(key);
            if (c != null && System.currentTimeMillis() - c.at < CHAPTERS_TTL) return c.list;
        }
        ChapterProvider cp = registry(ctx).chapters(provider);
        if (cp == null) throw new ProviderException("Source inconnue : " + provider, 0, false);
        List<ChapterRef> list = cp.chapters(series, lang);
        synchronized (CHAPTERS) {
            CHAPTERS.put(key, new Cached(list, System.currentTimeMillis()));
        }
        return list;
    }
}
