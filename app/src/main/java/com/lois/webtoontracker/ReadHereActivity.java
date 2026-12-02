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

import com.lois.webtoontracker.reading.CatalogProvider;
import com.lois.webtoontracker.reading.SeriesRef;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * « Lire dans l'appli » : tout ce que les droits permettent de lire ici, au même endroit. Pepper&Carrot
 * (licence libre), les séries mises en ligne sur MangaDex par leur éditeur (groupes validés), tes
 * créations. Le reste du catalogue garde sa redirection vers les plateformes officielles.
 */
public class ReadHereActivity extends AppCompatActivity {

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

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
        findViewById(R.id.rhPepper).setOnClickListener(v ->
                ProviderSeriesActivity.open(this, PepperCarrotProvider.ID, PepperCarrotProvider.SERIES, "Pepper&Carrot"));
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
        NetImages.load(findViewById(R.id.rhPepperCover), PepperCarrotProvider.coverUrl("ep01_Potion-of-Flight", "fr", "01"),
                "#2A2450");
        Anim.pressAll(root);
        loadPublishers();
    }

    /** Séries des éditeurs validés (MangaDex, une requête par éditeur). */
    private void loadPublishers() {
        TextView status = findViewById(R.id.rhMdStatus);
        LinearLayout list = findViewById(R.id.rhMdList);
        ReadingRulesStore.refresh(this);
        Context app = getApplicationContext();
        IO.execute(() -> {
            List<SeriesRef> series = null;
            try {
                CatalogProvider md = ReadingProviders.registry(app).catalog(MangaDexProvider.ID);
                if (md instanceof MangaDexProvider) series = ((MangaDexProvider) md).readableSeries();
            } catch (Exception ignored) {
                // affiché ci-dessous
            }
            List<SeriesRef> found = series;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                list.removeAllViews();
                if (found == null) {
                    status.setText("MangaDex injoignable pour l'instant. Réessaie plus tard.");
                    return;
                }
                status.setText(found.isEmpty() ? "Aucune série d'éditeur validé pour l'instant."
                        : ChapterPagesActivity.plural(found.size(), "série", "séries")
                        + " mises en ligne par leur éditeur, en anglais");
                for (int i = 0; i < found.size(); i++) {
                    SeriesRef s = found.get(i);
                    View row = LayoutInflater.from(this).inflate(R.layout.item_read_series, list, false);
                    ((TextView) row.findViewById(R.id.irsTitle)).setText(s.title);
                    ((TextView) row.findViewById(R.id.irsSub)).setText(s.publisher != null ? s.publisher : s.author);
                    NetImages.load((ImageView) row.findViewById(R.id.irsCover), s.coverUrl, "#2A2450");
                    row.setOnClickListener(v -> ProviderSeriesActivity.open(this, MangaDexProvider.ID, s.id, s.title));
                    list.addView(row);
                    Anim.press(row);
                    if (i < 8) Anim.enter(row, i);
                }
            });
        });
    }
}
