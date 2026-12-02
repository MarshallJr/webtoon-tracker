package com.lois.webtoontracker;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.ChapterProvider;
import com.lois.webtoontracker.reading.SeriesRef;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * « Lire dans l'appli » : tout ce que les droits permettent de lire ici, en grille de cartes (3 par rangée,
 * 4 sur grand écran) avec la note et le nombre de chapitres. Pepper&Carrot (licence libre), puis les séries
 * mises en ligne sur MangaDex par leur éditeur (groupes validés) ; tes créations ont leur carte à part.
 * Notes et nombres de chapitres sont gardés 24 h : MangaDex n'est parcouru qu'une fois par jour.
 */
public class ReadHereActivity extends AppCompatActivity {

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final String PREFS = "read_here", KEY_STATS = "stats";
    private static final long STATS_TTL = 24 * 3_600_000L;

    private final List<SeriesRef> items = new ArrayList<>();

    public static void open(Context ctx) {
        ctx.startActivity(new Intent(ctx, ReadHereActivity.class));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_read_here);
        View root = findViewById(R.id.rhRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        findViewById(R.id.rhBack).setOnClickListener(v -> finish());
        findViewById(R.id.rhCreations).setOnClickListener(v -> CreationsActivity.open(this));
        findViewById(R.id.rhTakedown).setOnClickListener(v -> {
            String contact = ReadingRulesStore.get(this).contact;
            if (contact == null) return;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(contact)));
            } catch (Exception e) {
                Toast.makeText(this, "Aucune appli pour ouvrir ce lien", Toast.LENGTH_SHORT).show();
            }
        });
        Anim.pressAll(root);

        items.add(pepper());   // tout de suite, le reste arrive du réseau
        bindGrid();
        load();
    }

    private static SeriesRef pepper() {
        SeriesRef p = new SeriesRef(PepperCarrotProvider.ID, PepperCarrotProvider.SERIES, "Pepper&Carrot");
        p.author = "David Revoy";
        p.coverUrl = PepperCarrotProvider.coverUrl("ep01_Potion-of-Flight", "fr", "01");
        p.license = PepperCarrotProvider.license(null, "fr").build();
        return p;
    }

    /** Séries des éditeurs validés, puis notes et nombres de chapitres (cache d'un jour). */
    private void load() {
        ReadingRulesStore.refresh(this);
        Context app = getApplicationContext();
        IO.execute(() -> {
            int episodes = 0;
            try {
                ChapterProvider pc = ReadingProviders.registry(app).chapters(PepperCarrotProvider.ID);
                if (pc != null) episodes = pc.chapters(PepperCarrotProvider.SERIES, "fr").size();
            } catch (Exception ignored) {
                // carte sans nombre
            }
            List<SeriesRef> series = null;
            MangaDexProvider md = mangadex(app);
            try {
                if (md != null) series = md.readableSeries();
            } catch (Exception ignored) {
                // affiché ci-dessous
            }
            int eps = episodes;
            List<SeriesRef> found = series;
            boolean fresh = found != null && applyCached(app, found);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                items.get(0).chapters = eps;
                if (found != null) {
                    items.subList(1, items.size()).clear();
                    items.addAll(found);
                }
                bindGrid();
                bindStatus(found);
            });
            if (found == null || found.isEmpty() || fresh) return;
            try {   // notes (une requête), puis nombre de chapitres (un passage par éditeur)
                List<String> ids = new ArrayList<>();
                for (SeriesRef s : found) ids.add(s.id);
                Map<String, Integer> scores = md.scores(ids);
                Map<String, Integer> counts = md.readableChapterCounts();
                for (SeriesRef s : found) {
                    Integer sc = scores.get(s.id), n = counts.get(s.id);
                    s.score = sc != null ? sc : 0;
                    s.chapters = n != null ? n : 0;
                }
                saveCache(app, found);
                runOnUiThread(() -> {
                    if (!isDestroyed()) bindGrid();
                });
            } catch (Exception ignored) {
                // les cartes restent sans note ni nombre
            }
        });
    }

    private static MangaDexProvider mangadex(Context app) {
        CatalogProvider c = ReadingProviders.registry(app).catalog(MangaDexProvider.ID);
        return c instanceof MangaDexProvider ? (MangaDexProvider) c : null;
    }

    private void bindStatus(List<SeriesRef> found) {
        TextView status = findViewById(R.id.rhMdStatus);
        if (found == null) {
            status.setText("Pepper&Carrot en licence libre. MangaDex est injoignable pour l'instant : réessaie plus tard.");
        } else {
            status.setText("Pepper&Carrot en licence libre, et " + ChapterPagesActivity.plural(found.size(),
                    "série mise en ligne par son éditeur", "séries mises en ligne par leur éditeur") + " (en anglais)");
        }
    }

    // ------------------------------------------------------------------ grille

    /** 3 cartes par rangée sur téléphone, 4 dès que l'écran le permet. */
    int columns() {
        float d = getResources().getDisplayMetrics().density;
        int pad = getResources().getDimensionPixelSize(R.dimen.page_padding);
        int widthDp = Math.round((getResources().getDisplayMetrics().widthPixels - 2f * pad) / d);
        return widthDp >= 520 ? 4 : 3;
    }

    private void bindGrid() {
        LinearLayout grid = findViewById(R.id.rhGrid);
        grid.removeAllViews();
        int cols = columns();
        int gap = Math.round(10 * getResources().getDisplayMetrics().density);
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = i == 0 ? gap / 2 : gap + gap / 2;
                grid.addView(row, lp);
            }
            View card = card(row, items.get(i));
            ((LinearLayout.LayoutParams) card.getLayoutParams()).setMarginEnd(i % cols == cols - 1 ? 0 : gap);
            row.addView(card);
            if (i < 12) Anim.enter(card, i);
        }
        if (row != null) {   // dernière rangée incomplète : les cartes gardent leur largeur
            for (int k = row.getChildCount(); k < cols; k++) {
                Space s = new Space(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1);
                if (k < cols - 1) lp.setMarginEnd(gap);
                row.addView(s, lp);
            }
        }
    }

    private View card(LinearLayout row, SeriesRef s) {
        View v = LayoutInflater.from(this).inflate(R.layout.item_read_card, row, false);
        ((TextView) v.findViewById(R.id.rcTitle)).setText(s.title);
        TextView avatar = v.findViewById(R.id.rcAvatar);
        avatar.setText(SeriesAdapter.initialFor(s.title));
        NetImages.load((ImageView) v.findViewById(R.id.rcCover), s.coverUrl, "#00000000");
        TextView score = v.findViewById(R.id.rcScore);
        score.setVisibility(s.score > 0 ? View.VISIBLE : View.GONE);
        if (s.score > 0) score.setText(SeriesAdapter.formatScore(s.score));
        boolean pepper = PepperCarrotProvider.ID.equals(s.providerId);
        TextView meta = v.findViewById(R.id.rcMeta);
        meta.setText(s.chapters > 0 ? ChapterPagesActivity.plural(s.chapters, pepper ? "épisode" : "chapitre",
                pepper ? "épisodes" : "chapitres") : (s.publisher != null ? s.publisher : s.author != null ? s.author : ""));
        TextView badge = v.findViewById(R.id.rcBadge);
        if (pepper) {
            badge.setVisibility(View.VISIBLE);
            Marks.bindPill(badge, "bien");
            badge.setText("Libre");
        } else {
            badge.setVisibility(View.GONE);
        }
        v.setContentDescription(s.title);
        v.setOnClickListener(x -> ProviderSeriesActivity.open(this, s.providerId, s.id, s.title));
        Anim.press(v);
        return v;
    }

    // ------------------------------------------------------------------ cache des notes et chapitres

    /** Notes et nombres gardés depuis moins d'un jour : appliqués, et true (pas besoin de MangaDex). */
    private static boolean applyCached(Context ctx, List<SeriesRef> series) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, MODE_PRIVATE);
        try {
            JSONObject o = new JSONObject(p.getString(KEY_STATS, "{}"));
            JSONObject sc = o.optJSONObject("scores"), ch = o.optJSONObject("chapters");
            if (sc == null || ch == null) return false;
            for (SeriesRef s : series) {
                s.score = sc.optInt(s.id, 0);
                s.chapters = ch.optInt(s.id, 0);
            }
            boolean sameRules = o.optInt("revision", -1) == ReadingRulesStore.get(ctx).revision;
            return sameRules && System.currentTimeMillis() - o.optLong("at", 0) < STATS_TTL;
        } catch (Exception e) {
            return false;
        }
    }

    private static void saveCache(Context ctx, List<SeriesRef> series) {
        try {
            JSONObject sc = new JSONObject(), ch = new JSONObject();
            for (SeriesRef s : series) {
                if (s.score > 0) sc.put(s.id, s.score);
                if (s.chapters > 0) ch.put(s.id, s.chapters);
            }
            JSONObject o = new JSONObject().put("at", System.currentTimeMillis())
                    .put("revision", ReadingRulesStore.get(ctx).revision).put("scores", sc).put("chapters", ch);
            ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_STATS, o.toString()).apply();
        } catch (Exception ignored) {
            // on recomptera
        }
    }

    /** Tests : oublie les notes et nombres gardés. */
    static void clearCache(Context ctx) {
        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().commit();
    }
}
