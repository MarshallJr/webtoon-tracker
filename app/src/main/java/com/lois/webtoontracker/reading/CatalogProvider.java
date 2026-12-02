package com.lois.webtoontracker.reading;

import java.util.List;

/** Une source de fiches : recherche et détail d'une série. Ne donne jamais de pages. */
public interface CatalogProvider {
    String id();

    /** Nom affiché (« MangaDex », « Pepper&Carrot »). */
    String name();

    /** Une page de résultats ; offset : nombre de résultats déjà affichés. */
    List<SeriesRef> search(String query, int offset) throws ProviderException;

    SeriesRef series(String seriesId) throws ProviderException;
}
