package com.lois.webtoontracker;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Une série de « Mes créations » : couverture, reprise de lecture, chapitres réordonnables, personnages. */
public class CreationActivity extends AppCompatActivity {

    static final String EXTRA_SERIES = "series";

    private long seriesId;
    private CreationsDb db;
    private CreationsDb.Series series;
    private final List<CreationsDb.Chapter> chapters = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private ItemTouchHelper dragger;
    private ActivityResultLauncher<PickVisualMediaRequest> pickCover;
    private ActivityResultLauncher<String> exportZip;
    private ActivityResultLauncher<String[]> importZip;

    public static void open(Context ctx, long seriesId) {
        ctx.startActivity(new Intent(ctx, CreationActivity.class).putExtra(EXTRA_SERIES, seriesId));
    }

    interface TextResult {
        void on(String text);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_creation);
        db = CreationsDb.get(this);
        seriesId = getIntent().getLongExtra(EXTRA_SERIES, -1);
        View root = findViewById(R.id.cRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        RecyclerView list = findViewById(R.id.cChapters);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        dragger = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override
            public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder from, RecyclerView.ViewHolder to) {
                int a = from.getBindingAdapterPosition(), b = to.getBindingAdapterPosition();
                if (a < 0 || b < 0) return false;
                chapters.add(b, chapters.remove(a));
                adapter.notifyItemMoved(a, b);
                return true;
            }

            @Override
            public void onSwiped(RecyclerView.ViewHolder vh, int dir) {
            }

