package com.lois.webtoontracker;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** « Mes créations » : la liste de tes propres séries, à créer ou à importer depuis un ZIP. */
public class CreationsActivity extends AppCompatActivity {

    private CreationsDb db;
    private final List<CreationsDb.Series> items = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private ActivityResultLauncher<String[]> importZip;

    public static void open(Context ctx) {
        ctx.startActivity(new Intent(ctx, CreationsActivity.class));
    }

    /** Ligne de la carte d'entrée dans la Bibliothèque ; null si rien n'a encore été créé. */
    static String summary(Context ctx) {
        if (!ctx.getDatabasePath("creations.db").exists()) return null;   // pas de base créée pour rien
        List<CreationsDb.Series> all = CreationsDb.get(ctx).series();
        if (all.isEmpty()) return null;
        int chapters = 0;
        for (CreationsDb.Series s : all) chapters += s.chapters;
        return ChapterPagesActivity.plural(all.size(), "série", "séries") + " · "
                + ChapterPagesActivity.plural(chapters, "chapitre", "chapitres");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_creations);
        db = CreationsDb.get(this);
        View root = findViewById(R.id.crRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        RecyclerView list = findViewById(R.id.crList);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        importZip = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onZipPicked);

        findViewById(R.id.crBack).setOnClickListener(v -> finish());
        findViewById(R.id.crAdd).setOnClickListener(v -> newSeries());
        findViewById(R.id.crEmptyAdd).setOnClickListener(v -> newSeries());
        View.OnClickListener imp = v -> importZip.launch(
                new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        findViewById(R.id.crImport).setOnClickListener(imp);
        findViewById(R.id.crEmptyImport).setOnClickListener(imp);
        Anim.pressAll(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        items.clear();
        items.addAll(db.series());
        adapter.notifyDataSetChanged();
        findViewById(R.id.crEmpty).setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.crCount)).setText(items.isEmpty() ? "Tes planches, lues comme un webtoon"
                : ChapterPagesActivity.plural(items.size(), "série", "séries"));
    }

    private void newSeries() {
        LinearLayout box = CreationActivity.form(this);
        EditText title = CreationActivity.field(box, "Titre de la série", "", false);
        EditText author = CreationActivity.field(box, "Auteur (facultatif)", "", false);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Nouvelle série")
                .setView(box)
                .setPositiveButton("Créer", (d, w) -> {
                    String t = title.getText().toString().trim();
                    if (t.isEmpty()) return;
                    long id = db.addSeries(t, author.getText().toString().trim(), "");
                    CreationActivity.open(this, id);
                })
                .setNegativeButton("Annuler", null)
                .show();
        title.requestFocus();
    }

    private void onZipPicked(Uri uri) {
        if (uri == null) return;
        Context app = getApplicationContext();
        ProgressBox box = ProgressBox.show(this, "Import du ZIP", "Lecture du fichier…");
        new Thread(() -> {
            CreationZip.Result r = null;
            String error = null;
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("Fichier illisible");
                r = CreationZip.importZip(app, in, CreationImport.displayName(app, uri), -1,
                        (done, total) -> runOnUiThread(() -> box.update(done, total)));
            } catch (Exception e) {
                error = e.getMessage();
            }
            CreationZip.Result res = r;
            String err = error;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                box.dismiss();
                if (res == null) {
                    Toast.makeText(this, err != null ? err : "Import impossible", Toast.LENGTH_LONG).show();
                    return;
                }
                Toast.makeText(this, importMessage(db, res), Toast.LENGTH_LONG).show();
                reload();
                CreationActivity.open(this, res.seriesId);
            });
        }).start();
    }

    /** « Chapitre ajouté à « Index des Cendres » · 6 planches », ou « « X » créée · … ». */
    static String importMessage(CreationsDb db, CreationZip.Result r) {
        CreationsDb.Series s = db.series(r.seriesId);
        String title = s != null ? s.title : "";
        String counts = ChapterPagesActivity.plural(r.chapters, "chapitre", "chapitres") + " · "
                + ChapterPagesActivity.plural(r.pages, "planche", "planches");
        if (r.appended) {
            return (r.chapters > 1 ? r.chapters + " chapitres ajoutés" : "Chapitre ajouté") + " à « " + title + " » · "
                    + ChapterPagesActivity.plural(r.pages, "planche", "planches");
        }
        return "« " + title + " » créée · " + counts;
    }

    private void resume(CreationsDb.Series s) {
        CreationsDb.Chapter ch = db.resumeChapter(s.id);
        if (ch == null || ch.pages == 0) {
            CreationActivity.open(this, s.id);
        } else {
            CreationReaderActivity.open(this, ch.id, ch.done ? 0 : -1);
        }
    }

    private final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView cover;
            final TextView avatar, title, meta, status;

            Holder(View v) {
                super(v);
                cover = v.findViewById(R.id.ciCover);
                avatar = v.findViewById(R.id.ciAvatar);
                title = v.findViewById(R.id.ciTitle);
                meta = v.findViewById(R.id.ciMeta);
                status = v.findViewById(R.id.ciStatus);
                v.setOnClickListener(x -> {
                    int i = getBindingAdapterPosition();
                    if (i >= 0) CreationActivity.open(CreationsActivity.this, items.get(i).id);
                });
                v.findViewById(R.id.ciPlay).setOnClickListener(x -> {
                    int i = getBindingAdapterPosition();
                    if (i >= 0) resume(items.get(i));
                });
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int type) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_creation, parent, false));
        }

        @Override
        public void onBindViewHolder(Holder h, int position) {
            CreationsDb.Series s = items.get(position);
            h.title.setText(s.title);
            h.meta.setText(ChapterPagesActivity.plural(s.chapters, "chapitre", "chapitres") + " · "
                    + ChapterPagesActivity.plural(s.pages, "planche", "planches"));
            CreationsDb.Chapter ch = db.resumeChapter(s.id);
            if (ch == null) {
                h.status.setText("Aucun chapitre");
            } else if (ch.started()) {
                h.status.setText("Reprendre : " + ch.title);
            } else if (s.lastChapter == 0) {
                h.status.setText("Pas encore lu");
            } else {
                h.status.setText("À lire : " + ch.title);
            }
            CreationActivity.bindCover(CreationsActivity.this, s, h.cover, h.avatar, 160);
        }
    }
}
