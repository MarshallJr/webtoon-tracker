package com.lois.webtoontracker.reading;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Les sources connues, chacune sous son identifiant. Une source implémente une, deux ou les trois
 * interfaces : un catalogue seul (fiches), des chapitres (droits, redirections), un lecteur (pages).
 * Ajouter une source = une classe de plus, enregistrée ici ; rien d'autre ne change.
 */
public final class ProviderRegistry {

    private final Map<String, CatalogProvider> catalogs = new LinkedHashMap<>();
    private final Map<String, ChapterProvider> chapters = new LinkedHashMap<>();
    private final Map<String, ReaderProvider> readers = new LinkedHashMap<>();
    private final Map<String, Object> byId = new LinkedHashMap<>();

    /** Enregistre une source (remplace celle du même identifiant). */
    public synchronized ProviderRegistry register(Object provider) {
        String id = idOf(provider);
        if (id == null) throw new IllegalArgumentException("pas une source : " + provider);
        unregister(id);
        if (provider instanceof CatalogProvider) catalogs.put(id, (CatalogProvider) provider);
        if (provider instanceof ChapterProvider) chapters.put(id, (ChapterProvider) provider);
        if (provider instanceof ReaderProvider) readers.put(id, (ReaderProvider) provider);
        byId.put(id, provider);
        return this;
    }

    public synchronized void unregister(String id) {
        catalogs.remove(id);
        chapters.remove(id);
        readers.remove(id);
        byId.remove(id);
    }

    public synchronized CatalogProvider catalog(String id) {
        return catalogs.get(id);
    }

    public synchronized ChapterProvider chapters(String id) {
        return chapters.get(id);
    }

    public synchronized ReaderProvider reader(String id) {
        return readers.get(id);
    }

    public synchronized List<String> ids() {
        return new ArrayList<>(byId.keySet());
    }

    /** Identifiant commun aux interfaces implémentées ; incohérent : refusé. */
    static String idOf(Object p) {
        String id = null;
        if (p instanceof CatalogProvider) id = same(id, ((CatalogProvider) p).id());
        if (p instanceof ChapterProvider) id = same(id, ((ChapterProvider) p).id());
        if (p instanceof ReaderProvider) id = same(id, ((ReaderProvider) p).id());
        return id;
    }

    private static String same(String a, String b) {
        if (b == null || b.isEmpty()) throw new IllegalArgumentException("identifiant vide");
        if (a != null && !a.equals(b)) throw new IllegalArgumentException("identifiants différents : " + a + " / " + b);
        return b;
    }
}
