package com.lois.webtoontracker;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lecteur vertical de « Mes créations » : les tuiles de chaque planche s'enchaînent sans marge, en plein
 * écran. Les images sont décodées en arrière-plan un écran à l'avance (au-dessus) et deux écrans en
 * dessous, la position est retenue au pixel près, et la fin du chapitre propose le suivant.
 */
public class CreationReaderActivity extends AppCompatActivity {

    static final String EXTRA_CHAPTER = "chapter";
    static final String EXTRA_PAGE = "page";   // -1 : reprendre où tu t'étais arrêté

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private CreationsDb db;
    private CreationsDb.Chapter chapter;
    private CreationsDb.Chapter prev, next;
    private final List<Tile> tiles = new ArrayList<>();
    private int pageCount;
    private RecyclerView list;
    private LinearLayoutManager lm;
    private ZoomFrame zoom;
    private View top, bottom;
    private boolean barsShown = true;
    private final Adapter adapter = new Adapter();

    public static void open(Context ctx, long chapterId, int page) {
        ctx.startActivity(new Intent(ctx, CreationReaderActivity.class).putExtra(EXTRA_CHAPTER, chapterId)
                .putExtra(EXTRA_PAGE, page));
    }

    static final class Tile {
        final File file;
        final int width, height, page;

