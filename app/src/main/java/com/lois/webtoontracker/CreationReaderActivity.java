package com.lois.webtoontracker;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lecteur vertical de « Mes créations » : les tuiles de chaque planche s'enchaînent sans marge, en plein
 * écran. Les images sont décodées en arrière-plan un écran à l'avance (au-dessus) et deux écrans en
 * dessous, et la position est retenue au pixel près.
 *
 * <p>Lecture continue, comme sur les sites de webtoons : à la fin d'un chapitre, une carte « Fin du
 * chapitre » montre où tu en es dans la série et présente le suivant (vignette, titre, planches), puis
 * ses pages suivent directement. Le chapitre est noté lu dès que sa fin apparaît, la barre du haut et le
 * compteur suivent le chapitre affiché, et une pastille annonce chaque nouveau chapitre.
 */
public class CreationReaderActivity extends AppCompatActivity {

    static final String EXTRA_CHAPTER = "chapter";
    static final String EXTRA_PAGE = "page";   // -1 : reprendre où tu t'étais arrêté

    /** On ajoute le chapitre suivant quand il ne reste plus que ce nombre de tuiles avant la fin. */
    private static final int APPEND_AHEAD = 3;
    /** Au-delà, chaque trait de la barre de progression couvre plusieurs chapitres. */
    private static final int MAX_DOTS = 24;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private CreationsDb db;
    private CreationsDb.Series series;
    private List<CreationsDb.Chapter> all = new ArrayList<>();   // chapitres de la série, dans l'ordre
    private final List<Item> items = new ArrayList<>();
    private final List<Seg> segs = new ArrayList<>();          // chapitres présents dans la liste
    private Seg current;                                        // chapitre en haut de l'écran
    private RecyclerView list;
    private LinearLayoutManager lm;
    private ZoomFrame zoom;
    private View top, bottom;
    private TextView chip;
    private boolean barsShown = true;
    private boolean appendQueued;
    private final Runnable hideChip = this::hideChip;
    private final Adapter adapter = new Adapter();

    public static void open(Context ctx, long chapterId, int page) {
        ctx.startActivity(new Intent(ctx, CreationReaderActivity.class).putExtra(EXTRA_CHAPTER, chapterId)
                .putExtra(EXTRA_PAGE, page));
    }

    /** Un chapitre dans la liste : ses tuiles, puis sa carte de fin. */
    static final class Seg {
        final CreationsDb.Chapter ch;
        final int index;      // place dans la série (0 = premier)
        int start;            // position de sa première tuile dans la liste
        int tiles, pages;
        float[] cum;          // hauteurs cumulées des tuiles, en largeurs d'écran
        boolean finished;     // déjà noté lu pendant cette lecture
        boolean nextResolved;
        CreationsDb.Chapter next;
        File nextThumb;

        Seg(CreationsDb.Chapter ch, int index) {
            this.ch = ch;
            this.index = index;
        }

        /** Position de la carte de fin. */
        int end() {
            return start + tiles;
        }
    }

    /** Une case de la liste : une tuile d'image, ou la carte de fin d'un chapitre (file == null). */
    static final class Item {
        final Seg seg;
        final File file;
        final int width, height, page;

