package com.lois.webtoontracker.reading;

import java.util.List;

/**
 * Les chapitres d'une série, chacun avec ses droits ({@link LicenseMetadata}), dans l'ordre de lecture.
 * Un chapitre sans droit établi peut être renvoyé (pour être compté), mais il n'est jamais lu ni lié :
 * c'est {@link ReadingPolicy} qui décide de ce qui s'affiche.
 */
public interface ChapterProvider {
    String id();

    /** language : langue préférée (code ISO, « fr »), null : celle de la source. */
    List<ChapterRef> chapters(String seriesId, String language) throws ProviderException;
}
