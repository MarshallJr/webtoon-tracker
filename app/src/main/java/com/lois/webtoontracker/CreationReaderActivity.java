package com.lois.webtoontracker;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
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

import com.lois.webtoontracker.reading.LicenseMetadata;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lecteur vertical de « Mes créations », plein écran. Les images sont décodées en arrière-plan un écran à
 * l'avance (au-dessus) et deux écrans en dessous, et la position est retenue au pixel près.
 *
 * <p>Rythme aéré (par défaut) : comme sur les grands webtoons, les cases ne s'empilent plus. Chaque planche
 * est découpée à ses gouttières ({@link PanelLayout}) et une transition s'intercale entre deux cases : la
 * case du dessus se prolonge en reflet flou, ses couleurs s'éteignent dans la nuit, quelques cendres de sa
 * teinte dérivent, puis la case suivante en émerge. Plus long quand la scène change. Une case coupée entre
 * deux planches (bulle, dessin continu) reste d'un seul tenant. Rythme serré : les planches telles
 * qu'importées.
 *
 * <p>Lecture continue : à la fin d'un chapitre, une carte « Fin du chapitre » montre où tu en es dans la
 * série et présente le suivant, puis ses pages suivent directement. Le chapitre est noté lu dès que sa fin
 * apparaît, la barre du haut et le compteur suivent le chapitre affiché, et une pastille annonce chaque
 * nouveau chapitre.
 *
 * <p>Le même lecteur sert aux chapitres en ligne lisibles dans l'appli ({@link ProviderReaderSource} :
 * Pepper&Carrot, éditeurs validés sur MangaDex) : leurs pages sont téléchargées puis découpées comme tes
 * planches, une carte de crédits ouvre chaque chapitre et la carte de fin rappelle licence, crédits et
 * demande de retrait.
 */
public class CreationReaderActivity extends AppCompatActivity {

    static final String EXTRA_CHAPTER = "chapter";
    static final String EXTRA_PAGE = "page";   // -1 : reprendre où tu t'étais arrêté
    // chapitre d'une source en ligne
    static final String EXTRA_PROVIDER = "provider", EXTRA_SERIES = "series", EXTRA_SERIES_TITLE = "seriesTitle";
    static final String EXTRA_REF = "ref", EXTRA_LANG = "lang";
    static final String PREFS = "creations_reader";
    static final String PREF_AIRY = "airy";

    /** On ajoute le chapitre suivant quand il ne reste plus que ce nombre de cases avant la fin. */
    private static final int APPEND_AHEAD = 3;
    /** Au-delà, chaque trait de la barre de progression couvre plusieurs chapitres. */
    private static final int MAX_DOTS = 24;
    /** Transition entre deux cases d'une même planche, puis entre deux planches (en largeurs d'écran). */
    private static final float GAP_INNER = 0.30f, GAP_INNER_MORE = 0.35f;
    private static final float GAP_SCENE = 0.48f, GAP_SCENE_MORE = 0.40f;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    /** Téléchargements et découpages : à part, pour ne pas retarder l'enregistrement de la progression. */
    private static final ExecutorService PREP = Executors.newSingleThreadExecutor();

    static final int TILE = 0, END = 1, GAP = 2, HEAD = 3;
    /** Hauteur estimée de la carte de crédits, en largeurs d'écran (barre de progression seulement). */
    private static final float HEAD_RATIO = 0.42f;

    private ReaderSource src;
    private ProviderReaderSource online;                        // null : tes créations
    private List<CreationsDb.Chapter> all = new ArrayList<>();   // chapitres de la série, dans l'ordre
    private final List<Item> items = new ArrayList<>();
    private final List<Seg> segs = new ArrayList<>();          // chapitres présents dans la liste
    private final Set<Long> preparing = new HashSet<>();        // découpages en cours de calcul
    private Seg current;                                        // chapitre en haut de l'écran
    private RecyclerView list;
    private LinearLayoutManager lm;
    private ZoomFrame zoom;
    private View top, bottom;
    private TextView chip, rhythm;
    private boolean barsShown = true;
    private boolean appendQueued;
    private boolean airy = true;
    private final Runnable hideChip = this::hideChip;
    private final Adapter adapter = new Adapter();

    public static void open(Context ctx, long chapterId, int page) {
        ctx.startActivity(new Intent(ctx, CreationReaderActivity.class).putExtra(EXTRA_CHAPTER, chapterId)
                .putExtra(EXTRA_PAGE, page));
    }

