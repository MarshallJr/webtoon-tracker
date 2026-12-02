package com.lois.webtoontracker;

import android.content.Context;

import com.lois.webtoontracker.reading.LicenseMetadata;

import java.io.File;
import java.util.List;

/**
 * Ce que lit le lecteur vertical ({@link CreationReaderActivity}) : tes créations, ou les chapitres d'une
 * source en ligne téléchargés dans un cache. Les chapitres sont repérés par une clé numérique propre à la
 * source ; les pages sont des tuiles locales, prêtes à afficher et à découper en cases.
 */
interface ReaderSource {

    /** Charge la liste des chapitres (réseau possible) : hors du fil principal. */
    void init(Context ctx) throws Exception;

    String seriesTitle();

    /** Tous les chapitres de la série, dans l'ordre de lecture. */
    List<CreationsDb.Chapter> chapters();

    /** Un chapitre, avec sa progression à jour ; null s'il n'existe plus. */
    CreationsDb.Chapter chapter(long key);

    /** Ses pages déjà prêtes (vide tant qu'un chapitre en ligne n'est pas téléchargé). */
    List<CreationsDb.Page> pages(long key);

    File tileFile(CreationsDb.Page page, int tile);

    /** Pages là (et découpage calculé, en rythme aéré) : on peut afficher tout de suite. */
    boolean ready(long key, boolean airy);

    /** Télécharge et/ou découpe ce qui manque : hors du fil principal. */
    void prepare(Context ctx, long key, boolean airy) throws Exception;

    void saveProgress(long key, int tile, int line, boolean done);

    /** Droits et crédits à afficher ; null pour tes propres créations. */
    LicenseMetadata license(long key);

    /** Où demander un retrait (null : sans objet). */
    String takedownContact();

    /** Message d'un chapitre sans pages. */
    String emptyText();
}
