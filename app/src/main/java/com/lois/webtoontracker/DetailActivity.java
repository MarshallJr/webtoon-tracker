package com.lois.webtoontracker;

import android.Manifest;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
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
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.tabs.TabLayout;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Fiche série immersive : hero + onglets Aperçu / Mon suivi / Détails. */
public class DetailActivity extends AppCompatActivity {

    public static final String EXTRA_TITLE = "title";

    private String title;
    private DbHelper db;
    private EpisodesTab episodes;
    private boolean summaryExpanded = false;
    private boolean altExpanded = false;
    private ActivityResultLauncher<PickVisualMediaRequest> pickCover;
    private ActivityResultLauncher<String> notifPermission;

    public static void open(Context ctx, String title) {
        ctx.startActivity(new Intent(ctx, DetailActivity.class).putExtra(EXTRA_TITLE, title));
        if (ctx instanceof android.app.Activity && Build.VERSION.SDK_INT < 34) {
            ((android.app.Activity) ctx).overridePendingTransition(R.anim.detail_in, R.anim.hold_back);
        }
    }

    @Override
    public void finish() {
        super.finish();
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(R.anim.hold_return, R.anim.detail_out);
    }

    private int currentTab;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 34) {
            // La fiche monte en apparaissant, et redescend en se fermant.
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.detail_in, R.anim.hold_back);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.hold_return, R.anim.detail_out);
        }
        setContentView(R.layout.activity_detail);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        db = DbHelper.get(this);
        if (title == null) {
            finish();
            return;
        }

        View topBar = findViewById(R.id.dTopBar);
        View sticky = findViewById(R.id.dSticky);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.dRoot), (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            topBar.setPadding(topBar.getPaddingLeft(), b.top + dp(8), topBar.getPaddingRight(), dp(8));
            sticky.setPadding(sticky.getPaddingLeft(), dp(14), sticky.getPaddingRight(), b.bottom + dp(14));
            return WindowInsetsCompat.CONSUMED;
        });

        findViewById(R.id.dBack).setOnClickListener(v -> finish());
        findViewById(R.id.dMore).setOnClickListener(this::showMoreMenu);
        findViewById(R.id.dResume).setOnClickListener(v -> Resume.open(this, title));
        findViewById(R.id.dStickyResume).setOnClickListener(v -> Resume.open(this, title));
        findViewById(R.id.dBellRow).setOnClickListener(v -> toggleBell(!db.isFollowed(title)));
        findViewById(R.id.dSummary).setOnClickListener(v -> toggleSummary());
        findViewById(R.id.dSummaryMore).setOnClickListener(v -> toggleSummary());
        episodes = new EpisodesTab(this, new EpisodesTab.Host() {
            @Override
            public void onEpisodesChanged() {
                NoteWriter.writeAsync(DetailActivity.this);
                WidgetProvider.updateAllAsync(DetailActivity.this);
                bindAll();
            }

            @Override
            public void confirmDelete(DbHelper.Entry e) {
                confirmDeleteEntry(e);
            }

            @Override
            public void showAddDialog() {
                DetailActivity.this.showAddDialog();
            }
        });
        findViewById(R.id.dAltHeader).setOnClickListener(v -> {
            altExpanded = !altExpanded;
            findViewById(R.id.dAltList).setVisibility(altExpanded ? View.VISIBLE : View.GONE);
            findViewById(R.id.dAltIcon).animate().rotation(altExpanded ? 180 : 0).setDuration(200).start();
        });

        TabLayout tabs = findViewById(R.id.dTabs);
        tabs.addTab(tabs.newTab().setText("Aperçu"));
        tabs.addTab(tabs.newTab().setText("Épisodes"));
        tabs.addTab(tabs.newTab().setText("Mon suivi"));
        tabs.addTab(tabs.newTab().setText("Détails"));
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                showTab(tab.getPosition());
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });

        ((NestedScrollView) findViewById(R.id.dScroll)).setOnScrollChangeListener(
                (NestedScrollView.OnScrollChangeListener) (v, x, y, ox, oy) -> onScrolled(y));

        pickCover = registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
            if (uri == null) return;
            io(() -> {
                Covers.saveFromUri(this, title, uri);
                Covers.markUserPick(this, title);
                WidgetProvider.updateAllAsync(this);
            }, "Miniature mise à jour 🖼");
        });
        notifPermission = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (!granted) Toast.makeText(this, "Autorise les notifications dans les réglages Android pour recevoir les alertes", Toast.LENGTH_LONG).show();
        });

        bindAll();
        loadInfo(false);
        Anim.pressAll(findViewById(R.id.dRoot));
        if (savedInstanceState == null) playIntro();
    }

    /** Arrivée sur la fiche : la miniature « pop », puis le reste en cascade. */
    private void playIntro() {
        Anim.zoomIn(findViewById(R.id.dCover), 120);
        Anim.zoomIn(findViewById(R.id.dAvatar), 120);
        ViewGroup content = findViewById(R.id.dContent);
        int k = 1;
        for (int i = 0; i < content.getChildCount(); i++) {
            View c = content.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE || i == 0) continue;
            Anim.enter(c, k++);
            if (k > 6) break;
        }
        Anim.enter(((ViewGroup) content.getChildAt(0)).getChildAt(1), 1); // titre & infos
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (title != null && db != null && findViewById(R.id.dTitle) != null) bindAll(); // retour de lecture : progression à jour
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (title == null) return;
        String note = ((EditText) findViewById(R.id.dNote)).getText().toString().trim();
        DbHelper.Meta m = db.getMeta(title);
        String old = m == null || m.note == null ? "" : m.note;
        if (!note.equals(old)) {
            db.setNote(title, note.isEmpty() ? null : note);
            NoteWriter.writeAsync(this);
        }
    }

    // ------------------------------------------------------------------ Onglets & défilement

    private void showTab(int i) {
        int[] ids = {R.id.tabOverview, R.id.tabEpisodes, R.id.tabTracking, R.id.tabDetails};
        if (i == 1 && currentTab != 1) {   // les épisodes arrivent en cascade
            episodes.animateNextBind();
            episodes.bind(title);
        }
        int dir = i >= currentTab ? 1 : -1;   // glisse dans le sens de l'onglet choisi
        currentTab = i;
        for (int k = 0; k < ids.length; k++) {
            View v = findViewById(ids[k]);
            if (k == i) {
                v.setVisibility(View.VISIBLE);
                Anim.slideIn(v, dir);
            } else {
                v.setVisibility(View.GONE);
            }
        }
    }

    /** Barre du haut : se remplit et affiche miniature + titre ; bouton Reprendre collant. */
    private void onScrolled(int y) {
        View hero = findViewById(R.id.dHero);
        View topBar = findViewById(R.id.dTopBar);
        // Parallaxe : l'image floutée du haut défile moins vite que la page.
        if (Anim.on()) findViewById(R.id.dHeaderBg).setTranslationY(Math.min(y, hero.getHeight()) * 0.45f);
        float t = Math.max(0f, Math.min(1f, (y - hero.getHeight() * 0.35f) / (hero.getHeight() * 0.4f)));
        topBar.setBackgroundColor(ColorUtils.setAlphaComponent(ContextCompat.getColor(this, R.color.screen_bg), (int) (245 * t)));
        topBar.setElevation(t * dp(4));
        float tt = Math.max(0f, (t - 0.6f) / 0.4f);
        findViewById(R.id.dBarThumb).setAlpha(tt);
        findViewById(R.id.dBarTitle).setAlpha(tt);

        View resume = findViewById(R.id.dResume);
        View content = findViewById(R.id.dContent);
        int resumeBottom = content.getTop() + resume.getBottom();
        boolean showSticky = y + topBar.getHeight() > resumeBottom;
        View sticky = findViewById(R.id.dSticky);
        if (showSticky && sticky.getVisibility() != View.VISIBLE) {
            sticky.setVisibility(View.VISIBLE);
            sticky.setAlpha(0f);
            sticky.setTranslationY(dp(30));
            sticky.animate().alpha(1f).translationY(0).setDuration(180).start();
        } else if (!showSticky && sticky.getVisibility() == View.VISIBLE) {
            sticky.setVisibility(View.GONE);
        }
    }

    // ------------------------------------------------------------------ Affichage

    private DbHelper.Series series() {
        for (DbHelper.Series s : db.getSeries()) if (s.title.equalsIgnoreCase(title)) return s;
        return null;
    }

    private void bindAll() {
        DbHelper.Series s = series();
        if (s == null) {
            finish();
            return;
        }
        title = s.title;
        ((TextView) findViewById(R.id.dTitle)).setText(s.title);
        ((TextView) findViewById(R.id.dBarTitle)).setText(s.title);
        SeriesAdapter.bindCover(findViewById(R.id.dAvatar), findViewById(R.id.dCover), s.title);
        Bitmap cover = Covers.get(this, s.title);
        ShapeableImageView thumb = findViewById(R.id.dBarThumb);
        if (cover != null) thumb.setImageBitmap(cover);
        else thumb.setBackgroundColor(SeriesAdapter.colorFor(s.title));
        bindHeader();
        bindTags(s);
        bindBell();
        bindResume(s);
        bindTracking(s);
        bindProgress(s);
        bindWhere();
        bindEditions();
        bindStars();
        episodes.bind(title);
        DbHelper.Meta m = db.getMeta(title);
        EditText note = findViewById(R.id.dNote);
        if (note.getText().length() == 0 && m != null && m.note != null) note.setText(m.note);
        bindInfo(m == null ? null : SeriesInfo.parse(m.detailsJson), s);
    }

    private void bindHeader() {
        ImageView bg = findViewById(R.id.dHeaderBg);
        Bitmap cover = Covers.get(this, title);
        if (cover == null) {
            bg.setImageDrawable(null);
            bg.setBackgroundColor(SeriesAdapter.colorFor(title));
            return;
        }
        // Flou calculé une fois sur l'image (et non un effet en direct qui débordait du bandeau
        // en laissant une ligne claire sous le titre). Fondu vers le fond géré par dHeaderFade.
        bg.setImageBitmap(ImageFx.blur(cover, 300, 1));
        bg.setAlpha(0.95f);
        CoverCards.cropTop(bg, 0.12f);   // les visages sont en haut de l'affiche
    }

    private void bindTags(DbHelper.Series s) {
        ChipGroup g = findViewById(R.id.dTags);
        g.removeAllViews();
        List<String> tags = Titles.splitTags(s.tags);
        int shown = Math.min(3, tags.size());
        for (int i = 0; i < shown; i++) {
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_tag, g, false);
            c.setText(tags.get(i));
            c.setChipIcon(null);
            c.setOnClickListener(v -> showTagEditor());
            g.addView(c);
        }
        Chip more = (Chip) getLayoutInflater().inflate(R.layout.chip_tag, g, false);
        more.setChipIcon(null);
        more.setText(tags.size() > shown ? "+" + (tags.size() - shown) : tags.isEmpty() ? "＋ Ajouter des tags" : "＋");
        more.setOnClickListener(v -> showTagEditor());
        g.addView(more);
    }

    private void bindBell() {
        boolean on = db.isFollowed(title);
        ImageView icon = findViewById(R.id.dBellIcon);
        icon.setImageResource(on ? R.drawable.ic_bell_on : R.drawable.ic_bell);
        icon.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(this, on ? R.color.accent : R.color.primary_bright)));
        TextView label = findViewById(R.id.dBellLabel);
        label.setText(on ? "Alertes activées" : "Alertes");
        label.setTextColor(ContextCompat.getColor(this, on ? R.color.accent : R.color.badge_text));
        MaterialSwitch sw = findViewById(R.id.dFollowSwitch);
        sw.setOnCheckedChangeListener(null);
        sw.setChecked(on);
        sw.setOnCheckedChangeListener((b, checked) -> toggleBell(checked));
        ((TextView) findViewById(R.id.dFollowSub)).setText(on
                ? "Tu seras prévenu dès qu'un chapitre sort (EN / FR)"
                : "Une notification à chaque nouveau chapitre");
    }

    private void toggleBell(boolean on) {
        if (on == db.isFollowed(title)) return;
        if (on && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
        Follow.set(this, title, on);
        bindBell();
        View bell = findViewById(R.id.dBellIcon);
        if (on) Anim.ring(bell);
        else Anim.pop(bell);
        bell.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
        Toast.makeText(this, on ? "🔔 Alertes activées pour « " + title + " »" : "Alertes désactivées", Toast.LENGTH_SHORT).show();
    }

    private void bindResume(DbHelper.Series s) {
        Progress pr = Progress.forResume(this, s.title);
        DbHelper.Meta m = db.getMeta(title);
        boolean ep = "Épisode".equals(SourceRegistry.unit(m == null ? null : m.lastUrl));
        String ch = Detector.formatChapter(s.lastChapter);
        String label = pr != null && pr.finished() ? (ep ? "Épisode suivant" : "Chapitre suivant")
                : "Reprendre " + (ep ? "l'épisode " : "le chapitre ") + ch;
        ((MaterialButton) findViewById(R.id.dResume)).setText(label);
        ((MaterialButton) findViewById(R.id.dStickyResume)).setText(label);
        String when = "lu " + DateUtils.getRelativeTimeSpanString(s.lastReadAt, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS).toString().toLowerCase(Locale.FRANCE);
        ((TextView) findViewById(R.id.dResumeHint)).setText(pr != null && !pr.finished()
                ? "Arrêté " + (pr.hasPanel() ? pr.where() : "à " + pr.percent() + " %") + " · " + when
                : (ep ? "Épisode " : "Chapitre ") + ch + (pr != null ? " terminé · " : " · ") + when);
    }

    private void bindTracking(DbHelper.Series s) {
        List<DbHelper.Entry> h = db.getHistory(title);
        long first = Long.MAX_VALUE;
        for (DbHelper.Entry e : h) first = Math.min(first, e.readAt);
        ((TextView) findViewById(R.id.dTrackLast)).setText("Chapitre " + Detector.formatChapter(s.lastChapter));
        ((TextView) findViewById(R.id.dTrackWhen)).setText("Repris " + DateUtils.getRelativeTimeSpanString(
                s.lastReadAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().toLowerCase(Locale.FRANCE));
        ((TextView) findViewById(R.id.dTrackCount)).setText(String.valueOf(s.count));
        ((TextView) findViewById(R.id.dTrackCountLabel)).setText(s.count > 1 ? "chapitres lus" : "chapitre lu");
        ((TextView) findViewById(R.id.dTrackTime)).setText("≈ " + StatsCalc.formatDuration((long) s.count * StatsCalc.MINUTES_PER_CHAPTER));
        long weeks = first == Long.MAX_VALUE ? 1 : Math.max(1, (System.currentTimeMillis() - first) / (7L * 24 * 3600 * 1000));
        ((TextView) findViewById(R.id.dTrackPace)).setText(h.size() < 2 ? "—"
                : String.format(Locale.FRANCE, "%.1f", h.size() / (double) weeks));
        ((TextView) findViewById(R.id.dTrackFirst)).setText(first == Long.MAX_VALUE ? "—"
                : new SimpleDateFormat("d MMM yyyy", Locale.FRANCE).format(new Date(first)));
    }

    /** « Ta progression » : 32 / 36, barre qui se remplit, retard, et les payants de ton site. */
    private void bindProgress(DbHelper.Series s) {
        double last = s.lastChapter;
        List<DbHelper.Release> fresh = db.newReleases(title);
        DbHelper.Meta m = db.getMeta(title);
        SeriesInfo info = m == null ? null : SeriesInfo.parse(m.detailsJson);
        double latest = !fresh.isEmpty() ? fresh.get(0).chapter : (info != null && info.chapters > 0 ? info.chapters : 0);
        latest = Math.max(latest, db.siteLatest(title, null));   // liste complète du site où tu lis
        String unit = SourceRegistry.unit(m == null ? null : m.lastUrl).toLowerCase(Locale.FRANCE);

        TextView value = findViewById(R.id.dProgValue);
        TextView sub = findViewById(R.id.dProgSub);
        android.widget.ProgressBar bar = findViewById(R.id.dProgress);
        int target;
        if (latest > last) {
            int behind = (int) Math.ceil(latest - last);
            String total = " / " + Detector.formatChapter(latest);
            android.text.SpannableString v = new android.text.SpannableString(Detector.formatChapter(last) + total);
            v.setSpan(new android.text.style.ForegroundColorSpan(ContextCompat.getColor(this, R.color.text_soft)),
                    v.length() - total.length(), v.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            v.setSpan(new android.text.style.RelativeSizeSpan(0.78f), v.length() - total.length(), v.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            value.setText(v);
            target = (int) (1000 * last / latest);
            sub.setText(behind + " " + unit + (behind > 1 ? "s" : "") + " de retard · ≈ "
                    + StatsCalc.formatDuration((long) behind * StatsCalc.MINUTES_PER_CHAPTER) + " de lecture");
        } else if (latest > 0) {
            value.setText("À jour");
            target = 1000;
            sub.setText("Tu as lu le dernier " + unit + " connu (" + Detector.formatChapter(last) + ").");
        } else {
            value.setText(Detector.formatChapter(last));
            target = 1000;
            sub.setText(db.isFollowed(title)
                    ? "Dernière sortie en cours de recherche…"
                    : "Active les alertes pour connaître la dernière sortie.");
        }
        // La barre se remplit à l'ouverture de la fiche (et quand la valeur change).
        Object was = bar.getTag();
        if (!(was instanceof Integer) || (Integer) was != target) {
            bar.setTag(target);
            bar.setProgress(0);
            final int to = target;
            bar.postDelayed(() -> {
                if (!Anim.on()) {
                    bar.setProgress(to);
                    return;
                }
                android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofInt(bar, "progress", 0, to);
                a.setDuration(700);
                a.setInterpolator(Anim.EASE);
                a.start();
            }, 300);
        }

        // Payants repérés sur tes sites, plus loin que ton dernier lu.
        TextView paid = findViewById(R.id.dProgPaid);
        long now = System.currentTimeMillis();
        int n = 0;
        DbHelper.Lock soon = null;
        for (DbHelper.Lock l : db.getLocks(title)) {
            if (!l.active() || l.chapter <= last) continue;
            n++;
            if (l.freeAt > now && (soon == null || l.freeAt < soon.freeAt)) soon = l;
        }
        paid.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        if (n > 0) {
            paid.setText((n > 1 ? n + " payants ici · " : "Payant ici · ") + (soon != null
                    ? "le " + Detector.formatChapter(soon.chapter) + " redevient gratuit "
                    + ReadingTrackerService.inWords(soon.freeAt - now).replace("~", "")
                    : "je te préviens dès qu'ils sont gratuits"));
        }
    }

    private void bindWhere() {
        List<DbHelper.Release> fresh = db.newReleases(title);
        View card = findViewById(R.id.dWhereCard);
        card.setVisibility(fresh.isEmpty() ? View.GONE : View.VISIBLE);
        ChipGroup g = findViewById(R.id.dWhere);
        g.removeAllViews();
        Set<String> seen = new HashSet<>();
        for (DbHelper.Release r : fresh) {
            if (r.url == null || !seen.add(r.label + r.lang)) continue;
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_site, g, false);
            c.setText((r.lang == null || r.lang.isEmpty() ? "" : r.lang + " · ") + r.label + " · ch. "
                    + Detector.formatChapter(r.chapter));
            c.setOnClickListener(v -> openUrl(r.url));
            g.addView(c);
        }
    }

    // ------------------------------------------------------------------ Langues & sources

    private boolean editionsLoading;
    /** Dernière recherche lancée automatiquement (jamais plus d'une toutes les 5 min, même si elle échoue). */
    private long editionsTriedAt;

    /**
     * Carte « Langues & sources » : les éditions officielles (et autorisées) de la série, dans toutes
     * les langues, avec le dernier chapitre connu et s'il est gratuit ou payant. Activée série par série.
     */
    private int edShown = -1;

    private void bindEditions() {
        DbHelper.Meta m = db.getMeta(title);
        boolean on = m != null && m.editionsOn;
        MaterialSwitch sw = findViewById(R.id.dEdSwitch);
        sw.setOnCheckedChangeListener(null);
        sw.setChecked(on);
        sw.setOnCheckedChangeListener((b, checked) -> toggleEditions(checked));
        findViewById(R.id.dEdHeader).setOnClickListener(v -> sw.toggle());
        TextView sub = findViewById(R.id.dEdSub);
        LinearLayout list = findViewById(R.id.dEdList);
        TextView status = findViewById(R.id.dEdStatus);
        TextView add = findViewById(R.id.dEdAdd);
        View progress = findViewById(R.id.dEdProgress);
        list.removeAllViews();
        boolean loading = on && (editionsLoading || Editions.isRunning(title));
        progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (!on) {
            sub.setText("Éditions officielles et autorisées, dans toutes les langues");
            list.setVisibility(View.GONE);
            status.setVisibility(View.GONE);
            add.setVisibility(View.GONE);
            return;
        }
        List<DbHelper.Edition> eds = db.getEditions(title);
        list.setVisibility(View.VISIBLE);
        add.setVisibility(loading ? View.GONE : View.VISIBLE);
        add.setOnClickListener(v -> showAddSourceDialog());
        if (eds.isEmpty()) {
            sub.setText(loading ? "Recherche des éditions officielles…" : "Aucune édition officielle trouvée");
            if (!loading && m.editionsAt > 0) {
                TextView empty = new TextView(this);
                empty.setText("Ni AniList ni MangaDex ne listent d'édition officielle pour cette série, "
                        + "et WEBTOON ne la publie sous aucun de ses titres connus (traductions comprises).");
                empty.setTextColor(ContextCompat.getColor(this, R.color.text_soft));
                empty.setTextSize(13.5f);
                empty.setPadding(0, dp(6), 0, dp(4));
                list.addView(empty);
            }
        } else {
            sub.setText(editionsSummary(eds));
            double lastRead = db.lastRead(title);
            boolean animate = eds.size() != edShown;
            for (int i = 0; i < eds.size(); i++) {
                View row = editionRow(list, eds.get(i), lastRead);
                list.addView(row);
                if (animate) Anim.enter(row, i);   // les langues arrivent en cascade
            }
            edShown = eds.size();
        }
        status.setVisibility(m.editionsAt > 0 || loading ? View.VISIBLE : View.GONE);
        status.setText(loading ? "Recherche sur AniList, MangaDex et WEBTOON…"
                : "Vérifié " + DateUtils.getRelativeTimeSpanString(m.editionsAt, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS).toString().toLowerCase(Locale.FRANCE)
                + " · sources : AniList, MangaDex, WEBTOON · appui long : pourquoi cette source");
        long now = System.currentTimeMillis();
        if (!loading && now - m.editionsAt > Editions.STALE_MS && now - editionsTriedAt > 5 * 60_000) refreshEditions(false);
    }

    /** « 3 éditions · 2 langues · la plus avancée : ép. 40 (EN) » */
    private String editionsSummary(List<DbHelper.Edition> eds) {
        Set<String> langs = new HashSet<>();
        DbHelper.Edition top = null;
        int official = 0;
        for (DbHelper.Edition e : eds) {
            langs.add(e.lang == null ? "?" : e.lang);
            if (e.category == SourceRegistry.OFFICIAL) official++;
            if (e.latest > 0 && (top == null || e.latest > top.latest)) top = e;
        }
        String out = eds.size() + (eds.size() > 1 ? " éditions" : " édition")
                + (official == eds.size() ? (eds.size() > 1 ? " officielles" : " officielle") : "")
                + " · " + langs.size() + (langs.size() > 1 ? " langues" : " langue");
        if (top != null) out += "\nLa plus avancée : " + SourceRegistry.unitShort(top.url) + " " + Detector.formatChapter(top.latest)
                + " (" + (top.lang == null ? "?" : top.lang.toUpperCase(Locale.ROOT)) + ")";
        return out;
    }

    /** Une édition en une ligne : « FR · WEBTOON · ép. 36 · [gratuit → 32] ». */
    private View editionRow(LinearLayout parent, DbHelper.Edition e, double lastRead) {
        View row = getLayoutInflater().inflate(R.layout.item_edition, parent, false);
        ((TextView) row.findViewById(R.id.edFlag)).setText(e.lang == null ? "?" : e.lang.toUpperCase(Locale.ROOT));
        String name = e.platform == null ? SourceRegistry.name(e.url) : e.platform;
        ((TextView) row.findViewById(R.id.edName)).setText(e.latest > 0
                ? name + " · " + SourceRegistry.unitShort(e.url) + " " + Detector.formatChapter(e.latest) : name);
        TextView tag = row.findViewById(R.id.edTag);
        if (e.category != SourceRegistry.OFFICIAL) {   // officielle : le cas courant, rien à signaler
            tag.setText("AUTORISÉE");
            tint(tag, R.color.ed_auth_bg, R.color.ed_auth_text);
            tag.setVisibility(View.VISIBLE);
        }

        StringBuilder d = new StringBuilder(SourceRegistry.langName(e.lang));
        if (SourceRegistry.FASTPASS.equals(e.model) && e.freeUpto > 0) d.append(" · suivants en Fast Pass (appli)");
        else if (SourceRegistry.PREVIEW.equals(e.model)) d.append(" · derniers en avant-première payante");
        else if (SourceRegistry.WAIT.equals(e.model)) d.append(" · gratuit en attendant");
        else if (e.userAdded && e.evidence != null) d.append(" · ").append(e.evidence.toLowerCase(Locale.FRANCE));
        ((TextView) row.findViewById(R.id.edDetail)).setText(d);

        // Gratuit / payant, vu depuis ton dernier chapitre lu : « gratuit → 32 » ou « payant dès 33 ».
        TextView badge = row.findViewById(R.id.edBadge);
        String b = null;
        int bg = R.color.badge_bg, fg = R.color.badge_text;
        boolean freeAll = SourceRegistry.FREE.equals(e.model);
        if (e.freeUpto > 0 && !freeAll) {
            if (lastRead >= e.freeUpto) {
                b = "payant dès " + Detector.formatChapter(Math.floor(e.freeUpto) + 1);
                bg = R.color.ed_paid_bg;
                fg = R.color.ed_paid_text;
            } else {
                b = "gratuit → " + Detector.formatChapter(e.freeUpto);
                bg = R.color.ed_free_bg;
                fg = R.color.ed_free_text;
            }
        } else if (freeAll || SourceRegistry.PREVIEW.equals(e.model)) {
            b = "gratuit";
            bg = R.color.ed_free_bg;
            fg = R.color.ed_free_text;
        } else if (SourceRegistry.WAIT.equals(e.model)) {
            b = "attente";
        } else if (SourceRegistry.PAID.equals(e.model)) {
            b = "payant";
            bg = R.color.ed_paid_bg;
            fg = R.color.ed_paid_text;
        }
        if (b != null) {
            badge.setText(b);
            tint(badge, bg, fg);
            badge.setVisibility(View.VISIBLE);
        }
        row.setOnClickListener(v -> openUrl(e.url));
        row.setOnLongClickListener(v -> {
            showEditionInfo(e);
            return true;
        });
        return row;
    }

    private void tint(TextView v, int bgColor, int textColor) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(999));
        g.setColor(ContextCompat.getColor(this, bgColor));
        v.setBackground(g);
        v.setTextColor(ContextCompat.getColor(this, textColor));
    }

    /** Appui long : pourquoi cette source est classée officielle / autorisée. */
    private void showEditionInfo(DbHelper.Edition e) {
        boolean official = e.category == SourceRegistry.OFFICIAL;
        StringBuilder msg = new StringBuilder();
        msg.append(official
                ? "Édition officielle : publiée par l'éditeur ou une plateforme sous licence."
                : "Source autorisée : publiée par l'auteur lui-même, ou citée par un canal officiel de la série.");
        msg.append("\n\nPreuve : ").append(e.evidence == null ? "—" : e.evidence);
        if (e.proof != null) msg.append("\n").append(e.proof);
        msg.append("\n\nLangue : ").append(SourceRegistry.langName(e.lang));
        if (e.latest > 0) {
            msg.append("\nDernier chapitre connu : ").append(Detector.formatChapter(e.latest));
            if (SourceRegistry.FASTPASS.equals(e.model)) {
                msg.append(" (dernier épisode public du site ; les plus récents se paient en Fast Pass sur l'appli WEBTOON, "
                        + "puis deviennent gratuits). La numérotation peut différer d'une langue à l'autre.");
            }
        }
        MaterialAlertDialogBuilder dlg = new MaterialAlertDialogBuilder(this)
                .setTitle(SourceRegistry.flag(e.lang) + "  " + (e.platform == null ? SourceRegistry.name(e.url) : e.platform))
                .setMessage(msg)
                .setPositiveButton("Ouvrir", (x, w) -> openUrl(e.url))
                .setNegativeButton("Fermer", null);
        if (e.userAdded) {
            dlg.setNeutralButton("Retirer", (x, w) -> {
                db.deleteEdition(title, e.url);
                bindAll();
            });
        }
        dlg.show();
    }

    private void toggleEditions(boolean on) {
        DbHelper.Meta m = db.getMeta(title);
        if (m != null && m.editionsOn == on) return;
        db.setEditionsOn(title, on);
        if (on) {
            refreshEditions(true);
        } else {
            db.deleteReleases(title, Editions.RELEASE_SOURCE);   // plus d'éditions dans la liste ni les alertes
        }
        bindAll();
    }

    private void refreshEditions(boolean userAsked) {
        if (editionsLoading) return;
        editionsLoading = true;
        editionsTriedAt = System.currentTimeMillis();
        new Thread(() -> {
            int n = -1;
            try {
                n = Editions.refresh(this, title);
            } catch (Exception ex) {
                App.saveError(this, "Éditions", ex);
            }
            final int found = n;
            runOnUiThread(() -> {
                editionsLoading = false;
                if (isFinishing() || isDestroyed()) return;
                bindAll();
                if (userAsked && found >= 0) {
                    Toast.makeText(this, found == 0 ? "Aucune édition officielle trouvée"
                            : found + (found > 1 ? " éditions officielles trouvées" : " édition officielle trouvée"),
                            Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    /** Ajouter une source autorisée : acceptée seulement si un canal officiel la cite (page vérifiée). */
    private void showAddSourceDialog() {
        View v = getLayoutInflater().inflate(R.layout.dialog_add_source, null);
        EditText src = v.findViewById(R.id.asSource), proof = v.findViewById(R.id.asProof);
        TextView hint = v.findViewById(R.id.asHint);
        List<String> channels = Editions.channels(this, title);
        Set<String> hosts = new java.util.LinkedHashSet<>();
        for (String c : channels) {
            String h = SourceRegistry.host(c);
            if (h != null) hosts.add(h);
        }
        String base = channels.isEmpty()
                ? "Aucun canal officiel connu pour cette série : une preuve ne peut pas être vérifiée."
                : "La preuve doit être une page publique d'un canal officiel ("
                + android.text.TextUtils.join(", ", new ArrayList<>(hosts).subList(0, Math.min(4, hosts.size())))
                + "…) qui cite cette source. Exemple : l'annonce d'une traduction officielle par l'éditeur.";
        hint.setText(base);
        androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle("Source autorisée")
                .setView(v)
                .setPositiveButton("Vérifier", null)
                .setNegativeButton("Annuler", null)
                .create();
        d.setOnShowListener(x -> d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(btn -> {
            String s = src.getText() == null ? "" : src.getText().toString();
            String p = proof.getText() == null ? "" : proof.getText().toString();
            btn.setEnabled(false);
            hint.setTextColor(ContextCompat.getColor(this, R.color.text_soft));
            hint.setText("Vérification de la preuve…");
            new Thread(() -> {
                String err;
                try {
                    err = Editions.addAuthorized(this, title, s, p);
                } catch (Exception ex) {
                    err = "Vérification impossible : " + ex.getMessage();
                }
                final String e = err;
                runOnUiThread(() -> {
                    btn.setEnabled(true);
                    if (e == null) {
                        d.dismiss();
                        Toast.makeText(this, "Source autorisée ajoutée ✓", Toast.LENGTH_SHORT).show();
                        bindAll();
                    } else {
                        hint.setTextColor(ContextCompat.getColor(this, R.color.ed_paid_text));
                        hint.setText(e);
                    }
                });
            }).start();
        }));
        d.show();
    }

    private void bindStars() {
        LinearLayout box = findViewById(R.id.dStars);
        box.removeAllViews();
        DbHelper.Meta m = db.getMeta(title);
        int rating = m == null ? 0 : m.rating;
        for (int i = 1; i <= 5; i++) {
            ImageView star = new ImageView(this);
            star.setImageResource(i <= rating ? R.drawable.ic_star : R.drawable.ic_star_outline);
            star.setImageTintList(android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(this, i <= rating ? R.color.accent : R.color.badge_text)));
            star.setPadding(dp(2), dp(2), dp(8), dp(2));
            star.setTag(R.id.anim_press, Boolean.TRUE); // les étoiles ont leur propre animation
            final int value = i;
            star.setOnClickListener(v -> {
                int cur = db.getMeta(title) == null ? 0 : db.getMeta(title).rating;
                int next = cur == value ? 0 : value;
                db.setRating(title, next);
                NoteWriter.writeAsync(this);
                bindStars();
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                // les étoiles s'allument une à une
                LinearLayout row = findViewById(R.id.dStars);
                for (int k = 0; k < next && k < row.getChildCount(); k++) {
                    View st = row.getChildAt(k);
                    st.postDelayed(() -> Anim.pop(st), k * 55L);
                }
            });
            box.addView(star, new LinearLayout.LayoutParams(dp(46), dp(40)));
        }
    }

    private static String sourceLabel(String s) {
        switch (s) {
            case "app": return "Appli de lecture";
            case "manuel": return "Ajouté à la main";
            case DbHelper.SOURCE_BEFORE: return "Lu ailleurs";
            case "sauvegarde": return "Restauré";
            default: return s;
        }
    }

    // ------------------------------------------------------------------ Infos en ligne (résumé…)

    private void loadInfo(boolean force) {
        DbHelper.Meta m = db.getMeta(title);
        boolean fresh = m != null && m.detailsJson != null
                && m.detailsJson.contains("\"v\":" + SeriesInfo.VERSION)          // fiche à jour de la correspondance des titres
                && System.currentTimeMillis() - m.detailsAt < SeriesInfo.MAX_AGE_MS;
        if (fresh && !force) return;
        new Thread(() -> {
            SeriesInfo info = null;
            try {
                info = SeriesInfo.fetch(this, title);
            } catch (Exception ignored) {
            }
            final SeriesInfo i = info;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (i != null) {
                    bindAll();          // couverture, tags, liens WEBTOON… ont pu changer
                    bindHeader();
                } else if (db.getMeta(title) == null || db.getMeta(title).detailsJson == null) {
                    ((TextView) findViewById(R.id.dSummary)).setText(
                            "Pas de résumé trouvé (vérifie ta connexion, ou le titre est peut-être trop différent du titre officiel).");
                }
            });
        }).start();
    }

    private void bindInfo(SeriesInfo i, DbHelper.Series s) {
        TextView meta = findViewById(R.id.dMeta);
        TextView format = findViewById(R.id.dFormat);
        TextView year = findViewById(R.id.dYear);
        if (i == null) {
            meta.setText(CoverCards.goldStars(this, s != null && s.score > 0 ? "★ " + SeriesAdapter.formatScore(s.score) + " / 10" : ""));
            format.setVisibility(View.GONE);
            findViewById(R.id.dAuthors).setVisibility(View.GONE);
            year.setText("");
            findViewById(R.id.dGenresTitle).setVisibility(View.GONE);
            findViewById(R.id.dCreditsTitle).setVisibility(View.GONE);
            findViewById(R.id.dCredits).setVisibility(View.GONE);
            return;
        }
        format.setVisibility(i.format == null ? View.GONE : View.VISIBLE);
        if (i.format != null) format.setText(i.format.toUpperCase(Locale.FRANCE));
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        for (String[] c : i.credits) if (names.size() < 3 && c[0] != null && !c[0].trim().isEmpty()) names.add(c[0].trim());
        TextView authors = findViewById(R.id.dAuthors);
        authors.setVisibility(names.isEmpty() ? View.GONE : View.VISIBLE);
        authors.setText(String.join(" · ", names));
        year.setText(i.year > 0 ? String.valueOf(i.year) : "");
        List<String> parts = new ArrayList<>();
        if (i.status != null) parts.add("● " + i.status);
        if (i.score > 0) parts.add("★ " + String.format(Locale.FRANCE, "%.1f", i.score / 10.0) + " / 10");
        meta.setText(CoverCards.goldStars(this, String.join("   |   ", parts)));

        TextView sum = findViewById(R.id.dSummary);
        sum.setText(i.summary == null ? "Pas de résumé disponible pour cette série." : i.summary);
        ((TextView) findViewById(R.id.dSummarySrc)).setText(i.summarySource == null ? "" : i.summarySource);
        sum.post(() -> {
            boolean longText = sum.getLayout() != null && sum.getLineCount() > 0
                    && sum.getLayout().getEllipsisCount(sum.getLineCount() - 1) > 0;
            findViewById(R.id.dSummaryMore).setVisibility(longText || summaryExpanded ? View.VISIBLE : View.GONE);
        });

        // À propos de la série
        LinearLayout infos = findViewById(R.id.dInfos);
        infos.removeAllViews();
        addInfo(infos, "Format", i.format);
        addInfo(infos, "Origine", i.origin);
        addInfo(infos, "Publication", i.year > 0 ? "Depuis " + i.year : null);
        addInfo(infos, "Statut", i.status == null ? null : "● " + i.status);
        addInfo(infos, "Chapitres", i.chapters > 0 ? String.valueOf(i.chapters) : null);
        addInfo(infos, "Note AniList", i.score > 0 ? "★ " + String.format(Locale.FRANCE, "%.1f", i.score / 10.0) + " / 10" : null);
        findViewById(R.id.dInfoCard).setVisibility(infos.getChildCount() > 0 ? View.VISIBLE : View.GONE);

        // Genres
        ChipGroup genres = findViewById(R.id.dGenres);
        genres.removeAllViews();
        for (String g : i.genres) {
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_site, genres, false);
            c.setChipIcon(null);
            c.setText(g);
            c.setClickable(false);
            genres.addView(c);
        }
        findViewById(R.id.dGenresTitle).setVisibility(i.genres.isEmpty() ? View.GONE : View.VISIBLE);

        // Crédits
        LinearLayout credits = findViewById(R.id.dCredits);
        credits.removeAllViews();
        for (int k = 0; k < i.credits.size(); k++) {
            String[] c = i.credits.get(k);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(10), 0, dp(10));
            ImageView ic = new ImageView(this);
            ic.setImageResource(R.drawable.ic_person);
            ic.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_soft)));
            row.addView(ic, new LinearLayout.LayoutParams(dp(24), dp(24)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(14), 0, 0, 0);
            TextView name = new TextView(this);
            name.setText(c[0]);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            name.setTextColor(ContextCompat.getColor(this, R.color.text_main));
            TextView role = new TextView(this);
            role.setText(c[1]);
            role.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            role.setTextColor(ContextCompat.getColor(this, R.color.text_soft));
            col.addView(name);
            col.addView(role);
            row.addView(col);
            if (k > 0) credits.addView(divider());
            credits.addView(row);
        }
        boolean hasCredits = !i.credits.isEmpty();
        findViewById(R.id.dCreditsTitle).setVisibility(hasCredits ? View.VISIBLE : View.GONE);
        credits.setVisibility(hasCredits ? View.VISIBLE : View.GONE);

        MaterialButton ani = findViewById(R.id.dAniList);
        ani.setVisibility(i.siteUrl == null ? View.GONE : View.VISIBLE);
        ani.setOnClickListener(v -> openUrl(i.siteUrl));

        findViewById(R.id.dAltCard).setVisibility(i.altTitles.isEmpty() ? View.GONE : View.VISIBLE);
        ((TextView) findViewById(R.id.dAltList)).setText(String.join("\n", i.altTitles));

        LinearLayout recos = findViewById(R.id.dRecos);
        recos.removeAllViews();
        for (SeriesInfo.Reco r : i.recos) recos.addView(recoCard(r));
        Anim.pressAll(recos);
        if (recos.getChildCount() > 0 && recos.getTag() == null) {   // la 1re fois : les cartes glissent en cascade
            recos.setTag(Boolean.TRUE);
            Anim.stagger(recos);
        }
        int vis = i.recos.isEmpty() ? View.GONE : View.VISIBLE;
        findViewById(R.id.dRecoTitle).setVisibility(vis);
        findViewById(R.id.dRecoScroll).setVisibility(vis);
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(ContextCompat.getColor(this, R.color.hairline));
        d.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1)));
        return d;
    }

    private void addInfo(LinearLayout box, String label, String value) {
        if (value == null || value.isEmpty()) return;
        if (box.getChildCount() > 0) box.addView(divider());
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, dp(12));
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(ContextCompat.getColor(this, R.color.text_soft));
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(ContextCompat.getColor(this, value.startsWith("●") ? R.color.text_main : R.color.text_main));
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        if (value.startsWith("●")) {
            android.text.SpannableString sp = new android.text.SpannableString(value);
            sp.setSpan(new android.text.style.ForegroundColorSpan(ContextCompat.getColor(this, R.color.online)),
                    0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            v.setText(sp);
        }
        if (value.startsWith("★")) {
            android.text.SpannableString sp = new android.text.SpannableString(value);
            sp.setSpan(new android.text.style.ForegroundColorSpan(ContextCompat.getColor(this, R.color.accent)),
                    0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            v.setText(sp);
        }
        row.addView(l, new LinearLayout.LayoutParams(dp(120), -2));
        row.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(row);
    }

    private View recoCard(SeriesInfo.Reco r) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(108), -2);
        lp.rightMargin = dp(12);
        card.setLayoutParams(lp);

        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.setElevation(dp(5));
        if (Build.VERSION.SDK_INT >= 28) {
            frame.setOutlineSpotShadowColor(ContextCompat.getColor(this, R.color.card_shadow));
            frame.setOutlineAmbientShadowColor(ContextCompat.getColor(this, R.color.card_shadow));
        }
        frame.setBackgroundResource(R.drawable.bg_card);
        ShapeableImageView img = new ShapeableImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setShapeAppearanceModel(img.getShapeAppearanceModel().toBuilder().setAllCornerSizes(dp(16)).build());
        img.setBackgroundColor(ContextCompat.getColor(this, R.color.badge_bg));
        frame.addView(img, new android.widget.FrameLayout.LayoutParams(-1, -1));
        ImageLoader.load(r.cover, img);
        if (r.score > 0) {
            TextView score = new TextView(this);
            score.setText("★ " + SeriesAdapter.formatScore(r.score));
            score.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            score.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.inter_bold));
            score.setTextColor(0xFFFFFFFF);
            score.setBackgroundResource(R.drawable.bg_new_badge);
            score.setPadding(dp(7), dp(2), dp(7), dp(2));
            android.widget.FrameLayout.LayoutParams sp = new android.widget.FrameLayout.LayoutParams(-2, -2);
            sp.leftMargin = dp(6);
            sp.topMargin = dp(6);
            frame.addView(score, sp);
        }
        card.addView(frame, new LinearLayout.LayoutParams(dp(108), dp(152)));

        TextView t = new TextView(this);
        t.setText(r.title);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.inter_semibold));
        t.setTextColor(ContextCompat.getColor(this, R.color.text_main));
        t.setPadding(0, dp(7), 0, 0);
        card.addView(t);

        List<String> hint = new ArrayList<>();
        if (r.country != null) hint.add(r.country);
        if (!r.links.isEmpty()) hint.add(r.links.get(0)[0]);
        if (!hint.isEmpty()) {
            TextView h = new TextView(this);
            h.setText(String.join(" · ", hint));
            h.setMaxLines(1);
            h.setEllipsize(android.text.TextUtils.TruncateAt.END);
            h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            h.setTextColor(ContextCompat.getColor(this, R.color.text_soft));
            card.addView(h);
        }
        card.setOnClickListener(v -> showRecoSites(r));
        return card;
    }

    /** Où lire / découvrir une recommandation : sites officiels connus + bases de recherche. */
    private void showRecoSites(SeriesInfo.Reco r) {
        List<String> labels = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String[] l : r.links) {
            if (!seen.add(l[0].toLowerCase(Locale.ROOT))) continue;
            labels.add("📖  Lire sur " + l[0]);
            urls.add(l[1]);
        }
        String q = Uri.encode(r.title);
        if (r.siteUrl != null) {
            labels.add("ℹ️  Fiche, avis et note (AniList)");
            urls.add(r.siteUrl);
        }
        labels.add("🔎  Chercher sur MangaDex (scans EN / FR)");
        urls.add("https://mangadex.org/search?q=" + q);
        labels.add("🔎  Chercher sur MangaUpdates (toutes les sorties)");
        urls.add("https://www.mangaupdates.com/search.html?search=" + q);
        if (!seen.contains("webtoon")) {
            labels.add("🔎  Chercher sur WEBTOON");
            urls.add("https://www.webtoons.com/fr/search?keyword=" + q);
        }
        labels.add("🌐  Rechercher sur le web");
        urls.add("https://www.google.com/search?q=" + Uri.encode(r.title + " webtoon"));

        String sub = (r.score > 0 ? "★ " + SeriesAdapter.formatScore(r.score) + " / 10" : "")
                + (r.country != null ? (r.score > 0 ? "  ·  " : "") + r.country : "");
        new MaterialAlertDialogBuilder(this)
                .setTitle(sub.isEmpty() ? r.title : r.title + "\n" + sub)
                .setItems(labels.toArray(new String[0]), (d, w) -> openUrl(urls.get(w)))
                .setNegativeButton("Fermer", null)
                .show();
    }

    private void toggleSummary() {
        summaryExpanded = !summaryExpanded;
        TextView sum = findViewById(R.id.dSummary);
        sum.setMaxLines(summaryExpanded ? Integer.MAX_VALUE : 5);
        ((TextView) findViewById(R.id.dSummaryMore)).setText(summaryExpanded ? "Réduire" : "Lire la suite");
        findViewById(R.id.dSummaryMore).setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ Menu ⋮

    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 7, 0, "✏️  Renommer la série");
        menu.getMenu().add(0, 1, 0, "🏷  Modifier les tags");
        menu.getMenu().add(0, 2, 1, "🔗  Fusionner avec une autre série");
        menu.getMenu().add(0, 3, 2, "🖼  Changer la miniature");
        menu.getMenu().add(0, 4, 3, "🌐  Lier manuellement à WEBTOON");
        menu.getMenu().add(0, 5, 4, "🔄  Actualiser les infos");
        menu.getMenu().add(0, 6, 5, "🗑  Supprimer la série");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: showTagEditor(); break;
                case 2: showMergePicker(); break;
                case 3: showCoverMenu(); break;
                case 4: showLinkDialog(); break;
                case 5:
                    ((TextView) findViewById(R.id.dSummary)).setText("Chargement du résumé…");
                    loadInfo(true);
                    break;
                case 6: confirmDeleteSeries(); break;
                case 7: showRenameDialog(); break;
            }
            return true;
        });
        menu.show();
    }

    // ------------------------------------------------------------------ Actions

    private static final String[] SUGGESTED_TAGS = {"Action", "Fantasy", "Romance", "Comédie", "Drame",
            "Murim", "Isekai", "Régression", "Thriller", "Horreur", "Sport", "Slice of life", "En cours", "Terminé", "Favori ⭐"};

    private void showTagEditor() {
        DbHelper.Series s = series();
        if (s == null) return;
        Set<String> all = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Collections.addAll(all, SUGGESTED_TAGS);
        all.addAll(db.allTags());
        List<String> current = Titles.splitTags(s.tags);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(6), dp(20), 0);
        ChipGroup group = new ChipGroup(this);
        for (String t : all) {
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_filter, group, false);
            c.setId(View.generateViewId());
            c.setText(t);
            for (String cur : current) if (cur.equalsIgnoreCase(t)) c.setChecked(true);
            group.addView(c);
        }
        box.addView(group);
        EditText custom = new EditText(this);
        custom.setHint("Autre tag (ex : Lecture du dimanche)");
        custom.setSingleLine(true);
        box.addView(custom);

        new MaterialAlertDialogBuilder(this)
                .setTitle("🏷 Tags")
                .setView(box)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < group.getChildCount(); i++) {
                        Chip c = (Chip) group.getChildAt(i);
                        if (c.isChecked()) sb.append(c.getText()).append(',');
                    }
                    sb.append(custom.getText());
                    db.setTags(title, sb.toString());
                    NoteWriter.writeAsync(this);
                    bindAll();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void showMergePicker() {
        List<String> others = new ArrayList<>();
        for (DbHelper.Series o : db.getSeries()) if (!o.title.equalsIgnoreCase(title)) others.add(o.title);
        if (others.isEmpty()) {
            Toast.makeText(this, "Aucune autre série à fusionner", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] items = others.toArray(new String[0]);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Fusionner « " + title + " » avec…")
                .setItems(items, (d, w) -> new MaterialAlertDialogBuilder(this)
                        .setMessage("Les chapitres de « " + items[w] + " » seront rangés dans « " + title + " ».")
                        .setPositiveButton("Fusionner", (d2, w2) -> {
                            db.mergeSeries(items[w], title);
                            Covers.merge(this, items[w], title);
                            NoteWriter.writeAsync(this);
                            WidgetProvider.updateAllAsync(this);
                            bindAll();
                        })
                        .setNegativeButton("Annuler", null)
                        .show())
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void showCoverMenu() {
        String[] items = {"🖼 Choisir une image dans la galerie", "🔄 Revenir à la miniature automatique", "🗑 Supprimer la miniature"};
        new MaterialAlertDialogBuilder(this)
                .setTitle("Miniature")
                .setItems(items, (d, w) -> {
                    if (w == 0) {
                        pickCover.launch(new PickVisualMediaRequest.Builder()
                                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
                        return;
                    }
                    Covers.delete(this, title);
                    getSharedPreferences("covers_meta", MODE_PRIVATE).edit()
                            .putLong("try_" + title.toLowerCase(Locale.ROOT), w == 1 ? 0 : System.currentTimeMillis())
                            .apply();
                    if (w == 1) CoverWorker.enqueueIfNeeded(this);
                    WidgetProvider.updateAllAsync(this);
                    bindAll();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    /** Corriger un nom mal lu (libellé de site, romanisation…). Un nom déjà pris fusionne les deux séries. */
    private void showRenameDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(title);
        input.setSelectAllOnFocus(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(input, new LinearLayout.LayoutParams(-1, -2));
        new MaterialAlertDialogBuilder(this)
                .setTitle("Renommer la série")
                .setView(box)
                .setPositiveButton("Renommer", (d, w) -> {
                    String name = input.getText().toString().replaceAll("\\s+", " ").trim();
                    if (name.length() < 2 || name.equals(title)) return;
                    if (TitleSanity.isJunk(name)) {
                        Toast.makeText(this, "Ce nom ressemble à un bouton de site, pas à un titre", Toast.LENGTH_LONG).show();
                        return;
                    }
                    String target = db.resolveTitle(name);
                    if (target.equalsIgnoreCase(title)) target = name;   // même série : simple changement d'écriture
                    String from = title;
                    String into = target;
                    Runnable apply = () -> new Thread(() -> {
                        Repair.rename(this, from, into, Repair.looksBroken(from));
                        NoteWriter.write(this);
                        WidgetProvider.updateAll(this);
                        CoverWorker.enqueueIfNeeded(this);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, "Série renommée ✅", Toast.LENGTH_SHORT).show();
                            getIntent().putExtra(EXTRA_TITLE, into);   // la fiche se recharge sous son nouveau nom
                            recreate();
                        });
                    }).start();
                    boolean merge = false;
                    for (DbHelper.Series o : db.getSeries()) {
                        if (o.title.equalsIgnoreCase(into) && !o.title.equalsIgnoreCase(from)) merge = true;
                    }
                    if (!merge) {
                        apply.run();
                        return;
                    }
                    new MaterialAlertDialogBuilder(this)
                            .setMessage("« " + into + " » existe déjà : les chapitres de « " + from + " » y seront rangés.")
                            .setPositiveButton("Fusionner", (d2, w2) -> apply.run())
                            .setNegativeButton("Annuler", null)
                            .show();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void showLinkDialog() {
        EditText input = new EditText(this);
        input.setHint("https://www.webtoons.com/fr/…/list?title_no=…");
        input.setSingleLine(true);
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence clip = cm.getPrimaryClip().getItemAt(0).getText();
            if (clip != null && clip.toString().contains("webtoons.com")) input.setText(clip);
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView help = new TextView(this);
        help.setText("Rarement utile : la série est trouvée automatiquement. Sinon, colle ici le lien de la série sur webtoons.com.");
        help.setTextColor(ContextCompat.getColor(this, R.color.text_soft));
        box.addView(help);
        box.addView(input);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Lier à WEBTOON")
                .setView(box)
                .setPositiveButton("Lier", (d, w) -> {
                    String[] parsed = Detector.parseSeriesLink(input.getText().toString());
                    if (parsed == null) {
                        Toast.makeText(this, "Lien non reconnu (il doit contenir title_no=…)", Toast.LENGTH_LONG).show();
                        return;
                    }
                    db.linkWebtoons(title, parsed[0], parsed[1]);
                    if (db.isFollowed(title)) ChapterCheckWorker.checkNow(this);
                    Toast.makeText(this, "Série liée ✅", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void showAddDialog() {
        EditText chapter = new EditText(this);
        chapter.setHint("Chapitre (ex : 42) ou plage (ex : 1-37)");
        chapter.setInputType(InputType.TYPE_CLASS_TEXT);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(chapter, new LinearLayout.LayoutParams(-1, -2));
        new MaterialAlertDialogBuilder(this)
                .setTitle("Ajouter des chapitres lus")
                .setView(box)
                .setPositiveButton("Ajouter", (d, w) -> {
                    try {
                        String txt = chapter.getText().toString().trim().replace(',', '.').replace('→', '-');
                        java.util.regex.Matcher range = java.util.regex.Pattern
                                .compile("^(\\d+)\\s*(?:-|à|a)\\s*(\\d+)$").matcher(txt);
                        if (range.find()) {
                            int a = Integer.parseInt(range.group(1)), b = Integer.parseInt(range.group(2));
                            if (b < a || b - a > 3000) throw new NumberFormatException();
                            int added = db.markRangeRead(title, a, b, System.currentTimeMillis());
                            Toast.makeText(this, added + " chapitres ajoutés", Toast.LENGTH_SHORT).show();
                        } else {
                            db.insertRead(title, Double.parseDouble(txt), System.currentTimeMillis(), "manuel");
                        }
                        NoteWriter.writeAsync(this);
                        WidgetProvider.updateAllAsync(this);
                        bindAll();
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, "Numéro de chapitre invalide", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void confirmDeleteEntry(DbHelper.Entry e) {
        new MaterialAlertDialogBuilder(this)
                .setMessage("Marquer le chapitre " + Detector.formatChapter(e.chapter) + " comme non lu ?")
                .setPositiveButton("Non lu", (d, w) -> {
                    db.deleteEntry(e.id);
                    ChapterThumbs.delete(this, title, e.chapter);
                    NoteWriter.writeAsync(this);
                    WidgetProvider.updateAllAsync(this);
                    bindAll();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void confirmDeleteSeries() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Supprimer la série ?")
                .setMessage("« " + title + " » et tout son historique seront supprimés.")
                .setPositiveButton("Supprimer", (d, w) -> {
                    db.deleteSeries(title);
                    Covers.delete(this, title);
                    Follow.sync(this);
                    NoteWriter.writeAsync(this);
                    WidgetProvider.updateAllAsync(this);
                    finish();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    // ------------------------------------------------------------------ Utilitaires

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "Impossible d'ouvrir le lien", Toast.LENGTH_SHORT).show();
        }
    }

    interface IoTask {
        void run() throws Exception;
    }

    private void io(IoTask task, String okMessage) {
        new Thread(() -> {
            String msg = okMessage;
            try {
                task.run();
            } catch (Exception e) {
                msg = "Échec : " + e.getMessage();
            }
            final String m = msg;
            runOnUiThread(() -> {
                Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
                bindAll();
            });
        }).start();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
