package com.lois.webtoontracker;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.ChapterRef;
import com.lois.webtoontracker.reading.LicenseMetadata;
import com.lois.webtoontracker.reading.ReadingPolicy;
import com.lois.webtoontracker.reading.SeriesRef;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Une série d'une source en ligne, telle que la politique de lecture la laisse voir : les chapitres
 * lisibles ici (avec reprise), les plateformes officielles où lire le reste, et le nombre de chapitres
 * non proposés (traductions de fans, retraits), sans titre ni lien.
 */
public class ProviderSeriesActivity extends AppCompatActivity {

    static final String EXTRA_PROVIDER = "provider", EXTRA_SERIES = "series", EXTRA_TITLE = "title";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private String provider, seriesId, title, lang = "fr";
    private ReadingPolicy.View view;

    public static void open(Context ctx, String provider, String seriesId, String title) {
        ctx.startActivity(new Intent(ctx, ProviderSeriesActivity.class).putExtra(EXTRA_PROVIDER, provider)
                .putExtra(EXTRA_SERIES, seriesId).putExtra(EXTRA_TITLE, title));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_provider_series);
        View root = findViewById(R.id.psRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        provider = getIntent().getStringExtra(EXTRA_PROVIDER);
        seriesId = getIntent().getStringExtra(EXTRA_SERIES);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        ((TextView) findViewById(R.id.psTitle)).setText(title);
        findViewById(R.id.psBack).setOnClickListener(v -> finish());
        CatalogProvider cat = ReadingProviders.registry(this).catalog(provider);
        ((TextView) findViewById(R.id.psCredit)).setText(cat != null ? "Données : " + cat.name() : "");
        Anim.pressAll(root);
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (view != null) bindChapters();   // retour du lecteur : états lus / en cours
    }