        Tile(File file, int width, int height, int page) {
            this.file = file;
            this.width = width;
            this.height = height;
            this.page = page;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_creation_reader);
        db = CreationsDb.get(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        top = findViewById(R.id.rdTop);
        bottom = findViewById(R.id.rdBottom);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rdRoot), (v, insets) -> {
            Insets b = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars());
            top.setPadding(b.left, b.top, b.right, 0);
            bottom.setPadding(b.left + dp(8), dp(6), b.right + dp(8), b.bottom + dp(6));
            return insets;
        });

        zoom = findViewById(R.id.rdZoom);
        zoom.setOnTap(() -> showBars(!barsShown));
        list = findViewById(R.id.rdList);
        lm = new LinearLayoutManager(this) {
            @Override
            protected void calculateExtraLayoutSpace(RecyclerView.State state, int[] extra) {
                int h = getHeight();   // un écran au-dessus, deux en dessous : décodés avant d'arriver
                extra[0] = h;
                extra[1] = h * 2;
            }
        };
        list.setLayoutManager(lm);
        list.setItemAnimator(null);
        list.setHasFixedSize(true);
        list.setItemViewCacheSize(4);
        list.setAdapter(adapter);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView rv, int dx, int dy) {
                updateCounter();
                if (dy > 12 && barsShown) showBars(false);   // on lit : les barres s'effacent
            }

            @Override
            public void onScrollStateChanged(RecyclerView rv, int state) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) saveProgress();
            }
        });

        findViewById(R.id.rdBack).setOnClickListener(v -> finish());
        findViewById(R.id.rdPrev).setOnClickListener(v -> {
            if (prev != null) switchTo(prev.id, 0);
        });
        findViewById(R.id.rdNext).setOnClickListener(v -> {
            if (next != null) switchTo(next.id, 0);
        });
        Anim.pressAll(findViewById(R.id.rdRoot));

        long id = getIntent().getLongExtra(EXTRA_CHAPTER, -1);
        int page = getIntent().getIntExtra(EXTRA_PAGE, -1);
        if (savedInstanceState != null) {   // rotation : on garde la position exacte
            id = savedInstanceState.getLong(EXTRA_CHAPTER, id);
            page = -1;
        }
        if (!load(id, page)) finish();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (chapter != null) out.putLong(EXTRA_CHAPTER, chapter.id);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveProgress();
    }

    private void switchTo(long chapterId, int page) {
        saveProgress();
        load(chapterId, page);
        showBars(true);
    }

    /** Charge un chapitre ; page ≥ 0 : depuis cette planche, -1 : là où tu t'étais arrêté. */
    private boolean load(long chapterId, int page) {
        CreationsDb.Chapter ch = db.chapter(chapterId);
        if (ch == null) return false;
        chapter = ch;
        prev = db.neighbour(ch, false);
        next = db.neighbour(ch, true);
        CreationsDb.Series s = db.series(ch.seriesId);
        tiles.clear();
        List<CreationsDb.Page> pages = db.pages(ch.id);
        int firstTileOfPage = 0;
        for (int i = 0; i < pages.size(); i++) {
            CreationsDb.Page p = pages.get(i);
            if (i == page) firstTileOfPage = tiles.size();
            for (int t = 0; t < p.tiles.length; t++) {
                tiles.add(new Tile(CreationsDb.tileFile(this, p.id, t), p.width, p.tiles[t], i));
            }
        }
        pageCount = pages.size();
        adapter.notifyDataSetChanged();
        zoom.reset();
        ((TextView) findViewById(R.id.rdSeries)).setText(s != null ? s.title : "");
        ((TextView) findViewById(R.id.rdChapter)).setText(ch.title);
        findViewById(R.id.rdPrev).setEnabled(prev != null);
        findViewById(R.id.rdNext).setEnabled(next != null);
        findViewById(R.id.rdPrev).setAlpha(prev != null ? 1f : 0.35f);
        findViewById(R.id.rdNext).setAlpha(next != null ? 1f : 0.35f);
        if (tiles.isEmpty()) {
            Toast.makeText(this, "Ce chapitre n'a pas encore de planches", Toast.LENGTH_SHORT).show();
            lm.scrollToPosition(0);
        } else if (page >= 0) {
            lm.scrollToPositionWithOffset(firstTileOfPage, 0);
        } else if (ch.started()) {
            lm.scrollToPositionWithOffset(Math.min(ch.readItem, tiles.size() - 1), ch.readOffset);
        } else {
            lm.scrollToPosition(0);
        }
        list.post(this::updateCounter);
        return true;
    }

    private void updateCounter() {
        int pos = lm.findFirstVisibleItemPosition();
        TextView label = findViewById(R.id.rdPage);
        View bar = findViewById(R.id.rdProgress);
        if (tiles.isEmpty() || pos == RecyclerView.NO_POSITION) {
            label.setText("");
            bar.setScaleX(0f);
            return;
        }
        int page = tiles.get(Math.min(pos, tiles.size() - 1)).page + 1;
        label.setText(page + " / " + pageCount);
        int range = list.computeVerticalScrollRange() - list.computeVerticalScrollExtent();
        bar.setScaleX(range <= 0 ? 1f : Math.min(1f, list.computeVerticalScrollOffset() / (float) range));
    }

    /** Première case visible et son décalage ; le chapitre est lu quand sa fin apparaît. */
    private void saveProgress() {
        if (chapter == null || lm == null) return;
        int pos = lm.findFirstVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION) return;
        View v = lm.findViewByPosition(pos);
        int offset = v != null ? v.getTop() : 0;
        boolean done = tiles.isEmpty() || lm.findLastVisibleItemPosition() >= tiles.size();
        if (pos >= tiles.size()) {   // la fin du chapitre est en haut de l'écran
            pos = Math.max(0, tiles.size() - 1);
            offset = 0;
        }
        long id = chapter.id;
        int item = pos, off = offset;
        IO.execute(() -> db.saveProgress(id, item, off, done));
    }

    private void showBars(boolean show) {
        barsShown = show;
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (show) {
            c.show(WindowInsetsCompat.Type.systemBars());
        } else {
            c.hide(WindowInsetsCompat.Type.systemBars());
        }
        float ty = show ? 0f : -top.getHeight();
        float by = show ? 0f : bottom.getHeight();
        if (Anim.on()) {
            top.animate().translationY(ty).alpha(show ? 1f : 0f).setDuration(160).start();
            bottom.animate().translationY(by).alpha(show ? 1f : 0f).setDuration(160).start();
        } else {
            top.setTranslationY(ty);
            top.setAlpha(show ? 1f : 0f);
            bottom.setTranslationY(by);
            bottom.setAlpha(show ? 1f : 0f);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Une tuile : sa hauteur suit sa proportion, avant même que l'image soit décodée (pas de saut). */
    static final class TileView extends AppCompatImageView {
        float ratio = 1f;

        TileView(Context ctx) {
            super(ctx);
            setScaleType(ScaleType.FIT_XY);
            setBackgroundColor(0xFF0E0C17);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            setMeasuredDimension(width, Math.max(1, Math.round(width * ratio)));
        }
    }

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        @Override
        public int getItemCount() {
            return tiles.size() + 1;
        }

        @Override
        public int getItemViewType(int position) {
            return position < tiles.size() ? 0 : 1;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View v;
            if (type == 0) {
                v = new TileView(parent.getContext());
                v.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_creation_end, parent, false);
            }
            return new RecyclerView.ViewHolder(v) {
            };
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder h, int position) {
            if (position < tiles.size()) {
                Tile t = tiles.get(position);
                TileView v = (TileView) h.itemView;
                float r = t.height / (float) Math.max(1, t.width);
                if (r != v.ratio) {
                    v.ratio = r;
                    v.requestLayout();
                }
                CreationImages.load(t.file, t.width, v);
                return;
            }
            View v = h.itemView;
            TextView title = v.findViewById(R.id.endTitle);
            TextView sub = v.findViewById(R.id.endSub);
            View nextBtn = v.findViewById(R.id.endNext);
            if (tiles.isEmpty()) {
                title.setText("Aucune planche");
                sub.setText("Ajoute les images de ce chapitre depuis la liste des pages.");
            } else {
                title.setText("Fin du chapitre");
                sub.setText(next != null ? "À suivre : " + next.title : "C'est le dernier chapitre pour l'instant.");
            }
            nextBtn.setVisibility(next != null ? View.VISIBLE : View.GONE);
            nextBtn.setOnClickListener(b -> {
                if (next != null) switchTo(next.id, 0);
            });
            v.findViewById(R.id.endBack).setOnClickListener(b -> finish());
        }
    }
}
