package com.nonnorounet.twinscreen;

import android.view.MotionEvent;
import android.view.View;

/** Encodes a touch on the mirrored picture as 0..1 coordinates for the phone. */
final class Touch {
    private Touch() {}

    static byte[] encode(MotionEvent e, View v) {
        int n = Math.min(e.getPointerCount(), 10);
        int idx = e.getActionIndex();
        float w = Math.max(1, v.getWidth()), h = Math.max(1, v.getHeight());
        Io.Buf b = new Io.Buf().b(e.getActionMasked()).b(e.getPointerId(idx)).b(n);
        for (int i = 0; i < n; i++) {
            b.b(e.getPointerId(i)).f(clamp(e.getX(i) / w)).f(clamp(e.getY(i) / h));
        }
        return b.bytes();
    }

    private static float clamp(float f) {
        return f < 0 ? 0 : (f > 1 ? 1 : f);
    }
}