    /** Un chapitre lisible d'une source en ligne (la politique de lecture est revérifiée à l'ouverture). */
    static Intent providerIntent(Context ctx, String provider, String series, String seriesTitle, String chapterId,
                                 String lang) {
        return new Intent(ctx, CreationReaderActivity.class).putExtra(EXTRA_PROVIDER, provider)
                .putExtra(EXTRA_SERIES, series).putExtra(EXTRA_SERIES_TITLE, seriesTitle)
                .putExtra(EXTRA_REF, chapterId).putExtra(EXTRA_LANG, lang).putExtra(EXTRA_PAGE, -1);
    }

    /** Un chapitre dans la liste : ses cases (et transitions), puis sa carte de fin. */
    static final class Seg {
        final CreationsDb.Chapter ch;
        final int index;      // place dans la série (0 = premier)
        int start;            // position de sa première case dans la liste
        int tiles;            // nombre de cases et transitions avant la carte de fin
        int tileCount;        // nombre de tuiles d'image
        int pages;
        float[] cum;          // hauteurs cumulées des cases, en largeurs d'écran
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

    /** Une case de la liste : un morceau de tuile, une transition entre deux morceaux, ou une carte de fin. */
    static final class Item {
        final Seg seg;
        final int kind;
        final File file;          // tuile (TILE)
        final int width, height;  // tuile entière, en px
        final int page, tile;     // planche et tuile (dans le chapitre) ; pour une transition, celles du dessus
        float srcTop, srcBottom;  // partie de la tuile montrée
        PanelLayout.Cut cutTop, cutBottom;   // gouttières qui bordent le morceau (null : bord droit)
        // transition
        float ratio;
        Item from, to;
        PanelLayout.Slice above, below;

        Item(Seg seg, int kind, File file, int width, int height, int page, int tile) {
            this.seg = seg;
            this.kind = kind;
            this.file = file;
            this.width = width;
            this.height = height;
            this.page = page;
            this.tile = tile;
        }

        float ratio() {
            if (kind == GAP) return ratio;
            if (kind == HEAD) return HEAD_RATIO;
            return (srcBottom - srcTop) / Math.max(1f, width);
        }

        boolean sliced() {
            return cutTop != null || cutBottom != null || srcTop > 0 || srcBottom < height;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_creation_reader);
        airy = prefs().getBoolean(PREF_AIRY, true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        top = findViewById(R.id.rdTop);
        bottom = findViewById(R.id.rdBottom);
        chip = findViewById(R.id.rdChip);
        rhythm = findViewById(R.id.rdRhythm);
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
                for (int i = 0; i < rv.getChildCount(); i++) {   // les cendres dérivent avec le défilement
                    View c = rv.getChildAt(i);
                    if (c instanceof GapView) c.invalidate();
                }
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
        rhythm.setOnClickListener(v -> toggleRhythm());
        bindRhythm();
        Anim.pressAll(findViewById(R.id.rdRoot));

        long id = getIntent().getLongExtra(EXTRA_CHAPTER, -1);
        int page = getIntent().getIntExtra(EXTRA_PAGE, -1);
        String provider = getIntent().getStringExtra(EXTRA_PROVIDER);
        if (provider != null) {
            String ref = getIntent().getStringExtra(EXTRA_REF);
            if (savedInstanceState != null) ref = savedInstanceState.getString(EXTRA_REF, ref);
            openOnline(provider, ref, savedInstanceState != null ? -1 : page);
            return;
        }
        src = new CreationsReaderSource(this, id);
        if (savedInstanceState != null) {   // rotation : on garde la position exacte
            id = savedInstanceState.getLong(EXTRA_CHAPTER, id);
            page = -1;
        }
        if (!load(id, page, null)) finish();
    }

