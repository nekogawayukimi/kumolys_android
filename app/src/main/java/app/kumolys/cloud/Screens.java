package app.kumolys.cloud;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Écrans posés par-dessus la page : hors connexion et verrouillage. */
final class Screens {
    private final Activity a;
    private final FrameLayout root;
    private View offline;
    private View lock;

    Screens(Activity a, FrameLayout root) {
        this.a = a;
        this.root = root;
    }

    private int dp(int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(dp(32), dp(32), dp(32), dp(32));
        l.setBackgroundColor(0xff0f1d3a);
        l.setClickable(true);
        ImageView logo = new ImageView(a);
        logo.setImageResource(R.mipmap.ic_launcher);
        l.addView(logo, new LinearLayout.LayoutParams(dp(88), dp(88)));
        return l;
    }

    private TextView text(String s, int sp, boolean bold, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(12), 0, 0);
        return t;
    }

    private Button button(String s, boolean primary, Runnable onClick) {
        Button b = new Button(a);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(primary ? 0xffffffff : 0xff8fb4ff);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(22));
        if (primary) bg.setColor(0xff3d78d6);
        else bg.setStroke(dp(1), 0xff3b5a8e);
        b.setBackground(bg);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(260), dp(48));
        p.topMargin = dp(16);
        return p;
    }

    void showOffline(String host, boolean certificate, Runnable retry, Runnable settings) {
        hideOffline();
        LinearLayout l = column();
        l.addView(text(a.getString(certificate ? R.string.offline_cert_title : R.string.offline_title, host),
                20, true, 0xffffffff));
        l.addView(text(a.getString(certificate ? R.string.offline_cert_text : R.string.offline_text),
                14, false, 0xffa9bbdc));
        l.addView(button(a.getString(R.string.retry), true, retry), buttonParams());
        l.addView(button(a.getString(R.string.app_settings), false, settings), buttonParams());
        offline = l;
        root.addView(l, new FrameLayout.LayoutParams(-1, -1));
        if (lock != null) lock.bringToFront();
    }

    void hideOffline() {
        if (offline != null) root.removeView(offline);
        offline = null;
    }

    void showLock(Runnable unlock) {
        if (lock != null) return;
        LinearLayout l = column();
        l.addView(text(a.getString(R.string.lock_title), 20, true, 0xffffffff));
        l.addView(button(a.getString(R.string.unlock), true, unlock), buttonParams());
        lock = l;
        root.addView(l, new FrameLayout.LayoutParams(-1, -1));
    }

    void hideLock() {
        if (lock != null) root.removeView(lock);
        lock = null;
    }

    boolean lockShown() {
        return lock != null;
    }
}
