package com.nonnorounet.twinscreen;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Tablet side: the mirror as a floating window above other apps.
 * Drag the top bar to move, drag the corner to resize (keeps the phone's proportions),
 * minimise to a round icon; tap the icon to reopen, long-press it to close floating mode.
 */
final class FloatWindow implements LinkService.Listener, SurfaceHolder.Callback {

    private final LinkService svc;
    private final Context ctx;
    private final WindowManager wm;
    private final SharedPreferences prefs;
    private final int fg, bg, headerH, bubbleSize, slop;

    private LinearLayout panel;
    private WindowManager.LayoutParams plp;
    private FrameLayout videoBox;
    private SurfaceView sv;
    private VideoPlayer player;
    private ImageView bubble;
    private WindowManager.LayoutParams blp;
    private boolean panelShown, bubbleShown, warnedControl;
    private float lastAspect;

    FloatWindow(LinkService svc) {
        this.svc = svc;
        Context base = svc;
        if (Build.VERSION.SDK_INT >= 30) {
            Display d = svc.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            base = svc.createDisplayContext(d).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        }
        ctx = new ContextThemeWrapper(base, R.style.Tws);
        wm = ctx.getSystemService(WindowManager.class);
        prefs = svc.getSharedPreferences("tws", Context.MODE_PRIVATE);
        boolean night = Ui.night(ctx);
        bg = night ? 0xF2202124 : 0xF7FFFFFF;
        fg = night ? 0xFFFFFFFF : 0xFF202124;
        headerH = Ui.dp(ctx, 40);
        bubbleSize = Ui.dp(ctx, 56);
        slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
    }

    // ------------------------------------------------------------------ public

    void open() {
        LinkService.addListener(this);
        hideBubble();
        showPanel();
    }

    void minimise() {
        hidePanel();
        showBubble();
    }

    void close() {
        LinkService.removeListener(this);
        hidePanel();
        hideBubble();
    }

    boolean isOpen() {
        return panelShown || bubbleShown;
    }

    @Override
    public void onLinkChanged() {
        if (svc.role != LinkService.Role.JOIN) {
            svc.closeFloat();
            return;
        }
        if (svc.phoneControl) warnedControl = false;
        if (panelShown && Math.abs(aspect() - lastAspect) > 0.001f) {
            resizeTo(plp.width);
        }
    }

    // ------------------------------------------------------------------ panel

    private void buildPanel() {
        panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg);
        shape.setCornerRadius(Ui.dp(ctx, 14));
        panel.setBackground(shape);
        panel.setClipToOutline(true);
        panel.setElevation(Ui.dp(ctx, 10));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 4), 0);
        TextView title = new TextView(ctx);
        title.setText("⠿  Twinscreen");
        title.setTextColor(fg);
        title.setTextSize(13);
        title.setSingleLine(true);
        header.addView(title, new LinearLayout.LayoutParams(0, headerH, 1));
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(btn("◁", v -> svc.sendKey(Proto.KEY_BACK)));
        header.addView(btn("○", v -> svc.sendKey(Proto.KEY_HOME)));
        header.addView(btn("▢", v -> svc.sendKey(Proto.KEY_RECENTS)));
        header.addView(btn("⤢", v -> fullScreen()));
        header.addView(btn("—", v -> minimise()));
        header.addView(btn("✕", v -> svc.closeFloat()));
        header.setOnTouchListener(new Mover(true));
        panel.addView(header, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, headerH));

        videoBox = new FrameLayout(ctx);
        videoBox.setBackgroundColor(Color.BLACK);
        sv = new SurfaceView(ctx);
        sv.getHolder().addCallback(this);
        sv.setOnTouchListener((v, e) -> {
            if (!svc.phoneControl) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && !warnedControl) {
                    warnedControl = true;
                    Toast.makeText(svc, L.t("no_control"), Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            svc.sendAsync(Proto.TOUCH, Touch.encode(e, v));
            return true;
        });
        videoBox.addView(sv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView grip = new TextView(ctx);
        grip.setText("◢");
        grip.setTextSize(22);
        grip.setTextColor(0xCCFFFFFF);
        grip.setShadowLayer(4, 0, 0, Color.BLACK);
        grip.setGravity(Gravity.BOTTOM | Gravity.END);
        int gs = Ui.dp(ctx, 44);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(gs, gs, Gravity.BOTTOM | Gravity.END);
        grip.setPadding(0, 0, Ui.dp(ctx, 4), 0);
        grip.setOnTouchListener(new Resizer());
        videoBox.addView(grip, glp);

        panel.addView(videoBox, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        Rect s = screen();
        int w = prefs.getInt("floatW", Math.min(s.width(), s.height()) / 3);
        plp = overlayParams(w, panelHeight(w));
        plp.x = prefs.getInt("floatX", s.width() - w - Ui.dp(ctx, 24));
        plp.y = prefs.getInt("floatY", Ui.dp(ctx, 48));
        clamp(plp);
    }

    private TextView btn(String glyph, View.OnClickListener l) {
        TextView t = new TextView(ctx);
        t.setText(glyph);
        t.setTextSize(16);
        t.setTextColor(fg);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(l);
        t.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(ctx, 38), headerH));
        return t;
    }

    private void showPanel() {
        if (panel == null) buildPanel();
        if (panelShown) return;
        resizeParams(plp.width);
        try {
            wm.addView(panel, plp);
            panelShown = true;
        } catch (Exception e) {
            Toast.makeText(svc, L.t("float_perm"), Toast.LENGTH_LONG).show();
        }
    }

    private void hidePanel() {
        if (!panelShown) return;
        try { wm.removeView(panel); } catch (Exception ignored) { }
        panelShown = false;
    }

    private void fullScreen() {
        svc.closeFloat();
        try {
            svc.startActivity(new Intent(svc, MirrorActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ sizing

    private float aspect() {
        float pw = svc.phoneW, ph = svc.phoneH;
        if (pw <= 0 || ph <= 0) { pw = svc.videoW(); ph = svc.videoH(); }
        if (pw <= 0 || ph <= 0) { pw = 9; ph = 19.5f; }
        return ph / pw;
    }

    private int panelHeight(int w) {
        return headerH + Math.round(w * aspect());
    }

    private void resizeParams(int w) {
        Rect s = screen();
        int minW = Ui.dp(ctx, 140);
        float a = aspect();
        int maxW = Math.min(s.width(), Math.round((s.height() - headerH) / a));
        w = Math.max(minW, Math.min(w, maxW));
        plp.width = w;
        plp.height = panelHeight(w);
        lastAspect = a;
        clamp(plp);
    }

    private void resizeTo(int w) {
        resizeParams(w);
        if (panelShown) {
            try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { }
        }
        prefs.edit().putInt("floatW", plp.width).apply();
    }

    private Rect screen() {
        if (Build.VERSION.SDK_INT >= 30) return wm.getCurrentWindowMetrics().getBounds();
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return new Rect(0, 0, m.widthPixels, m.heightPixels);
    }

    private void clamp(WindowManager.LayoutParams p) {
        Rect s = screen();
        p.x = Math.max(0, Math.min(p.x, s.width() - p.width));
        p.y = Math.max(0, Math.min(p.y, s.height() - Math.min(p.height, s.height())));
    }

    private static WindowManager.LayoutParams overlayParams(int w, int h) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    /** Drags the panel (header) or the bubble. */
    private final class Mover implements View.OnTouchListener {
        private final boolean forPanel;
        private float dx, dy;
        private int sx, sy;
        private long downAt;
        private boolean moved;

        Mover(boolean forPanel) {
            this.forPanel = forPanel;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            WindowManager.LayoutParams p = forPanel ? plp : blp;
            View target = forPanel ? panel : bubble;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dx = e.getRawX();
                    dy = e.getRawY();
                    sx = p.x;
                    sy = p.y;
                    downAt = SystemClock.uptimeMillis();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float mx = e.getRawX() - dx, my = e.getRawY() - dy;
                    if (!moved && Math.hypot(mx, my) < slop) return true;
                    moved = true;
                    p.x = sx + Math.round(mx);
                    p.y = sy + Math.round(my);
                    clamp(p);
                    try { wm.updateViewLayout(target, p); } catch (Exception ignored) { }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (forPanel) {
                        prefs.edit().putInt("floatX", p.x).putInt("floatY", p.y).apply();
                    } else if (!moved) {
                        if (SystemClock.uptimeMillis() - downAt > 600) svc.closeFloat();
                        else open();
                    } else {
                        prefs.edit().putInt("bubbleX", p.x).putInt("bubbleY", p.y).apply();
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    /** Corner grip: resizes, keeping the phone's proportions. */
    private final class Resizer implements View.OnTouchListener {
        private float dx, dy;
        private int sw;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dx = e.getRawX();
                    dy = e.getRawY();
                    sw = plp.width;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float byX = e.getRawX() - dx;
                    float byY = (e.getRawY() - dy) / aspect();
                    float d = Math.abs(byX) > Math.abs(byY) ? byX : byY;
                    resizeParams(sw + Math.round(d));
                    try { wm.updateViewLayout(panel, plp); } catch (Exception ignored) { }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    prefs.edit().putInt("floatW", plp.width).putInt("floatX", plp.x).putInt("floatY", plp.y).apply();
                    return true;
                default:
                    return true;
            }
        }
    }

    // ------------------------------------------------------------------ bubble

    private void showBubble() {
        if (bubbleShown) return;
        if (bubble == null) {
            bubble = new ImageView(ctx);
            bubble.setImageDrawable(ctx.getDrawable(R.mipmap.ic_launcher));
            bubble.setElevation(Ui.dp(ctx, 8));
            bubble.setContentDescription("Twinscreen");
            bubble.setOnTouchListener(new Mover(false));
            Rect s = screen();
            blp = overlayParams(bubbleSize, bubbleSize);
            blp.x = prefs.getInt("bubbleX", s.width() - bubbleSize - Ui.dp(ctx, 16));
            blp.y = prefs.getInt("bubbleY", s.height() / 3);
        }
        clamp(blp);
        try {
            wm.addView(bubble, blp);
            bubbleShown = true;
        } catch (Exception ignored) {
        }
    }

    private void hideBubble() {
        if (!bubbleShown) return;
        try { wm.removeView(bubble); } catch (Exception ignored) { }
        bubbleShown = false;
    }

    // ------------------------------------------------------------------ video

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        player = new VideoPlayer(holder.getSurface(), () -> svc.sendAsync(Proto.REQ_KEYFRAME, Io.EMPTY));
        svc.attachSink(player);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (player != null) {
            svc.detachSink(player);
            player.release();
            player = null;
        }
    }
}
