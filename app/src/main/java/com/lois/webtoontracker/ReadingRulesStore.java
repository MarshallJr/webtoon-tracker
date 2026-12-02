package com.lois.webtoontracker;

import android.content.Context;

import com.lois.webtoontracker.reading.ReadingRules;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Règles de lecture (groupes validés, retraits) : celles livrées avec l'appli, remplacées par celles du
 * dépôt dès qu'elles sont plus récentes. Relues au plus toutes les 6 h, à l'ouverture d'un écran de lecture.
 */
final class ReadingRulesStore {

    private ReadingRulesStore() {
    }

    static final String ASSET = "reading-policy.json";
    static final String REMOTE =
            "https://raw.githubusercontent.com/MarshallJr/webtoon-tracker/main/app/src/main/assets/" + ASSET;
    private static final long EVERY_MS = 6 * 3_600_000L;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static ReadingRules rules;
    private static long checkedAt;
    private static boolean frozen;   // tests : pas de réseau

    static synchronized ReadingRules get(Context ctx) {
        if (rules == null) {
            ReadingRules bundled = ReadingRules.parse(asset(ctx));
            ReadingRules saved = ReadingRules.parse(read(local(ctx)));
            rules = ReadingRules.newest(bundled, saved);
        }
        return rules;
    }

    /** Relit le fichier du dépôt en arrière-plan si la dernière lecture date. */
    static void refresh(Context ctx) {
        Context app = ctx.getApplicationContext();
        synchronized (ReadingRulesStore.class) {
            if (frozen || System.currentTimeMillis() - checkedAt < EVERY_MS) return;
            checkedAt = System.currentTimeMillis();
        }
        IO.execute(() -> {
            String json = download();
            ReadingRules remote = ReadingRules.parse(json);
            if (remote == null) return;
            synchronized (ReadingRulesStore.class) {
                ReadingRules current = get(app);
                if (remote.revision < current.revision) return;
                rules = remote;
            }
            write(local(app), json);
        });
    }

    /** Tests : règles fixes, sans réseau (null : on revient au fichier livré). */
    static synchronized void setForTests(ReadingRules r) {
        rules = r;
        frozen = r != null;
    }

    private static File local(Context ctx) {
        return new File(ctx.getFilesDir(), ASSET);
    }

    private static String asset(Context ctx) {
        try (InputStream in = ctx.getAssets().open(ASSET)) {
            return readAll(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static String read(File f) {
        try {
            return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static void write(File f, String json) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // on réessaiera à la prochaine lecture
        }
    }

    private static String download() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(REMOTE).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "WebtoonTracker (Android; règles de lecture)");
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                return readAll(in);
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (bo.size() + n > 512 * 1024) throw new java.io.IOException("trop grand");
            bo.write(buf, 0, n);
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }
}
