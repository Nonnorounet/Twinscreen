package com.nonnorounet.twinscreen;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.SparseArray;
import android.util.SparseBooleanArray;
import android.util.SparseLongArray;
import android.view.Display;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;

import java.util.ArrayList;

/**
 * Phone side: replays the tablet's touches. One finger is streamed live (drag, scroll, long press);
 * two-finger gestures (pinch, rotate) are replayed when the fingers lift.
 */
public class TouchInjectService extends AccessibilityService {

    private static volatile TouchInjectService instance;

    static TouchInjectService get() { return instance; }

    static boolean isOn() { return instance != null; }

    private static final long START_DELAY = 40;

    private final Handler h = new Handler(Looper.getMainLooper());
    private int gen;

    // single-finger live stroke
    private GestureDescription.StrokeDescription stroke;
    private boolean waiting, inFlight, ending, finalSent;
    private float lx, ly;
    private long lastT, downT;
    private int primary;
    private final ArrayList<float[]> pending = new ArrayList<>();
    private final Runnable startSingle = this::beginSingle;

    // multi-finger buffered gesture
    private boolean multi;
    private long base;
    private final SparseArray<Path> paths = new SparseArray<>();
    private final SparseLongArray startT = new SparseLongArray();
    private final SparseLongArray endT = new SparseLongArray();
    private final SparseBooleanArray ended = new SparseBooleanArray();

    @Override
    protected void onServiceConnected() {
        instance = this;
        LinkService s = LinkService.get();
        if (s != null) s.sendCapsAsync();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        LinkService s = LinkService.get();
        if (s != null) s.sendCapsAsync();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    void onRemoteKey(int code) {
        int a;
        switch (code) {
            case Proto.KEY_BACK: a = GLOBAL_ACTION_BACK; break;
            case Proto.KEY_HOME: a = GLOBAL_ACTION_HOME; break;
            case Proto.KEY_RECENTS: a = GLOBAL_ACTION_RECENTS; break;
            case Proto.KEY_NOTIFICATIONS: a = GLOBAL_ACTION_NOTIFICATIONS; break;
            default: return;
        }
        performGlobalAction(a);
    }

    /** Coordinates are 0..1 relative to the phone screen. Runs on the main thread. */
    void onRemoteTouch(int action, int changedId, int[] ids, float[] nx, float[] ny) {
        DisplayMetrics m = new DisplayMetrics();
        Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        d.getRealMetrics(m);
        int n = ids.length;
        float[] xs = new float[n], ys = new float[n];
        for (int i = 0; i < n; i++) {
            xs[i] = clamp(nx[i]) * (m.widthPixels - 1);
            ys[i] = clamp(ny[i]) * (m.heightPixels - 1);
        }
        long now = SystemClock.uptimeMillis();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                reset();
                gen++;
                primary = changedId;
                int k = idx(ids, changedId);
                if (k < 0) return;
                lx = xs[k];
                ly = ys[k];
                downT = now;
                waiting = true;
                h.postDelayed(startSingle, START_DELAY);
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                if (waiting) {
                    waiting = false;
                    h.removeCallbacks(startSingle);
                    beginMulti(ids, xs, ys, now);
                } else if (multi) {
                    int k = idx(ids, changedId);
                    if (k >= 0) addPointer(changedId, xs[k], ys[k], now);
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (multi) {
                    for (int i = 0; i < n; i++) movePointer(ids[i], xs[i], ys[i], now);
                } else if (waiting || stroke != null) {
                    int k = idx(ids, primary);
                    if (k >= 0) pending.add(new float[]{xs[k], ys[k]});
                    if (!waiting) flush();
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                if (multi) {
                    int k = idx(ids, changedId);
                    if (k >= 0) movePointer(changedId, xs[k], ys[k], now);
                    ended.put(changedId, true);
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (multi) {
                    int k = idx(ids, changedId);
                    if (k >= 0) movePointer(changedId, xs[k], ys[k], now);
                    dispatchMulti();
                } else {
                    if (waiting) {
                        h.removeCallbacks(startSingle);
                        beginSingle();
                    }
                    if (stroke != null) {
                        int k = idx(ids, changedId);
                        if (k >= 0) pending.add(new float[]{xs[k], ys[k]});
                        ending = true;
                        flush();
                    }
                }
                break;
            }
            default:
                break;
        }
    }

    // ---- single finger ----

    private void beginSingle() {
        waiting = false;
        if (multi) return;
        Path p = new Path();
        p.moveTo(lx, ly);
        try {
            stroke = new GestureDescription.StrokeDescription(p, 0, 1, true);
        } catch (Exception e) {
            stroke = null;
            return;
        }
        lastT = SystemClock.uptimeMillis();
        dispatch(stroke);
    }

    private void flush() {
        if (stroke == null || inFlight) return;
        if (pending.isEmpty() && !ending) return;
        Path p = new Path();
        p.moveTo(lx, ly);
        for (float[] pt : pending) {
            p.lineTo(pt[0], pt[1]);
            lx = pt[0];
            ly = pt[1];
        }
        pending.clear();
        long now = SystemClock.uptimeMillis();
        long dur = Math.max(1, Math.min(now - lastT, 250));
        lastT = now;
        boolean cont = !ending;
        try {
            stroke = stroke.continueStroke(p, 0, dur, cont);
        } catch (Exception e) {
            stroke = null;
            return;
        }
        if (!cont) finalSent = true;
        dispatch(stroke);
    }

    private void dispatch(GestureDescription.StrokeDescription s) {
        final int g = gen;
        inFlight = true;
        boolean ok;
        try {
            GestureDescription gd = new GestureDescription.Builder().addStroke(s).build();
            ok = dispatchGesture(gd, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    if (g != gen) return;
                    inFlight = false;
                    if (finalSent) {
                        stroke = null;
                        finalSent = false;
                        ending = false;
                    } else {
                        flush();
                    }
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    if (g != gen) return;
                    inFlight = false;
                    stroke = null;
                    finalSent = false;
                    ending = false;
                    pending.clear();
                }
            }, h);
        } catch (Exception e) {
            ok = false;
        }
        if (!ok) {
            inFlight = false;
            stroke = null;
        }
    }

