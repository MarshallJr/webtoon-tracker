package com.lois.webtoontracker;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;

/** Planches d'un chapitre : import de plusieurs images d'un coup, ordre modifiable, suppression, lecture. */
public class ChapterPagesActivity extends AppCompatActivity {

    static final String EXTRA_CHAPTER = "chapter";
    static final String EXTRA_PICK = "pick";   // ouvre tout de suite le choix des images

    private long chapterId;
    private CreationsDb db;
    private CreationsDb.Chapter chapter;
    private final List<CreationsDb.Page> pages = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private ActivityResultLauncher<String[]> pickImages;
    private boolean importing;

    public static void open(Context ctx, long chapterId, boolean pickNow) {
        ctx.startActivity(new Intent(ctx, ChapterPagesActivity.class).putExtra(EXTRA_CHAPTER, chapterId)
                .putExtra(EXTRA_PICK, pickNow));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chapter_pages);
        db = CreationsDb.get(this);
        chapterId = getIntent().getLongExtra(EXTRA_CHAPTER, -1);
        View root = findViewById(R.id.pgRoot);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        RecyclerView grid = findViewById(R.id.pgGrid);
        float widthDp = getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density;
        grid.setLayoutManager(new GridLayoutManager(this, Math.max(3, Math.round(widthDp / 130f))));
        grid.setAdapter(adapter);
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN
                | ItemTouchHelper.START | ItemTouchHelper.END, 0) {
            @Override
            public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder from, RecyclerView.ViewHolder to) {
                int a = from.getBindingAdapterPosition(), b = to.getBindingAdapterPosition();
                if (a < 0 || b < 0) return false;
                pages.add(b, pages.remove(a));
                adapter.notifyItemMoved(a, b);
                return true;
            }

            @Override
            public void onSwiped(RecyclerView.ViewHolder vh, int dir) {
            }

            @Override
            public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                saveOrder();
            }
        }).attachToRecyclerView(grid);

        pickImages = registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
            if (uris != null && !uris.isEmpty()) runImport(uris);
        });
        findViewById(R.id.pgBack).setOnClickListener(v -> finish());
        findViewById(R.id.pgAdd).setOnClickListener(v -> pickImages.launch(new String[]{"image/*"}));
        findViewById(R.id.pgRead).setOnClickListener(v -> {
            if (pages.isEmpty()) {
                Toast.makeText(this, "Ajoute d'abord des images", Toast.LENGTH_SHORT).show();
            } else {
                CreationReaderActivity.open(this, chapterId, chapter != null && chapter.done ? 0 : -1);
            }
        });
        findViewById(R.id.pgTitle).setOnClickListener(v -> rename());
        findViewById(R.id.pgMore).setOnClickListener(this::showMenu);
        Anim.pressAll(root);

        db.dropUnfinished(this, chapterId);   // import interrompu la dernière fois
        if (savedInstanceState == null && getIntent().getBooleanExtra(EXTRA_PICK, false)) {
            pickImages.launch(new String[]{"image/*"});
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!importing) reload();
    }

    void reload() {
        chapter = db.chapter(chapterId);
        if (chapter == null) {
            finish();
            return;
        }
        pages.clear();
        pages.addAll(db.pages(chapterId));
        adapter.notifyDataSetChanged();
        ((TextView) findViewById(R.id.pgTitle)).setText(chapter.title);
        ((TextView) findViewById(R.id.pgCount)).setText(plural(pages.size(), "planche", "planches"));
        findViewById(R.id.pgEmpty).setVisibility(pages.isEmpty() ? View.VISIBLE : View.GONE);
        findViewById(R.id.pgHint).setVisibility(pages.isEmpty() ? View.GONE : View.VISIBLE);
    }

    static String plural(int n, String one, String many) {
        return n + " " + (n > 1 ? many : one);
    }

    private void saveOrder() {
        List<Long> ids = new ArrayList<>();
        for (CreationsDb.Page p : pages) ids.add(p.id);
        db.orderPages(ids);
        adapter.notifyItemRangeChanged(0, pages.size());   // numéros à jour
    }

    private void runImport(List<Uri> uris) {
        importing = true;
        int pad = dp(24);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView label = new TextView(this);
        label.setTextColor(getColor(R.color.text_soft));
        label.setText("0 / " + uris.size());
        LinearProgressIndicator bar = new LinearProgressIndicator(this);
        bar.setMax(uris.size());
        bar.setIndicatorColor(getColor(R.color.primary_bright));
        bar.setTrackCornerRadius(dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        box.addView(label);
        box.addView(bar, lp);
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Import des planches")
                .setView(box)
                .setCancelable(false)
                .show();
        Context app = getApplicationContext();
        new Thread(() -> {
            List<CreationImport.Source> sources = CreationImport.fromUris(app, uris);
            int ok = CreationImport.importAll(app, chapterId, sources, (done, total) -> runOnUiThread(() -> {
                label.setText(done + " / " + total);
                bar.setProgressCompat(done, true);
            }));
            runOnUiThread(() -> {
                importing = false;
                if (isDestroyed()) return;
                dialog.dismiss();
                int skipped = uris.size() - ok;
                String msg = plural(ok, "planche ajoutée", "planches ajoutées")
                        + (skipped > 0 ? " · " + plural(skipped, "image illisible ignorée", "images illisibles ignorées") : "");
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                reload();
            });
        }).start();
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Renommer le chapitre");
        m.getMenu().add(0, 2, 1, "Supprimer le chapitre");
        m.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                rename();
            } else {
                confirmDeleteChapter();
            }
            return true;
        });
        m.show();
    }

    private void rename() {
        if (chapter == null) return;
        CreationActivity.askText(this, "Renommer le chapitre", "Titre du chapitre", chapter.title, t -> {
            db.renameChapter(chapterId, t);
            reload();
        });
    }

    private void confirmDeleteChapter() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Supprimer le chapitre ?")
                .setMessage("« " + chapter.title + " » et ses " + plural(pages.size(), "planche", "planches")
                        + " seront effacés de l'appli.")
                .setPositiveButton("Supprimer", (d, w) -> {
                    db.deleteChapter(this, chapterId);
                    finish();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void pageMenu(View anchor, int position) {
        if (position < 0 || position >= pages.size()) return;
        CreationsDb.Page p = pages.get(position);
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "Lire à partir d'ici");
        m.getMenu().add(0, 2, 1, "Supprimer la planche");
        m.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                CreationReaderActivity.open(this, chapterId, position);
            } else {
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Supprimer la planche " + (position + 1) + " ?")
                        .setMessage(p.name != null && !p.name.isEmpty() ? p.name : null)
                        .setPositiveButton("Supprimer", (d, w) -> {
                            db.deletePage(this, p);
                            CreationImages.clear();
                            reload();
                        })
                        .setNegativeButton("Annuler", null)
                        .show();
            }
            return true;
        });
        m.show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView image;
            final TextView number;

            Holder(View v) {
                super(v);
                image = v.findViewById(R.id.piImage);
                number = v.findViewById(R.id.piNumber);
                v.setOnClickListener(x -> pageMenu(v, getBindingAdapterPosition()));
            }
        }

        @Override
        public int getItemCount() {
            return pages.size();
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int type) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_creation_page, parent, false);
            ((RatioFrameLayout) v).setRatio(1.4f);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(Holder h, int position) {
            CreationsDb.Page p = pages.get(position);
            h.number.setText(String.valueOf(position + 1));
            CreationImages.load(p.tiles.length > 0 ? CreationsDb.tileFile(ChapterPagesActivity.this, p.id, 0) : null,
                    360, h.image);
        }
    }
}
