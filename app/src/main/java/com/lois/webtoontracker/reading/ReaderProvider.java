package com.lois.webtoontracker.reading;

import java.io.File;
import java.util.List;

/**
 * Les pages d'un chapitre lisible dans l'appli. N'est appelé que pour un chapitre en mode
 * {@link LicenseMetadata.Mode#INTEGRATED} (vérifié par {@link ReadingPolicy}). La source applique ses
 * propres règles réseau (User-Agent, débit, signalement des serveurs).
 */
public interface ReaderProvider {
    String id();

    /** Les pages, dans l'ordre. */
    List<PageRef> pages(ChapterRef chapter) throws ProviderException;

    /** Télécharge une page dans dest (écrasé). Adresse expirée ou serveur en panne : retryable. */
    void download(PageRef page, File dest) throws ProviderException;
}
