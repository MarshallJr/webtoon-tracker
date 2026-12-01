package com.lois.webtoontracker;

import android.app.Activity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

/** Petite boîte d'avancement (« 12 / 50 ») pendant un import de planches. */
final class ProgressBox {

    private final AlertDialog dialog;
    private final TextView label;
    private final LinearProgressIndicator bar;

    private ProgressBox(AlertDialog dialog, TextView label, LinearProgressIndicator bar) {
        this.dialog = dialog;
        this.label = label;
        this.bar = bar;
    }

    static ProgressBox show(Activity a, String title, String first) {
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(24 * d);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView label = new TextView(a);
        label.setTextColor(a.getColor(R.color.text_soft));
        label.setText(first);
        LinearProgressIndicator bar = new LinearProgressIndicator(a);
        bar.setIndicatorColor(a.getColor(R.color.primary_bright));
        bar.setTrackCornerRadius(Math.round(4 * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(10 * d);
        box.addView(label);
        box.addView(bar, lp);
        AlertDialog dialog = new MaterialAlertDialogBuilder(a)
                .setTitle(title)
                .setView(box)
                .setCancelable(false)
                .show();
        return new ProgressBox(dialog, label, bar);
    }

    void update(int done, int total) {
        label.setText(done + " / " + total);
        bar.setMax(Math.max(1, total));
        bar.setProgressCompat(done, true);
    }

    void dismiss() {
        if (dialog.isShowing()) dialog.dismiss();
    }
}