            @Override
            public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                List<Long> ids = new ArrayList<>();
                for (CreationsDb.Chapter c : chapters) ids.add(c.id);
                db.orderChapters(ids);
                adapter.notifyItemRangeChanged(0, chapters.size());   // numéros à jour
                bindReadButton();
            }
        });
        dragger.attachToRecyclerView(list);

        pickCover = registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), this::onCoverPicked);
        exportZip = registerForActivityResult(new ActivityResultContracts.CreateDocument("application/zip"),
                this::onExportPicked);
        importZip = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onImportPicked);

        findViewById(R.id.cBack).setOnClickListener(v -> finish());
        findViewById(R.id.cMore).setOnClickListener(this::showMenu);
        findViewById(R.id.cCoverBox).setOnClickListener(v -> chooseCover());
        findViewById(R.id.cRead).setOnClickListener(v -> resume());
        findViewById(R.id.cAddChapter).setOnClickListener(v -> addChapter());
        findViewById(R.id.cAddCharacter).setOnClickListener(v -> editCharacter(null));
        TextView summary = findViewById(R.id.cSummary);
        summary.setOnClickListener(v -> summary.setMaxLines(summary.getMaxLines() == 4 ? 40 : 4));
        Anim.pressAll(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        series = db.series(seriesId);
        if (series == null) {
            finish();
            return;
        }
        ((TextView) findViewById(R.id.cTitle)).setText(series.title);
        TextView author = findViewById(R.id.cAuthor);
        author.setText(series.author);
        author.setVisibility(isBlank(series.author) ? View.GONE : View.VISIBLE);
        ((TextView) findViewById(R.id.cMeta)).setText(ChapterPagesActivity.plural(series.chapters, "chapitre", "chapitres")
                + " · " + ChapterPagesActivity.plural(series.pages, "planche", "planches"));
        TextView summary = findViewById(R.id.cSummary);
        summary.setText(series.summary);
        summary.setVisibility(isBlank(series.summary) ? View.GONE : View.VISIBLE);
        bindCover(this, series, findViewById(R.id.cCover), findViewById(R.id.cAvatar), 340);

        chapters.clear();
        chapters.addAll(db.chapters(seriesId));
        adapter.notifyDataSetChanged();
        findViewById(R.id.cChaptersEmpty).setVisibility(chapters.isEmpty() ? View.VISIBLE : View.GONE);
        findViewById(R.id.cChaptersHint).setVisibility(chapters.size() > 1 ? View.VISIBLE : View.GONE);
        bindReadButton();
        bindCharacters();
    }

    /** Vignette (couverture ou première planche) ou, à défaut, l'initiale du titre. */
    static void bindCover(Context ctx, CreationsDb.Series s, ImageView cover, TextView avatar, int width) {
        File f = CreationImport.thumbFile(ctx, s);
        String t = s.title == null ? "" : s.title.trim();
        avatar.setText(t.isEmpty() ? "?" : t.substring(0, 1).toUpperCase(java.util.Locale.FRANCE));
        cover.setVisibility(f != null ? View.VISIBLE : View.GONE);
        CreationImages.load(f, width, cover);
    }

    private void bindReadButton() {
        MaterialButton read = findViewById(R.id.cRead);
        CreationsDb.Chapter ch = db.resumeChapter(seriesId);
        read.setEnabled(ch != null);
        if (ch == null) {
            read.setText("Ajoute un chapitre pour lire");
        } else if (ch.started()) {
            read.setText("Reprendre · " + ch.title);
        } else if (series.lastChapter == 0) {
            read.setText("Commencer la lecture");
        } else {
            read.setText("Lire · " + ch.title);
        }
    }

    private void resume() {
        CreationsDb.Chapter ch = db.resumeChapter(seriesId);
        if (ch == null) return;
        if (ch.pages == 0) {
            ChapterPagesActivity.open(this, ch.id, true);
        } else {
            CreationReaderActivity.open(this, ch.id, ch.done ? 0 : -1);
        }
    }

    private void addChapter() {
        String title = "Chapitre " + (chapters.size() + 1);
        askText(this, "Nouveau chapitre", "Titre du chapitre", title, t -> {
            long id = db.addChapter(seriesId, t);
            ChapterPagesActivity.open(this, id, true);   // on choisit ses planches dans la foulée
        });
    }

    private void bindCharacters() {
        LinearLayout box = findViewById(R.id.cCharacters);
        box.removeAllViews();
        List<CreationsDb.Person> people = db.characters(seriesId);
        LayoutInflater inf = LayoutInflater.from(this);
        for (CreationsDb.Person p : people) {
            View row = inf.inflate(R.layout.item_creation_character, box, false);
            ((TextView) row.findViewById(R.id.peInitial)).setText(p.name.isEmpty() ? "?"
                    : p.name.substring(0, 1).toUpperCase(java.util.Locale.FRANCE));
            ((TextView) row.findViewById(R.id.peName)).setText(p.name);
            TextView role = row.findViewById(R.id.peRole);
            role.setText(p.role);
            role.setVisibility(isBlank(p.role) ? View.GONE : View.VISIBLE);
            TextView notes = row.findViewById(R.id.peNotes);
            notes.setText(p.notes);
            notes.setVisibility(isBlank(p.notes) ? View.GONE : View.VISIBLE);
            row.setOnClickListener(v -> editCharacter(p));
            box.addView(row);
        }
        findViewById(R.id.cCharactersEmpty).setVisibility(people.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void editCharacter(CreationsDb.Person p) {
        LinearLayout box = form(this);
        EditText name = field(box, "Nom", p != null ? p.name : "", false);
        EditText role = field(box, "Rôle (ex : protagoniste, rival)", p != null ? p.role : "", false);
        EditText notes = field(box, "Notes : apparence, caractère…", p != null ? p.notes : "", true);
        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(this)
                .setTitle(p == null ? "Nouveau personnage" : "Personnage")
                .setView(box)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    String r = role.getText().toString().trim(), no = notes.getText().toString().trim();
                    if (p == null) {
                        db.addCharacter(seriesId, n, r, no);
                    } else {
                        db.updateCharacter(p.id, n, r, no);
                    }
                    bindCharacters();
                })
                .setNegativeButton("Annuler", null);
        if (p != null) {
            b.setNeutralButton("Supprimer", (d, w) -> {
                db.deleteCharacter(p.id);
                bindCharacters();
            });
        }
        b.show();
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Modifier titre, auteur, résumé");
        m.getMenu().add(0, 2, 1, "Changer la couverture");
        if (series != null && series.hasCover) m.getMenu().add(0, 3, 2, "Retirer la couverture");
        m.getMenu().add(0, 6, 3, "Importer des chapitres (ZIP)");
        m.getMenu().add(0, 4, 4, "Exporter en ZIP");
        m.getMenu().add(0, 5, 5, "Supprimer la série");
        m.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    editInfo();
                    break;
                case 2:
                    chooseCover();
                    break;
                case 3:
                    CreationsDb.coverFile(this, seriesId).delete();
                    db.setHasCover(seriesId, false);
                    CreationImages.clear();
                    reload();
                    break;
                case 4:
                    exportZip.launch(fileName(series.title) + ".zip");
                    break;
                case 6:
                    importZip.launch(new String[]{"application/zip", "application/x-zip-compressed",
                            "application/octet-stream"});
                    break;
                default:
                    confirmDelete();
            }
            return true;
        });
        m.show();
    }

    private void editInfo() {
        LinearLayout box = form(this);
        EditText title = field(box, "Titre", series.title, false);
        EditText author = field(box, "Auteur (facultatif)", series.author, false);
        EditText summary = field(box, "Résumé (facultatif)", series.summary, true);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Ta série")
                .setView(box)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    String t = title.getText().toString().trim();
                    if (t.isEmpty()) return;
                    db.updateSeries(seriesId, t, author.getText().toString().trim(), summary.getText().toString().trim());
                    reload();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void chooseCover() {
        pickCover.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
    }

    private void onCoverPicked(Uri uri) {
        if (uri == null) return;
        Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try {
                CreationImport.saveCover(app, seriesId, () -> {
                    InputStream in = app.getContentResolver().openInputStream(uri);
                    if (in == null) throw new java.io.IOException("illisible");
                    return in;
                });
                ok = true;
            } catch (Exception e) {
                ok = false;
            }
            boolean done = ok;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (!done) Toast.makeText(this, "Image illisible", Toast.LENGTH_SHORT).show();
                CreationImages.clear();
                reload();
            });
        }).start();
    }

    private void onExportPicked(Uri uri) {
        if (uri == null) return;
        Context app = getApplicationContext();
        Toast.makeText(this, "Export en cours…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String msg;
            try (OutputStream out = app.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("fichier");
                CreationZip.export(app, seriesId, out);
                msg = "Série exportée";
            } catch (Exception e) {
                msg = "Export impossible";
            }
            String m = msg;
            runOnUiThread(() -> Toast.makeText(app, m, Toast.LENGTH_SHORT).show());
        }).start();
    }

    /** ZIP d'images choisi depuis la série : ses chapitres sont ajoutés à celle-ci, quel que soit son nom. */
    private void onImportPicked(Uri uri) {
        if (uri == null) return;
        Context app = getApplicationContext();
        ProgressBox box = ProgressBox.show(this, "Import du ZIP", "Lecture du fichier…");
        new Thread(() -> {
            CreationZip.Result r = null;
            String error = null;
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("Fichier illisible");
                r = CreationZip.importZip(app, in, CreationImport.displayName(app, uri), seriesId,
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
                } else if (res.seriesId != seriesId) {   // c'était un export complet : nouvelle série
                    Toast.makeText(this, CreationsActivity.importMessage(db, res), Toast.LENGTH_LONG).show();
                    open(this, res.seriesId);
                } else {
                    Toast.makeText(this, CreationsActivity.importMessage(db, res), Toast.LENGTH_LONG).show();
                    reload();
                }
            });
        }).start();
    }

    private void confirmDelete() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Supprimer la série ?")
                .setMessage("« " + series.title + " », ses " + ChapterPagesActivity.plural(series.chapters, "chapitre",
                        "chapitres") + " et toutes ses planches seront effacés de l'appli. Exporte-la en ZIP avant "
                        + "si tu veux la garder.")
                .setPositiveButton("Supprimer", (d, w) -> {
                    db.deleteSeries(this, seriesId);
                    CreationImages.clear();
                    finish();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    // ------------------------------------------------------------------ petits formulaires

    static LinearLayout form(Context ctx) {
        int pad = Math.round(24 * ctx.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 3, pad, 0);
        return box;
    }

    static EditText field(LinearLayout box, String hint, String value, boolean multiLine) {
        EditText e = new EditText(box.getContext());
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiLine ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (multiLine) e.setMaxLines(6);
        box.addView(e);
        return e;
    }

    /** Petite boîte à un champ ; le texte vide est refusé. */
    static void askText(Context ctx, String title, String hint, String value, TextResult result) {
        LinearLayout box = form(ctx);
        EditText e = field(box, hint, value, false);
        e.setSelectAllOnFocus(true);
        new MaterialAlertDialogBuilder(ctx)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("OK", (d, w) -> {
                    String t = e.getText().toString().trim();
                    if (!t.isEmpty()) result.on(t);
                })
                .setNegativeButton("Annuler", null)
                .show();
        e.requestFocus();
    }

    static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    static String fileName(String title) {
        String f = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|]+", " ").trim();
        return f.isEmpty() ? "creation" : f;
    }

    // ------------------------------------------------------------------ chapitres

    private final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {

        final class Holder extends RecyclerView.ViewHolder {
            final TextView number, title, sub;

            @android.annotation.SuppressLint("ClickableViewAccessibility")
            Holder(View v) {
                super(v);
                number = v.findViewById(R.id.chNumber);
                title = v.findViewById(R.id.chTitle);
                sub = v.findViewById(R.id.chSub);
                v.setOnClickListener(x -> {
                    int i = getBindingAdapterPosition();
                    if (i < 0) return;
                    CreationsDb.Chapter ch = chapters.get(i);
                    if (ch.pages == 0) {
                        ChapterPagesActivity.open(CreationActivity.this, ch.id, true);
                    } else {
                        CreationReaderActivity.open(CreationActivity.this, ch.id, ch.done ? 0 : -1);
                    }
                });
                v.findViewById(R.id.chPages).setOnClickListener(x -> {
                    int i = getBindingAdapterPosition();
                    if (i >= 0) ChapterPagesActivity.open(CreationActivity.this, chapters.get(i).id, false);
                });
                v.findViewById(R.id.chDrag).setOnTouchListener((x, e) -> {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) dragger.startDrag(this);
                    return false;
                });
            }
        }

        @Override
        public int getItemCount() {
            return chapters.size();
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int type) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_creation_chapter, parent, false));
        }

        @Override
        public void onBindViewHolder(Holder h, int position) {
            CreationsDb.Chapter ch = chapters.get(position);
            h.number.setText(String.valueOf(position + 1));
            h.title.setText(ch.title);
            String state = ch.done ? " · lu" : ch.started() ? " · en cours" : "";
            h.sub.setText(ch.pages == 0 ? "Aucune planche · touche pour en ajouter"
                    : ChapterPagesActivity.plural(ch.pages, "planche", "planches") + state);
            h.sub.setTextColor(getColor(ch.started() ? R.color.primary_bright : R.color.text_soft));
        }
    }
}