    /** Chapitre en ligne : liste des chapitres lisibles (réseau), puis ouverture comme une création. */
    private void openOnline(String provider, String ref, int page) {
        online = new ProviderReaderSource(this, provider, getIntent().getStringExtra(EXTRA_SERIES),
                getIntent().getStringExtra(EXTRA_SERIES_TITLE), getIntent().getStringExtra(EXTRA_LANG));
        src = online;
        ((TextView) findViewById(R.id.rdSeries)).setText(online.seriesTitle());
        showStatus("Chargement…");
        Context app = getApplicationContext();
        PREP.execute(() -> {
            Exception err = null;
            try {
                online.init(app);
            } catch (Exception e) {
                err = e;
            }
            Exception failure = err;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                hideChip();
                int key = failure == null ? online.indexOf(ref) : -1;
                if (key < 0) {
                    Toast.makeText(this, failure != null ? "Chargement impossible : vérifie ta connexion"
                            : "Ce chapitre n'est pas lisible dans l'appli", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                if (!load(key, page, null)) finish();
            });
        });
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (current != null) out.putLong(EXTRA_CHAPTER, current.ch.id);
        if (current != null && online != null && online.ref(current.ch.id) != null) {
            out.putString(EXTRA_REF, online.ref(current.ch.id).id);
        }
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

    /**
     * Ouvre un chapitre seul ; page ≥ 0 : depuis cette planche, -1 : là où tu t'étais arrêté ; anchor
     * ({tuile, ligne}) : exactement à cet endroit. En rythme aéré, le découpage des planches qui n'ont
     * pas encore été lues est calculé d'abord, en arrière-plan.
     */
    private boolean load(long chapterId, int page, int[] anchor) {
        CreationsDb.Chapter ch = src.chapter(chapterId);
        if (ch == null) return false;
        if (!src.ready(ch.id, airy)) {
            showStatus(online != null ? "Téléchargement du chapitre…" : "Préparation du chapitre…");
            Context app = getApplicationContext();
            preparing.add(chapterId);
            PREP.execute(() -> {
                Exception err = null;
                try {
                    src.prepare(app, chapterId, airy);
                } catch (Exception e) {
                    err = e;
                }
                Exception failure = err;
                runOnUiThread(() -> {
                    preparing.remove(chapterId);
                    if (isDestroyed()) return;
                    hideChip();
                    if (failure != null && !src.ready(chapterId, false)) {
                        Toast.makeText(this, failureText(failure), Toast.LENGTH_LONG).show();
                        if (segs.isEmpty()) finish();
                        return;
                    }
                    loadNow(chapterId, page, anchor);
                });
            });
            return true;
        }
        loadNow(chapterId, page, anchor);
        return true;
    }

    private static String failureText(Exception e) {
        String m = e.getMessage();
        return m != null && !m.isEmpty() && !(e instanceof java.io.IOException) ? m
                : "Chargement impossible : vérifie ta connexion";
    }

    private void loadNow(long chapterId, int page, int[] anchor) {
        CreationsDb.Chapter ch = src.chapter(chapterId);
        if (ch == null) {
            finish();
            return;
        }
        all = src.chapters();
        items.clear();
        segs.clear();
        current = null;
        Seg s = appendSeg(ch);
        adapter.notifyDataSetChanged();
        zoom.reset();
        setCurrent(s, false);

        if (s.tileCount == 0) {
            Toast.makeText(this, "Ce chapitre n'a pas encore de planches", Toast.LENGTH_SHORT).show();
            lm.scrollToPosition(0);
        } else if (anchor != null) {
            scrollTo(s, anchor[0], anchor[1]);
        } else if (page >= 0) {
            int first = s.start;
            for (int i = s.start; i < s.end(); i++) {
                if (items.get(i).kind == TILE && items.get(i).page >= page) {
                    first = i;
                    break;
                }
            }
            lm.scrollToPositionWithOffset(first, 0);
        } else if (ch.started()) {
            int tile = Math.min(ch.readItem, s.tileCount - 1);
            scrollTo(s, tile, savedLine(s, tile, ch.readOffset));
        } else {
            lm.scrollToPosition(0);
        }
        list.post(() -> {
            updateCounter();
            queueAppend();
        });
        if (s.index + 1 < all.size()) prepare(all.get(s.index + 1).id);   // le suivant, d'avance
    }

    /**
     * Ligne de la tuile enregistrée. Positive : en px de la tuile. Négative : ancienne sauvegarde (décalage
     * à l'écran, avant le découpage en cases), convertie avec la largeur de l'écran.
     */
    private int savedLine(Seg s, int tile, int offset) {
        if (offset >= 0) return offset;
        for (int i = s.start; i < s.end(); i++) {
            Item it = items.get(i);
            if (it.kind == TILE && it.tile == tile) return Math.round(-offset * it.width / (float) listWidth());
        }
        return 0;
    }

    /** Fait défiler jusqu'à la ligne y de la tuile, quel que soit le découpage en cases. */
    private void scrollTo(Seg s, int tile, int y) {
        int pos = -1, offset = 0;
        for (int i = s.start; i < s.end(); i++) {
            Item it = items.get(i);
            if (it.kind != TILE || it.tile < tile) continue;
            if (pos < 0 && tile == 0 && y == 0 && i > s.start && items.get(s.start).kind == HEAD) {
                pos = s.start;   // tout début du chapitre : on montre ses crédits
                break;
            }
            if (it.tile > tile) {   // ligne au-delà de la tuile : début de la suivante
                if (pos < 0) pos = i;
                break;
            }
            pos = i;
            offset = -Math.round(Math.max(0, y - it.srcTop) * listWidth() / (float) it.width);
            if (y < it.srcBottom) break;
            offset = -Math.round((it.srcBottom - it.srcTop) * listWidth() / (float) it.width);   // fin du morceau
        }
        lm.scrollToPositionWithOffset(Math.max(s.start, pos), offset);
    }

    /** {tuile, ligne de la tuile} au sommet de l'écran : survit à un changement de rythme. */
    private int[] anchorAt(int pos, int viewTop) {
        Item it = items.get(Math.min(pos, items.size() - 1));
        if (it.kind == GAP) it = it.from;
        if (it.kind == HEAD) return new int[]{0, 0};
        if (it.kind == END) {
            Seg s = it.seg;
            for (int i = s.end() - 1; i >= s.start; i--) {
                Item t = items.get(i);
                if (t.kind == TILE) return new int[]{t.tile, Math.round(t.srcBottom)};
            }
            return new int[]{0, 0};
        }
        float line = it.srcTop + Math.max(0, -viewTop) * it.width / (float) listWidth();
        return new int[]{it.tile, Math.round(Math.min(line, it.srcBottom))};
    }

    private int listWidth() {
        int w = list.getWidth();
        return w > 0 ? w : getResources().getDisplayMetrics().widthPixels;
    }

    /** Ajoute un chapitre au bout de la liste (ses cases + sa carte de fin), sans prévenir l'adaptateur. */
    private Seg appendSeg(CreationsDb.Chapter ch) {
        Seg s = new Seg(ch, indexOf(ch.id));
        s.start = items.size();
        List<CreationsDb.Page> pages = src.pages(ch.id);
        if (src.license(ch.id) != null && !pages.isEmpty()) items.add(new Item(s, HEAD, null, 0, 0, 0, 0));
        Item prev = null;
        PanelLayout.Tile prevTile = null;
        PanelLayout.Slice prevSlice = null;
        int k = 0;
        for (int i = 0; i < pages.size(); i++) {
            CreationsDb.Page p = pages.get(i);
            List<PanelLayout.Tile> layout = airy ? CreationLayouts.of(p) : null;
            for (int t = 0; t < p.tiles.length; t++) {
                File f = src.tileFile(p, t);
                PanelLayout.Tile lay = layout != null ? layout.get(t) : null;
                List<PanelLayout.Cut> cuts = lay != null ? lay.cuts : Collections.emptyList();
                for (int si = 0; si <= cuts.size(); si++) {
                    PanelLayout.Cut above = si == 0 ? null : cuts.get(si - 1);
                    PanelLayout.Cut below = si == cuts.size() ? null : cuts.get(si);
                    PanelLayout.Slice info = lay != null ? lay.slices.get(si) : null;
                    if (prev != null && lay != null) {
                        boolean inner = si > 0;
                        if (inner || PanelLayout.transitionBetween(prevTile, lay)) {
                            items.add(gap(s, prev, prevSlice, info, inner));
                        }
                    }
                    Item it = new Item(s, TILE, f, p.width, p.tiles[t], i, k);
                    it.srcTop = above != null ? Math.max(0, above.min(p.width)) : 0;
                    it.srcBottom = below != null ? Math.min(p.tiles[t], below.max(p.width)) : p.tiles[t];
                    it.cutTop = above;
                    it.cutBottom = below;
                    items.add(it);
                    prev = it;
                    prevSlice = info;
                }
                prevTile = lay;
                k++;
            }
        }
        s.tiles = items.size() - s.start;
        s.tileCount = k;
        s.pages = pages.size();
        s.cum = new float[s.tiles + 1];
        for (int j = 0; j < s.tiles; j++) s.cum[j + 1] = s.cum[j] + items.get(s.start + j).ratio();
        items.add(new Item(s, END, null, 0, 0, -1, -1));
        segs.add(s);
        return s;
    }

    /** Transition sous une case : plus longue entre deux planches, et quand l'ambiance change. */
    private Item gap(Seg s, Item from, PanelLayout.Slice above, PanelLayout.Slice below, boolean inner) {
        Item g = new Item(s, GAP, null, from.width, 0, from.page, from.tile);
        float change = PanelLayout.change(above, below);
        g.ratio = inner ? GAP_INNER + GAP_INNER_MORE * change : GAP_SCENE + GAP_SCENE_MORE * change;
        g.from = from;
        g.above = above;
        g.below = below;
        return g;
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
        s.next = src.chapter(all.get(s.index + 1).id);
        if (s.next == null) return;
        List<File> files = new ArrayList<>();
        for (CreationsDb.Page p : src.pages(s.next.id)) {
            for (int t = 0; t < p.tiles.length; t++) files.add(src.tileFile(p, t));
        }
        // la toute première planche est souvent un titre ou des crédits : on prend plus loin
        if (!files.isEmpty()) s.nextThumb = files.get(Math.min(files.size() - 1, files.size() / 4));
    }

    /**
     * Chapitre préparé en arrière-plan (téléchargé s'il est en ligne, découpé en rythme aéré), puis on
     * revérifie s'il faut l'accrocher. Un échec n'interrompt pas la lecture en cours.
     */
    private void prepare(long chapterId) {
        if (preparing.contains(chapterId) || src.ready(chapterId, airy)) return;
        preparing.add(chapterId);
        Context app = getApplicationContext();
        PREP.execute(() -> {
            try {
                src.prepare(app, chapterId, airy);
            } catch (Exception ignored) {
                // réessayé quand on arrivera au bout du chapitre
            }
            runOnUiThread(() -> {
                preparing.remove(chapterId);
                if (!isDestroyed()) queueAppend();
            });
        });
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

    /** Ajoute le chapitre qui suit {@code s} s'il existe ; null au bout de la série ou s'il se prépare. */
    private Seg appendAfter(Seg s) {
        resolveNext(s);
        if (s.next == null) return null;
        if (!src.ready(s.next.id, airy)) {
            prepare(s.next.id);
            return null;
        }
        int from = items.size();
        Seg n = appendSeg(s.next);
        adapter.notifyItemRangeInserted(from, items.size() - from);
        return n;
    }

    // ------------------------------------------------------------------ rythme

    private void bindRhythm() {
        rhythm.setText(airy ? "Rythme aéré" : "Rythme serré");
        rhythm.setContentDescription(airy ? "Rythme aéré : touche pour serrer les planches"
                : "Rythme serré : touche pour aérer les cases");
    }

    /** Aéré ↔ serré, sans perdre la ligne que tu lisais. */
    private void toggleRhythm() {
        int[] anchor = null;
        int pos = lm.findFirstVisibleItemPosition();
        if (pos != RecyclerView.NO_POSITION && !items.isEmpty()) {
            View v = lm.findViewByPosition(pos);
            anchor = anchorAt(pos, v != null ? v.getTop() : 0);
        }
        long chapterId = current != null ? current.ch.id : getIntent().getLongExtra(EXTRA_CHAPTER, -1);
        saveProgress();
        airy = !airy;
        prefs().edit().putBoolean(PREF_AIRY, airy).apply();
        bindRhythm();
        load(chapterId, -1, anchor != null ? anchor : new int[]{0, 0});
        Toast.makeText(this, airy ? "Cases aérées, avec transitions" : "Planches serrées, telles qu'importées",
                Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ navigation

    private void goPrev() {
        if (current == null) return;
        int i = segs.indexOf(current);
        if (i > 0) {
            jump(segs.get(i - 1).start, false);
        } else if (current.index > 0 && current.index - 1 < all.size()) {
            saveProgress();
            load(all.get(current.index - 1).id, 0, null);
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
        ((TextView) findViewById(R.id.rdSeries)).setText(src.seriesTitle());
        ((TextView) findViewById(R.id.rdChapter)).setText(s.ch.title);
        boolean hasPrev = s.index > 0, hasNext = s.index + 1 < all.size();
        findViewById(R.id.rdPrev).setEnabled(hasPrev);
        findViewById(R.id.rdNext).setEnabled(hasNext);
        findViewById(R.id.rdPrev).setAlpha(hasPrev ? 1f : 0.35f);
        findViewById(R.id.rdNext).setAlpha(hasNext ? 1f : 0.35f);
        if (announce && !barsShown) showChip(s.ch.title, true);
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
        if (it.kind == END) {   // la carte de fin est en haut : chapitre terminé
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

    private void showChip(String text, boolean autoHide) {
        chip.removeCallbacks(hideChip);
        chip.setText(text);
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
        if (autoHide) chip.postDelayed(hideChip, 2200);
    }

    /** Message qui reste affiché (préparation du chapitre), même barres visibles. */
    private void showStatus(String text) {
        showChip(text, false);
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
            if (s.finished || s.tileCount == 0 || lastVisible < s.end()) continue;
            s.finished = true;
            long id = s.ch.id;
            int tile = s.tileCount - 1;
            IO.execute(() -> src.saveProgress(id, tile, 0, true));
        }
    }

    /**
     * Où tu en es dans le chapitre affiché : la tuile au sommet de l'écran et la ligne de cette tuile (en px
     * de la tuile, donc valable quel que soit le rythme) ; le chapitre est lu quand sa fin apparaît.
     */
    private void saveProgress() {
        if (current == null || lm == null || items.isEmpty()) return;
        int pos = lm.findFirstVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION) return;
        pos = Math.min(pos, items.size() - 1);
        Seg s = items.get(pos).seg;
        if (s.tileCount == 0) return;
        View v = lm.findViewByPosition(pos);
        int[] a = anchorAt(pos, v != null ? v.getTop() : 0);
        boolean done = lm.findLastVisibleItemPosition() >= s.end();
        long id = s.ch.id;
        int tile = a[0], line = Math.max(0, a[1]);
        IO.execute(() -> src.saveProgress(id, tile, line, done));
    }

    private void showBars(boolean show) {
        barsShown = show;
        if (show && preparing.isEmpty()) hideChip();   // la barre du haut affiche déjà le chapitre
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
        sub.setText(s.tileCount == 0 ? src.emptyText() : "Chapitre " + (s.index + 1) + " sur " + total);
        bindDots(dots, s.index, total);
        bindCredits(v, src.license(s.ch.id));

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
            String state = nx.pages == 0 ? (online != null ? "À télécharger" : "Pas encore de planches")
                    : nx.pages + (nx.pages > 1 ? (online != null ? " pages" : " planches") : (online != null ? " page" : " planche"));
            ((TextView) v.findViewById(R.id.endNextMeta)).setText("Chapitre " + (s.index + 2) + " · " + state);
            CreationImages.load(s.nextThumb, 720, v.findViewById(R.id.endNextThumb));
            card.setOnClickListener(b -> goNext(s, true));
        } else {
            ((TextView) v.findViewById(R.id.endCaughtTitle)).setText(s.tileCount == 0 ? "Rien à lire ici" : "Tu es à jour");
        }
        v.findViewById(R.id.endBack).setOnClickListener(b -> finish());
        // au bout de la série, assez de place pour remonter la carte au-dessus de la barre du bas
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), dp(nx != null ? 36 : 120));
    }

    /** Crédits du chapitre (sources en ligne) : qui l'a fait, sous quelle licence, et où demander un retrait. */
    private void bindCredits(View v, LicenseMetadata lic) {
        View box = v.findViewById(R.id.endCredits);
        if (box == null) return;
        box.setVisibility(lic != null ? View.VISIBLE : View.GONE);
        if (lic == null) return;
        ((TextView) v.findViewById(R.id.endCreditsText)).setText(creditsText(lic));
        TextView license = v.findViewById(R.id.endLicense);
        String more = lic.licenseUrl != null ? lic.licenseUrl : lic.sourceUrl;
        license.setText(lic.licenseName != null ? "Licence " + lic.licenseName
                : lic.sourceName != null ? "Via " + lic.sourceName : "Source");
        license.setVisibility(more != null ? View.VISIBLE : View.GONE);
        license.setOnClickListener(b -> openUrl(more));
        // licence libre : crédits complets de l'épisode ; éditeur : son site
        boolean open = lic.basis == LicenseMetadata.Basis.OPEN_LICENSE;
        LicenseMetadata.Credit c = credit(lic, open ? 1 : 0);
        String detail = c != null ? c.url : null;
        TextView all = v.findViewById(R.id.endAllCredits);
        all.setText(open ? "Crédits complets" : "Site de l'éditeur");
        all.setVisibility(detail != null ? View.VISIBLE : View.GONE);
        all.setOnClickListener(b -> openUrl(detail));
        TextView takedown = v.findViewById(R.id.endTakedown);
        String contact = src.takedownContact();
        takedown.setVisibility(contact != null ? View.VISIBLE : View.GONE);
        takedown.setOnClickListener(b -> openUrl(contact));
    }

    private static LicenseMetadata.Credit credit(LicenseMetadata lic, int i) {
        return i < lic.credits.size() ? lic.credits.get(i) : null;
    }

    /** « Dessin et scénario : David Revoy », une ligne par crédit, puis la note (modifications…). */
    static String creditsText(LicenseMetadata lic) {
        StringBuilder sb = new StringBuilder();
        for (LicenseMetadata.Credit c : lic.credits) sb.append(sb.length() > 0 ? "\n" : "").append(c);
        if (lic.note != null && lic.basis == LicenseMetadata.Basis.OPEN_LICENSE) sb.append("\n").append(lic.note);
        return sb.toString();
    }

    private void openUrl(String url) {
        if (url == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "Aucune appli pour ouvrir ce lien", Toast.LENGTH_SHORT).show();
        }
    }

    /** Carte qui ouvre un chapitre en ligne : titre, crédits en une ligne, licence. */
    private void bindHead(View v, Seg s) {
        LicenseMetadata lic = src.license(s.ch.id);
        ((TextView) v.findViewById(R.id.headTitle)).setText(s.ch.title);
        ((TextView) v.findViewById(R.id.headSeries)).setText(src.seriesTitle());
        ((TextView) v.findViewById(R.id.headCredits)).setText(lic != null ? lic.attribution() : "");
        TextView pill = v.findViewById(R.id.headLicense);
        pill.setText(lic == null ? "" : lic.basis == LicenseMetadata.Basis.OPEN_LICENSE ? "Licence libre"
                : lic.basis == LicenseMetadata.Basis.RIGHTS_HOLDER ? "Publié par l'éditeur" : "");
        pill.setVisibility(pill.getText().length() > 0 ? View.VISIBLE : View.GONE);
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

    // ------------------------------------------------------------------ cases

    /**
     * Un morceau de tuile : sa hauteur suit sa proportion avant même que l'image soit décodée (pas de
     * saut). Coupé le long d'une gouttière inclinée, ce qui déborde de la ligne prend la couleur de la
     * gouttière.
     */
    static final class TileView extends AppCompatImageView {
        float ratio = 1f;
        private Item item;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Path clip = new Path();
        private final Rect src = new Rect();
        private final RectF dst = new RectF();

        TileView(Context ctx) {
            super(ctx);
            setScaleType(ScaleType.FIT_XY);
            setBackgroundColor(0xFF0E0C17);
        }

        void bind(Item it) {
            item = it;
            float r = it.ratio();
            if (r != ratio) {
                ratio = r;
                requestLayout();
            }
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            setMeasuredDimension(width, Math.max(1, Math.round(width * ratio)));
        }

        @Override
        protected void onDraw(Canvas c) {
            Drawable d = getDrawable();
            if (item == null || !item.sliced() || !(d instanceof BitmapDrawable)) {
                super.onDraw(c);
                return;
            }
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b == null || b.isRecycled()) return;
            float k = b.getHeight() / (float) Math.max(1, item.height);   // px de l'image décodée par px de tuile
            src.set(0, Math.round(item.srcTop * k), b.getWidth(), Math.round(item.srcBottom * k));
            int w = getWidth(), h = getHeight();
            dst.set(0, 0, w, h);
            float v = w / (float) Math.max(1, item.width);                  // px à l'écran par px de tuile
            PanelLayout.Cut gutter = item.cutBottom != null ? item.cutBottom : item.cutTop;
            if (gutter != null) c.drawColor(gutter.color);
            c.save();
            clip.reset();
            if (item.cutTop != null) {
                clip.moveTo(0, (item.cutTop.at(0, item.width) - item.srcTop) * v);
                clip.lineTo(w, (item.cutTop.at(item.width, item.width) - item.srcTop) * v);
            } else {
                clip.moveTo(0, 0);
                clip.lineTo(w, 0);
            }
            if (item.cutBottom != null) {
                clip.lineTo(w, (item.cutBottom.at(item.width, item.width) - item.srcTop) * v);
                clip.lineTo(0, (item.cutBottom.at(0, item.width) - item.srcTop) * v);
            } else {
                clip.lineTo(w, h);
                clip.lineTo(0, h);
            }
            clip.close();
            c.clipPath(clip);
            c.drawBitmap(b, src, dst, paint);
            c.restore();
        }
    }

    /**
     * Transition entre deux cases, dessinée à partir d'elles : leurs couleurs de bord qui s'éteignent dans
     * la nuit et en ressortent, un reflet flou de chacune, et des cendres de la teinte de la case du dessus
     * qui dérivent un peu moins vite que la page.
     */
    static final class GapView extends View {
        float ratio = 0.4f;
        Bitmap bg, echoTop, echoBottom;
        int accent = 0xFFA78BFA;
        long seed;
        private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();
        private final float density;

        GapView(Context ctx) {
            super(ctx);
            density = ctx.getResources().getDisplayMetrics().density;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            setMeasuredDimension(width, Math.max(1, Math.round(width * ratio)));
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (bg != null) {
                dst.set(0, 0, w, h);
                c.drawBitmap(bg, null, dst, filter);
            } else {
                c.drawColor(0xFF07060C);
            }
            if (echoTop != null) {
                dst.set(0, 0, w, h * 0.6f);
                c.drawBitmap(echoTop, null, dst, filter);
            }
            if (echoBottom != null) {
                dst.set(0, h * 0.65f, w, h);
                c.drawBitmap(echoBottom, null, dst, filter);
            }
            Random r = new Random(seed);
            int n = Math.max(8, Math.round(h / (9 * density)));
            float drift = -getTop() * 0.12f;
            int base = mix(accent, 0xFFFFFFFF, 0.4f) & 0x00FFFFFF;
            for (int i = 0; i < n; i++) {
                float x = r.nextFloat() * w;
                float y0 = (float) Math.pow(r.nextFloat(), 1.7) * h;   // plus serrées sous la case
                float y = ((y0 + drift) % h + h) % h;
                float near = 1f - y / h;
                float size = density * (0.6f + r.nextFloat() * 1.3f);
                int a = Math.round(255 * near * (0.3f + 0.55f * r.nextFloat()));
                dot.setColor(base | (Math.max(0, Math.min(255, a / 4)) << 24));
                c.drawCircle(x, y, size * 3.2f, dot);   // halo
                dot.setColor(base | (Math.max(0, Math.min(255, a)) << 24));
                c.drawCircle(x, y, size, dot);
            }
        }

        static int mix(int a, int b, float t) {
            int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
            int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
            int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        /** Dégradé du fond (petit, étiré) : couleurs du bas de la case du dessus → nuit → haut de la suivante. */
        static Bitmap background(PanelLayout.Slice above, PanelLayout.Slice below) {
            int cols = PanelLayout.EDGE, rows = 48;
            int[] px = new int[cols * rows];
            int dark = 0xFF07060C;
            for (int y = 0; y < rows; y++) {
                float t = y / (float) (rows - 1);
                float wa = (float) Math.pow(Math.max(0, 1 - t / 0.55f), 1.6);
                float wb = (float) Math.pow(Math.max(0, (t - 0.55f) / 0.45f), 1.8);
                for (int x = 0; x < cols; x++) {
                    int a = above != null ? mix(above.bottom[x], dark, 0.45f) : 0xFF120E20;
                    int b = below != null ? mix(below.top[x], dark, 0.5f) : 0xFF120E20;
                    int ch = 0;
                    for (int shift = 16; shift >= 0; shift -= 8) {
                        float v = ((dark >> shift) & 255) * (1 - wa - wb) + ((a >> shift) & 255) * wa
                                + ((b >> shift) & 255) * wb;
                        ch |= Math.max(0, Math.min(255, Math.round(v))) << shift;
                    }
                    px[y * cols + x] = 0xFF000000 | ch;
                }
            }
            return Bitmap.createBitmap(px, cols, rows, Bitmap.Config.ARGB_8888);
        }
    }

    private void bindGap(GapView v, Item g) {
        v.ratio = g.ratio;
        v.requestLayout();
        v.bg = GapView.background(g.above, g.below);
        v.accent = g.above != null && g.above.accent != 0 ? g.above.accent : 0xFFA78BFA;
        v.seed = g.from.file.getAbsolutePath().hashCode() * 31L + Math.round(g.from.srcBottom);
        v.echoTop = null;
        v.echoBottom = null;
        Item a = g.from;
        float aBottom = a.cutBottom != null ? Math.max(a.srcTop, a.cutBottom.min(a.width)) : a.srcBottom;
        float aBand = Math.min((aBottom - a.srcTop) * 0.25f, a.width * 0.3f);
        CreationImages.echo(a.file, a.width, a.height, aBottom - aBand, aBottom, true, 0.5f, v,
                R.id.creation_echo_top, b -> {
                    v.echoTop = b;
                    v.invalidate();
                });
        Item b2 = g.to;
        if (b2 != null) {
            float bTop = b2.cutTop != null ? Math.min(b2.srcBottom, b2.cutTop.max(b2.width)) : b2.srcTop;
            float bBand = Math.min((b2.srcBottom - bTop) * 0.2f, b2.width * 0.2f);
            CreationImages.echo(b2.file, b2.width, b2.height, bTop, bTop + bBand, false, 0.4f, v,
                    R.id.creation_echo_bottom, b -> {
                        v.echoBottom = b;
                        v.invalidate();
                    });
        }
        v.invalidate();
    }

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        @Override
        public int getItemCount() {
            return items.size();
        }

        @Override
        public int getItemViewType(int position) {
            return items.get(position).kind;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View v;
            if (type == TILE) {
                v = new TileView(parent.getContext());
            } else if (type == GAP) {
                v = new GapView(parent.getContext());
            } else if (type == HEAD) {
                v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_reader_credits, parent, false);
            } else {
                v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_creation_end, parent, false);
                Anim.pressAll(v);
            }
            if (type == TILE || type == GAP) {
                v.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            return new RecyclerView.ViewHolder(v) {
            };
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder h, int position) {
            Item it = items.get(position);
            if (it.kind == TILE) {
                TileView v = (TileView) h.itemView;
                v.bind(it);
                CreationImages.load(it.file, it.width, v);
            } else if (it.kind == HEAD) {
                bindHead(h.itemView, it.seg);
            } else if (it.kind == GAP) {
                if (it.to == null && position + 1 < items.size() && items.get(position + 1).kind == TILE) {
                    it.to = items.get(position + 1);
                }
                bindGap((GapView) h.itemView, it);
            } else {
                bindEnd(h.itemView, it.seg);
            }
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