    private void load() {
        Context app = getApplicationContext();
        IO.execute(() -> {
            SeriesRef s = null;
            ReadingPolicy.View v = null;
            Exception err = null;
            try {
                CatalogProvider cat = ReadingProviders.registry(app).catalog(provider);
                if (cat != null) s = cat.series(seriesId);
            } catch (Exception ignored) {
                // la fiche est facultative : on garde le titre reçu
            }
            try {
                List<ChapterRef> all = ReadingProviders.chapters(app, provider, seriesId, lang);
                v = ReadingProviders.policy(app).view(all);
            } catch (Exception e) {
                err = e;
            }
            SeriesRef series = s;
            ReadingPolicy.View result = v;
            Exception failure = err;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (series != null) bindSeries(series);
                if (failure != null || result == null) {
                    ((TextView) findViewById(R.id.psStatus)).setText("Chargement impossible : vérifie ta connexion.");
                    return;
                }
                view = result;
                bindChapters();
            });
        });
    }

    private void bindSeries(SeriesRef s) {
        title = s.title;
        ((TextView) findViewById(R.id.psTitle)).setText(s.title);
        TextView author = findViewById(R.id.psAuthor);
        String who = s.author;
        if (s.publisher != null && (who == null || !who.contains(s.publisher))) {
            who = who == null ? s.publisher : who + " · " + s.publisher;
        }
        author.setText(who != null ? who : "");
        TextView desc = findViewById(R.id.psDesc);
        desc.setVisibility(s.description != null ? View.VISIBLE : View.GONE);
        desc.setText(s.description);
        if (s.license != null && s.license.licenseName != null) {
            TextView lic = findViewById(R.id.psLicense);
            lic.setVisibility(View.VISIBLE);
            lic.setText("Licence libre · " + s.license.licenseName);
        }
        String cover = s.coverUrl;
        if (cover == null && PepperCarrotProvider.ID.equals(provider)) {
            cover = PepperCarrotProvider.coverUrl("ep01_Potion-of-Flight", "fr", "01");
        }
        NetImages.load((ImageView) findViewById(R.id.psCover), cover, "#2A2450");
    }

    private String word() {
        return PepperCarrotProvider.ID.equals(provider) ? "Épisode" : "Chapitre";
    }

    private void bindChapters() {
        TextView status = findViewById(R.id.psStatus);
        LinearLayout list = findViewById(R.id.psChapters);
        list.removeAllViews();
        int n = view.readable.size();
        findViewById(R.id.psReadableTitle).setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        if (n == 0) {
            status.setVisibility(View.VISIBLE);
            status.setText(view.elsewhere.isEmpty()
                    ? "Aucun chapitre lisible dans l'appli : les droits ne le permettent pas."
                    : "Aucun chapitre lisible dans l'appli. Tu peux le lire sur une plateforme officielle :");
        } else {
            status.setVisibility(View.GONE);
        }

        ChapterRef resume = null;
        boolean anyStarted = false;
        for (int i = 0; i < n; i++) {
            ChapterRef c = view.readable.get(i);
            int[] p = ReaderProgress.load(this, c.key());
            boolean done = p != null && p[2] == 1, started = p != null && !done;
            if (p != null) anyStarted = true;
            if (resume == null && !done) resume = c;
            View row = LayoutInflater.from(this).inflate(R.layout.item_provider_chapter, list, false);
            ((TextView) row.findViewById(R.id.pcNumber)).setText(c.number != null ? c.number : String.valueOf(i + 1));
            ((TextView) row.findViewById(R.id.pcTitle)).setText(c.title != null ? c.title : word() + " " + (i + 1));
            StringBuilder sub = new StringBuilder(done ? "Lu" : started ? "En cours" : "");
            if (c.pages > 0) sub.append(sub.length() > 0 ? " · " : "").append(ChapterPagesActivity.plural(c.pages, "page", "pages"));
            if (c.language != null) sub.append(sub.length() > 0 ? " · " : "").append(c.language.toUpperCase(Locale.ROOT));
            ((TextView) row.findViewById(R.id.pcSub)).setText(sub);
            ((ImageView) row.findViewById(R.id.pcIcon)).setImageResource(done ? R.drawable.ic_check : R.drawable.ic_play);
            row.setOnClickListener(v -> read(c));
            Anim.press(row);
            list.addView(row);
        }
        MaterialButton read = findViewById(R.id.psRead);
        read.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        if (n > 0) {
            ChapterRef target = resume != null ? resume : view.readable.get(0);
            read.setText(!anyStarted ? "Commencer la lecture" : resume == null ? "Relire depuis le début"
                    : "Reprendre · " + target.label(word()));
            read.setOnClickListener(v -> read(target));
        }

        LinearLayout elsewhere = findViewById(R.id.psElsewhere);
        elsewhere.removeAllViews();
        findViewById(R.id.psElsewhereTitle).setVisibility(view.elsewhere.isEmpty() ? View.GONE : View.VISIBLE);
        for (Map.Entry<String, List<ChapterRef>> e : view.elsewhere.entrySet()) {
            List<ChapterRef> l = e.getValue();
            ChapterRef last = l.get(l.size() - 1);   // le plus récent : la plateforme mène aux autres
            LicenseMetadata m = last.license;
            View row = LayoutInflater.from(this).inflate(R.layout.item_provider_chapter, elsewhere, false);
            ((TextView) row.findViewById(R.id.pcNumber)).setText(e.getKey().substring(0, 1).toUpperCase(Locale.ROOT));
            ((TextView) row.findViewById(R.id.pcTitle)).setText(e.getKey());
            ((TextView) row.findViewById(R.id.pcSub)).setText(ChapterPagesActivity.plural(l.size(), "chapitre", "chapitres")
                    + " · lecture sur la plateforme");
            ((ImageView) row.findViewById(R.id.pcIcon)).setImageResource(R.drawable.ic_outward);
            row.setOnClickListener(v -> openUrl(m.redirectUrl));
            Anim.press(row);
            elsewhere.addView(row);
        }

        TextView hidden = findViewById(R.id.psHidden);
        StringBuilder h = new StringBuilder();
        if (view.unverified > 0) {
            h.append(ChapterPagesActivity.plural(view.unverified, "chapitre n'est pas proposé", "chapitres ne sont pas proposés"))
                    .append(" : traductions non officielles, ou éditeur pas encore validé.");
        }
        if (view.withdrawn > 0) {
            h.append(h.length() > 0 ? "\n" : "").append(ChapterPagesActivity.plural(view.withdrawn,
                    "chapitre retiré", "chapitres retirés")).append(" à la demande de l'ayant droit.");
        }
        hidden.setVisibility(h.length() > 0 ? View.VISIBLE : View.GONE);
        hidden.setText(h);
    }

    private void read(ChapterRef c) {
        startActivity(CreationReaderActivity.providerIntent(this, provider, seriesId, title, c.id, lang));
    }

    private void openUrl(String url) {
        if (url == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "Aucune appli pour ouvrir ce lien", Toast.LENGTH_SHORT).show();
        }
    }
}
