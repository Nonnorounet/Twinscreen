package com.nonnorounet.twinscreen;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Tablet side: the phone's screen, fit to the tablet or at true physical size, with a small auto-hiding bar. */
public class MirrorActivity extends Activity implements LinkService.Listener, SurfaceHolder.Callback {

    private static final int REQ_FILES = 7;

    private FrameLayout root;
    private SurfaceView sv;
    private LinearLayout bar;
    private TextView handle, sizeBtn, audioBtn, minus, plus;
    private VideoPlayer player;
    private SharedPreferences prefs;
    private boolean trueSize;
    private float calib;
    private boolean warnedControl, warnedBig;
    private int fg;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable hideBar = () -> showBar(false);

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        L.load(this);
        prefs = getSharedPreferences("tws", MODE_PRIVATE);
        trueSize = prefs.getBoolean("trueSize", false);
        calib = prefs.getFloat("calib", 1f);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) showBar(true);
            return true;
        });

        sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        sv.setOnTouchListener(this::onTouch);
        root.addView(sv, new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));

        buildBar();
        setContentView(root);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) relayout();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        LinkService.addListener(this);
        hideSystemBars();
        onLinkChanged();
        showBar(true);
    }

    @Override
    protected void onPause() {
        super.onPause();
        LinkService.removeListener(this);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    public void onLinkChanged() {
        LinkService s = LinkService.get();
        if (s == null || s.role != LinkService.Role.JOIN) {
            finish();
            return;
        }
        if (s.phoneControl) warnedControl = false;
        relayout();
        updateBar();
    }

    // ------------------------------------------------------------------ bar

    private void buildBar() {
        boolean night = Ui.night(this);
        int bg = night ? 0xE6202124 : 0xF2FFFFFF;
        fg = night ? 0xFFFFFFFF : 0xFF202124;

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(bg);
        pill.setCornerRadius(Ui.dp(this, 28));
        bar.setBackground(pill);
        bar.setElevation(Ui.dp(this, 6));
        int p = Ui.dp(this, 4);
        bar.setPadding(p * 2, p, p * 2, p);

        bar.addView(barBtn("◁", "Back", v -> key(Proto.KEY_BACK)));
        bar.addView(barBtn("○", "Home", v -> key(Proto.KEY_HOME)));
        bar.addView(barBtn("▢", "Recents", v -> key(Proto.KEY_RECENTS)));
        bar.addView(barBtn("⌄", "Notifications", v -> key(Proto.KEY_NOTIFICATIONS)));
        bar.addView(divider());
        sizeBtn = barBtn("", "Size", v -> {
            trueSize = !trueSize;
            warnedBig = false;
            prefs.edit().putBoolean("trueSize", trueSize).apply();
            relayout();
            updateBar();
        });
        bar.addView(sizeBtn);
        minus = barBtn("−", "Smaller", v -> nudge(0.98f));
        plus = barBtn("+", "Bigger", v -> nudge(1.02f));
        bar.addView(minus);
        bar.addView(plus);
        audioBtn = barBtn("", "Sound", v -> {
            LinkService s = LinkService.get();
            if (s != null) s.setListen(!s.listen);
        });
        bar.addView(audioBtn);
        bar.addView(barBtn("📎", "Send files", v -> pickFiles()));
        bar.addView(divider());
        bar.addView(barBtn("✕", "Close", v -> finish()));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.dp(this, 14);
        root.addView(bar, lp);

        handle = new TextView(this);
        handle.setText("•••");
        handle.setTextSize(18);
        handle.setTextColor(fg);
        GradientDrawable hp = new GradientDrawable();
        hp.setColor(bg);
        hp.setCornerRadius(Ui.dp(this, 20));
        handle.setBackground(hp);
        handle.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 18), Ui.dp(this, 4));
        handle.setAlpha(0.7f);
        handle.setOnClickListener(v -> showBar(true));
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hl.bottomMargin = Ui.dp(this, 10);
        root.addView(handle, hl);
    }

    private TextView barBtn(String glyph, String desc, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextSize(20);
        t.setTextColor(fg);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(desc);
        int s = Ui.dp(this, 48);
        t.setMinWidth(s);
        t.setMinHeight(s);
        t.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        t.setOnClickListener(v -> {
            l.onClick(v);
            showBar(true);
        });
        return t;
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor((fg & 0x00FFFFFF) | 0x40000000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 1), Ui.dp(this, 28));
        lp.leftMargin = Ui.dp(this, 4);
        lp.rightMargin = Ui.dp(this, 4);
        d.setLayoutParams(lp);
        return d;
    }

    private void updateBar() {
        LinkService s = LinkService.get();
        sizeBtn.setText(trueSize ? L.t("true_size") : L.t("fit"));
        sizeBtn.setTextSize(15);
        minus.setVisibility(trueSize ? View.VISIBLE : View.GONE);
        plus.setVisibility(trueSize ? View.VISIBLE : View.GONE);
        boolean audio = s != null && s.phoneAudio;
        audioBtn.setVisibility(audio ? View.VISIBLE : View.GONE);
        audioBtn.setText(s != null && s.listen ? "🔊" : "🔇");
    }

    private void showBar(boolean show) {
        bar.setVisibility(show ? View.VISIBLE : View.GONE);
        handle.setVisibility(show ? View.GONE : View.VISIBLE);
        h.removeCallbacks(hideBar);
        if (show) h.postDelayed(hideBar, 4000);
    }

    private void nudge(float f) {
        calib = Math.max(0.5f, Math.min(2f, calib * f));
        prefs.edit().putFloat("calib", calib).apply();
        relayout();
    }

    private void key(int code) {
        LinkService s = LinkService.get();
        if (s != null) s.sendKey(code);
    }

    // ------------------------------------------------------------------ layout

    private void relayout() {
        LinkService s = LinkService.get();
        if (s == null || root == null) return;
        int W = root.getWidth(), H = root.getHeight();
        if (W == 0 || H == 0) return;
        float pw = s.phoneW, ph = s.phoneH;
        if (pw <= 0 || ph <= 0) {
            pw = s.videoW();
            ph = s.videoH();
        }
        if (pw <= 0 || ph <= 0) {
            pw = 9;
            ph = 19.5f;
        }
        float fit = Math.min(W / pw, H / ph);
        float scale = fit;
        if (trueSize && s.phonePpi > 0) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            float tabletPpi = (dm.xdpi + dm.ydpi) / 2f;
            float real = tabletPpi / s.phonePpi * calib;
            if (real > fit) {
                if (!warnedBig) {
                    warnedBig = true;
                    Toast.makeText(this, L.t("too_big"), Toast.LENGTH_SHORT).show();
                }
            } else {
                scale = real;
            }
        }
        int vw = Math.max(1, Math.round(pw * scale));
        int vh = Math.max(1, Math.round(ph * scale));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sv.getLayoutParams();
        if (lp.width != vw || lp.height != vh) {
            lp.width = vw;
            lp.height = vh;
            sv.setLayoutParams(lp);
        }
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    // ------------------------------------------------------------------ touch

    private boolean onTouch(View v, MotionEvent e) {
        LinkService s = LinkService.get();
        if (s == null) return true;
        if (!s.phoneControl) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                showBar(true);
                if (!warnedControl) {
                    warnedControl = true;
                    Toast.makeText(this, L.t("no_control"), Toast.LENGTH_SHORT).show();
                }
            }
            return true;
        }
        int n = Math.min(e.getPointerCount(), 10);
        int idx = e.getActionIndex();
        float w = Math.max(1, v.getWidth()), hh = Math.max(1, v.getHeight());
        Io.Buf b = new Io.Buf().b(e.getActionMasked()).b(e.getPointerId(idx)).b(n);
        for (int i = 0; i < n; i++) {
            b.b(e.getPointerId(i)).f(clamp(e.getX(i) / w)).f(clamp(e.getY(i) / hh));
        }
        s.sendAsync(Proto.TOUCH, b.bytes());
        return true;
    }

    private static float clamp(float f) {
        return f < 0 ? 0 : (f > 1 ? 1 : f);
    }

    // ------------------------------------------------------------------ video surface

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        LinkService s = LinkService.get();
        if (s == null) return;
        player = new VideoPlayer(holder.getSurface(), () -> {
            LinkService x = LinkService.get();
            if (x != null) x.sendAsync(Proto.REQ_KEYFRAME, Io.EMPTY);
        });
        s.attachSink(player);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        LinkService s = LinkService.get();
        if (player != null) {
            if (s != null) s.detachSink(player);
            player.release();
            player = null;
        }
    }

    // ------------------------------------------------------------------ files

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_FILES);
        } catch (ActivityNotFoundException ignored) {
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILES && res == RESULT_OK && data != null) {
            List<Uri> uris = MainActivity.urisFrom(data);
            LinkService s = LinkService.get();
            if (s != null && !uris.isEmpty()) s.sendFiles(uris, null);
        }
    }
}