    // ---- several fingers ----

    private void beginMulti(int[] ids, float[] xs, float[] ys, long now) {
        multi = true;
        base = downT;
        Path p0 = new Path();
        p0.moveTo(lx, ly);
        paths.put(primary, p0);
        startT.put(primary, 0);
        endT.put(primary, now - base);
        for (float[] pt : pending) p0.lineTo(pt[0], pt[1]);
        pending.clear();
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == primary) {
                p0.lineTo(xs[i], ys[i]);
            } else {
                addPointer(ids[i], xs[i], ys[i], now);
            }
        }
    }

    private void addPointer(int id, float x, float y, long now) {
        if (paths.get(id) != null) return;
        Path p = new Path();
        p.moveTo(x, y);
        paths.put(id, p);
        startT.put(id, now - base);
        endT.put(id, now - base);
    }

    private void movePointer(int id, float x, float y, long now) {
        Path p = paths.get(id);
        if (p == null || ended.get(id)) return;
        p.lineTo(x, y);
        endT.put(id, now - base);
    }

    private void dispatchMulti() {
        try {
            GestureDescription.Builder b = new GestureDescription.Builder();
            long maxDur = GestureDescription.getMaxGestureDuration();
            int max = GestureDescription.getMaxStrokeCount();
            int count = 0;
            for (int i = 0; i < paths.size() && count < max; i++) {
                int id = paths.keyAt(i);
                long st = Math.min(startT.get(id), maxDur - 2);
                long du = Math.max(1, Math.min(endT.get(id) - startT.get(id), maxDur - st - 1));
                b.addStroke(new GestureDescription.StrokeDescription(paths.valueAt(i), st, du));
                count++;
            }
            if (count > 0) dispatchGesture(b.build(), null, null);
        } catch (Exception ignored) {
        }
        reset();
    }

    private void reset() {
        h.removeCallbacks(startSingle);
        waiting = false;
        multi = false;
        paths.clear();
        startT.clear();
        endT.clear();
        ended.clear();
        pending.clear();
        stroke = null;
        inFlight = false;
        ending = false;
        finalSent = false;
    }

    private static int idx(int[] ids, int id) {
        for (int i = 0; i < ids.length; i++) if (ids[i] == id) return i;
        return -1;
    }

    private static float clamp(float v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
}