        Item(Seg seg, File file, int width, int height, int page) {
            this.seg = seg;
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
        chip = findViewById(R.id.rdChip);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rdRoot), (v, insets) -> {
            Insets b = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars());
            top.setPadding(b.left, b.top, b.right, 0);
            bottom.setPadding(b.left + dp(8), dp(6), b.right + dp(8), b.bottom + dp(6));
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) chip.getLayoutParams();
            lp.topMargin = b.top + dp(14);
            chip.setLayoutParams(lp);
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
                markFinished();
                queueAppend();
                if (dy > 12 && barsShown) showBars(false);   // on lit : les barres s'effacent
            }

            @Override
            public void onScrollStateChanged(RecyclerView rv, int state) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) saveProgress();
            }
        });

        findViewById(R.id.rdBack).setOnClickListener(v -> finish());
        findViewById(R.id.rdPrev).setOnClickListener(v -> goPrev());
        findViewById(R.id.rdNext).setOnClickListener(v -> {
            if (current != null) goNext(current, false);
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
        if (current != null) out.putLong(EXTRA_CHAPTER, current.ch.id);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveProgress();
    }

    @Override
    protected void onDestroy() {
        chip.removeCallbacks(hideChip);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ chargement

    /** Ouvre un chapitre seul ; page ≥ 0 : depuis cette planche, -1 : là où tu t'étais arrêté. */
    private boolean load(long chapterId, int page) {
        CreationsDb.Chapter ch = db.chapter(chapterId);
        if (ch == null) return false;
        series = db.series(ch.seriesId);
        all = db.chapters(ch.seriesId);
        items.clear();
        segs.clear();
        current = null;
        Seg s = appendSeg(ch);
        adapter.notifyDataSetChanged();
        zoom.reset();
        hideChip();
        setCurrent(s, false);

        int first = s.start;
        if (page >= 0) {
            for (int i = s.start; i < s.end(); i++) {
                if (items.get(i).page >= page) {
                    first = i;
                    break;
                }
            }
        }
        if (s.tiles == 0) {
            Toast.makeText(this, "Ce chapitre n'a pas encore de planches", Toast.LENGTH_SHORT).show();
            lm.scrollToPosition(0);
        } else if (page >= 0) {
            lm.scrollToPositionWithOffset(first, 0);
        } else if (ch.started()) {
            lm.scrollToPositionWithOffset(Math.min(ch.readItem, s.tiles - 1), ch.readOffset);
        } else {
            lm.scrollToPosition(0);
        }
        list.post(() -> {
            updateCounter();
            queueAppend();
        });
        return true;
    }

    /** Ajoute un chapitre au bout de la liste (ses tuiles + sa carte de fin), sans prévenir l'adaptateur. */
    private Seg appendSeg(CreationsDb.Chapter ch) {
        Seg s = new Seg(ch, indexOf(ch.id));
        s.start = items.size();
        List<CreationsDb.Page> pages = db.pages(ch.id);
        int n = 0;
        for (CreationsDb.Page p : pages) n += p.tiles.length;
        s.cum = new float[n + 1];
        int k = 0;
        for (int i = 0; i < pages.size(); i++) {
            CreationsDb.Page p = pages.get(i);
            for (int t = 0; t < p.tiles.length; t++) {
                items.add(new Item(s, CreationsDb.tileFile(this, p.id, t), p.width, p.tiles[t], i));
                s.cum[k + 1] = s.cum[k] + p.tiles[t] / (float) Math.max(1, p.width);
                k++;
            }
        }
        s.tiles = n;
        s.pages = pages.size();
        items.add(new Item(s, null, 0, 0, -1));
        segs.add(s);
        return s;
    }

    private int indexOf(long chapterId) {
        for (int i = 0; i < all.size(); i++) if (all.get(i).id == chapterId) return i;
        return all.size();   // retiré entre-temps : traité comme le dernier
    }

    /** Le chapitre suivant de la série, sa vignette (une planche vers le premier quart), lus une fois. */
    private void resolveNext(Seg s) {
        if (s.nextResolved) return;
        s.nextResolved = true;
        if (s.index + 1 >= all.size()) return;
        s.next = db.chapter(all.get(s.index + 1).id);
        if (s.next == null) return;
        List<File> files = new ArrayList<>();
        for (CreationsDb.Page p : db.pages(s.next.id)) {
            for (int t = 0; t < p.tiles.length; t++) files.add(CreationsDb.tileFile(this, p.id, t));
        }
        // la toute première planche est souvent un titre ou des crédits : on prend plus loin
        if (!files.isEmpty()) s.nextThumb = files.get(Math.min(files.size() - 1, files.size() / 4));
    }

    /** Quand la fin du dernier chapitre chargé approche, on accroche le suivant juste dessous. */
    private void queueAppend() {
        if (appendQueued) return;
        appendQueued = true;
        list.post(() -> {   // pas pendant un calcul de mise en page
            appendQueued = false;
            appendIfNear();
        });
    }

    private void appendIfNear() {
        if (segs.isEmpty()) return;
        Seg last = segs.get(segs.size() - 1);
        int lastVisible = lm.findLastVisibleItemPosition();
        if (lastVisible == RecyclerView.NO_POSITION || lastVisible < last.end() - APPEND_AHEAD) return;
        appendAfter(last);
    }

    /** Ajoute le chapitre qui suit {@code s} s'il existe ; null au bout de la série. */
    private Seg appendAfter(Seg s) {
        resolveNext(s);
        if (s.next == null) return null;
        int from = items.size();
        Seg n = appendSeg(s.next);
        adapter.notifyItemRangeInserted(from, items.size() - from);
        return n;
    }

    // ------------------------------------------------------------------ navigation

    private void goPrev() {
        if (current == null) return;
        int i = segs.indexOf(current);
        if (i > 0) {
            jump(segs.get(i - 1).start, false);
        } else if (current.index > 0 && current.index - 1 < all.size()) {
            saveProgress();
            load(all.get(current.index - 1).id, 0);
            showBars(true);
        }
    }

    /** Va au début du chapitre qui suit {@code s}, en l'ajoutant à la liste si besoin. */
    private void goNext(Seg s, boolean smooth) {
        int i = segs.indexOf(s);
        if (i < 0) return;   // carte d'une lecture précédente
        Seg n = i + 1 < segs.size() ? segs.get(i + 1) : appendAfter(s);
        if (n != null) jump(n.start, smooth);
    }

    private void jump(int position, boolean smooth) {
        saveProgress();
        zoom.reset();
        int firstVisible = lm.findFirstVisibleItemPosition();
        if (smooth && Anim.on() && firstVisible != RecyclerView.NO_POSITION && Math.abs(position - firstVisible) <= 2) {
            LinearSmoothScroller sc = new LinearSmoothScroller(this) {
                @Override
                protected int getVerticalSnapPreference() {
                    return SNAP_TO_START;
                }
            };
            sc.setTargetPosition(position);
            lm.startSmoothScroll(sc);
        } else {
            lm.scrollToPositionWithOffset(position, 0);
            list.post(this::updateCounter);
        }
    }

    // ------------------------------------------------------------------ barre du haut, compteur

    private void setCurrent(Seg s, boolean announce) {
        if (s == current) return;
        current = s;
        ((TextView) findViewById(R.id.rdSeries)).setText(series != null ? series.title : "");
        ((TextView) findViewById(R.id.rdChapter)).setText(s.ch.title);
        boolean hasPrev = s.index > 0, hasNext = s.index + 1 < all.size();
        findViewById(R.id.rdPrev).setEnabled(hasPrev);
        findViewById(R.id.rdNext).setEnabled(hasNext);
        findViewById(R.id.rdPrev).setAlpha(hasPrev ? 1f : 0.35f);
        findViewById(R.id.rdNext).setAlpha(hasNext ? 1f : 0.35f);
        if (announce && !barsShown) showChip(s);
    }

    private void updateCounter() {
        int pos = lm.findFirstVisibleItemPosition();
        TextView label = findViewById(R.id.rdPage);
        View bar = findViewById(R.id.rdProgress);
        if (items.isEmpty() || pos == RecyclerView.NO_POSITION) {
            label.setText("");
            bar.setScaleX(0f);
            return;
        }
        Item it = items.get(Math.min(pos, items.size() - 1));
        Seg s = it.seg;
        setCurrent(s, true);
        if (s.pages == 0) {
            label.setText("");
            bar.setScaleX(0f);
            return;
        }
        if (it.file == null) {   // la carte de fin est en haut : chapitre terminé
            label.setText(s.pages + " / " + s.pages);
            bar.setScaleX(1f);
            return;
        }
        label.setText((it.page + 1) + " / " + s.pages);
        int w = Math.max(1, list.getWidth());
        View v = lm.findViewByPosition(pos);
        float done = s.cum[pos - s.start] + (v != null ? -v.getTop() : 0) / (float) w;
        float total = s.cum[s.tiles] - list.getHeight() / (float) w;
        bar.setScaleX(total <= 0 ? 1f : Math.max(0f, Math.min(1f, done / total)));
    }

    private void showChip(Seg s) {
        chip.removeCallbacks(hideChip);
        chip.setText(s.ch.title);
        chip.setVisibility(View.VISIBLE);
        if (Anim.on()) {
            chip.animate().cancel();
            chip.setAlpha(0f);
            chip.setTranslationY(-dp(14));
            chip.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(Anim.EASE).start();
        } else {
            chip.setAlpha(1f);
            chip.setTranslationY(0f);
        }
        chip.postDelayed(hideChip, 2200);
    }

    private void hideChip() {
        if (chip == null) return;
        chip.removeCallbacks(hideChip);
        if (chip.getVisibility() != View.VISIBLE) return;
        if (Anim.on()) {
            chip.animate().cancel();
            chip.animate().alpha(0f).translationY(-dp(10)).setDuration(200)
                    .withEndAction(() -> chip.setVisibility(View.GONE)).start();
        } else {
            chip.setVisibility(View.GONE);
        }
    }

    // ------------------------------------------------------------------ progression

    /** Chaque chapitre dont la carte de fin est apparue est noté lu, même si on a continué au suivant. */
    private void markFinished() {
        int lastVisible = lm.findLastVisibleItemPosition();
        if (lastVisible == RecyclerView.NO_POSITION) return;
        for (Seg s : segs) {
            if (s.finished || s.tiles == 0 || lastVisible < s.end()) continue;
            s.finished = true;
            long id = s.ch.id;
            int item = s.tiles - 1;
            IO.execute(() -> db.saveProgress(id, item, 0, true));
        }
    }

    /** Première case visible et son décalage, dans son chapitre ; le chapitre est lu quand sa fin apparaît. */
    private void saveProgress() {
        if (current == null || lm == null || items.isEmpty()) return;
        int pos = lm.findFirstVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION) return;
        pos = Math.min(pos, items.size() - 1);
        Seg s = items.get(pos).seg;
        View v = lm.findViewByPosition(pos);
        int offset = v != null ? v.getTop() : 0;
        boolean done = s.tiles == 0 || lm.findLastVisibleItemPosition() >= s.end();
        int local = pos - s.start;
        if (local >= s.tiles) {   // la fin du chapitre est en haut de l'écran
            local = Math.max(0, s.tiles - 1);
            offset = 0;
        }
        long id = s.ch.id;
        int item = local, off = offset;
        IO.execute(() -> db.saveProgress(id, item, off, done));
    }

    private void showBars(boolean show) {
        barsShown = show;
        if (show) hideChip();   // la barre du haut affiche déjà le chapitre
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

    // ------------------------------------------------------------------ carte de fin

    private void bindEnd(View v, Seg s) {
        resolveNext(s);
        TextView title = v.findViewById(R.id.endTitle);
        TextView sub = v.findViewById(R.id.endSub);
        LinearLayout dots = v.findViewById(R.id.endDots);
        int total = Math.max(all.size(), s.index + 1);
        title.setText(s.ch.title);
        sub.setText(s.tiles == 0 ? "Pas encore de planches : ajoute-les depuis la liste des pages."
                : "Chapitre " + (s.index + 1) + " sur " + total);
        bindDots(dots, s.index, total);

        CreationsDb.Chapter nx = s.next;
        View card = v.findViewById(R.id.endNextCard);
        View hint = v.findViewById(R.id.endHint);
        View caught = v.findViewById(R.id.endCaught);
        card.setVisibility(nx != null ? View.VISIBLE : View.GONE);
        hint.setVisibility(nx != null ? View.VISIBLE : View.GONE);
        caught.setVisibility(nx != null ? View.GONE : View.VISIBLE);
        if (nx != null) {
            ((RatioFrameLayout) v.findViewById(R.id.endNextFrame)).setRatio(9f / 16f);
            ((TextView) v.findViewById(R.id.endNextTitle)).setText(nx.title);
            ((TextView) v.findViewById(R.id.endNextAvatar)).setText(String.valueOf(s.index + 2));
            ((TextView) v.findViewById(R.id.endNextBadge)).setText(nx.done ? "DÉJÀ LU" : nx.started() ? "EN COURS" : "À SUIVRE");
            String state = nx.pages == 0 ? "Pas encore de planches"
                    : nx.pages + (nx.pages > 1 ? " planches" : " planche");
            ((TextView) v.findViewById(R.id.endNextMeta)).setText("Chapitre " + (s.index + 2) + " · " + state);
            CreationImages.load(s.nextThumb, 720, v.findViewById(R.id.endNextThumb));
            card.setOnClickListener(b -> goNext(s, true));
        } else {
            ((TextView) v.findViewById(R.id.endCaughtTitle)).setText(s.tiles == 0 ? "Rien à lire ici" : "Tu es à jour");
        }
        v.findViewById(R.id.endBack).setOnClickListener(b -> finish());
        // au bout de la série, assez de place pour remonter la carte au-dessus de la barre du bas
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), dp(nx != null ? 36 : 120));
    }

    /** Un trait par chapitre (ou par groupe de chapitres au-delà de {@link #MAX_DOTS}), allumés jusqu'à celui-ci. */
    private void bindDots(LinearLayout row, int index, int total) {
        row.removeAllViews();
        int n = Math.max(1, Math.min(total, MAX_DOTS));
        int lit = total <= MAX_DOTS ? index + 1 : Math.round((index + 1) * n / (float) total);
        int on = ContextCompat.getColor(this, R.color.primary_bright);
        for (int i = 0; i < n; i++) {
            View d = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(dp(3));
            d.setLayoutParams(lp);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(2));
            g.setColor(i < lit ? on : 0x33A78BFA);
            d.setBackground(g);
            row.addView(d);
        }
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
            return items.size();
        }

        @Override
        public int getItemViewType(int position) {
            return items.get(position).file != null ? 0 : 1;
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
                Anim.pressAll(v);
            }
            return new RecyclerView.ViewHolder(v) {
            };
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder h, int position) {
            Item it = items.get(position);
            if (it.file != null) {
                TileView v = (TileView) h.itemView;
                float r = it.height / (float) Math.max(1, it.width);
                if (r != v.ratio) {
                    v.ratio = r;
                    v.requestLayout();
                }
                CreationImages.load(it.file, it.width, v);
                return;
            }
            bindEnd(h.itemView, it.seg);
        }

        /** La flèche « continue de défiler » bat doucement tant que la carte est à l'écran. */
        @Override
        public void onViewAttachedToWindow(RecyclerView.ViewHolder h) {
            ImageView arrow = h.itemView.findViewById(R.id.endHintArrow);
            if (arrow == null || !Anim.on()) return;
            ObjectAnimator a = ObjectAnimator.ofFloat(arrow, View.TRANSLATION_Y, 0f, dp(6));
            a.setDuration(700);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.setRepeatMode(ValueAnimator.REVERSE);
            a.setInterpolator(Anim.EASE);
            a.start();
            arrow.setTag(R.id.endHintArrow, a);
        }

        @Override
        public void onViewDetachedFromWindow(RecyclerView.ViewHolder h) {
            ImageView arrow = h.itemView.findViewById(R.id.endHintArrow);
            if (arrow == null) return;
            Object a = arrow.getTag(R.id.endHintArrow);
            if (a instanceof ObjectAnimator) ((ObjectAnimator) a).cancel();
            arrow.setTag(R.id.endHintArrow, null);
            arrow.setTranslationY(0f);
        }
    }
}
