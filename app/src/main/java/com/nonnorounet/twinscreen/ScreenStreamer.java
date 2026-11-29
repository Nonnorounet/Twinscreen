package com.nonnorounet.twinscreen;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Phone side: screen capture -> H.264 encoder. Follows rotation without asking for consent again. */
final class ScreenStreamer {

    interface Out {
        void onConfig(int w, int h, byte[] csd);
        void onFrame(byte[] body);   // [key][data]
        void onScreenSize();
    }

    private static final String MIME = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final int[] MAX_DIMS = {1920, 1600, 1440, 1280, 1024, 800};

    private final Context ctx;
    private final MediaProjection mp;
    private final Out out;
    private final HandlerThread ht = new HandlerThread("tws-screen");
    private Handler h;
    private DisplayManager dm;
    private DisplayManager.DisplayListener dl;
    private VirtualDisplay vd;
    private volatile MediaCodec codec;
    private Surface input;
    private Thread drain;
    private volatile boolean draining;
    private volatile byte[] csd;

    volatile int encW, encH, realW, realH, dpi;
    volatile float ppi;

    ScreenStreamer(Context ctx, MediaProjection mp, Out out) {
        this.ctx = ctx;
        this.mp = mp;
        this.out = out;
    }

    void start() throws IOException {
        dm = ctx.getSystemService(DisplayManager.class);
        readReal();
        ht.start();
        h = new Handler(ht.getLooper());
        createEncoder();
        vd = mp.createVirtualDisplay("Twinscreen", encW, encH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, h);
        if (vd == null) throw new IOException("no virtual display");
        dl = new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { }
            @Override public void onDisplayRemoved(int id) { }
            @Override public void onDisplayChanged(int id) {
                if (id == Display.DEFAULT_DISPLAY) onRealChanged();
            }
        };
        dm.registerDisplayListener(dl, h);
    }

    private void readReal() {
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        realW = m.widthPixels;
        realH = m.heightPixels;
        dpi = m.densityDpi;
        ppi = (m.xdpi + m.ydpi) / 2f;
    }

    private void createEncoder() throws IOException {
        IOException last = null;
        for (int max : MAX_DIMS) {
            float s = Math.min(1f, (float) max / Math.max(realW, realH));
            int w = ((int) (realW * s)) & ~15;
            int hh = ((int) (realH * s)) & ~15;
            MediaCodec c = MediaCodec.createEncoderByType(MIME);
            try {
                MediaCodecInfo.VideoCapabilities vc = c.getCodecInfo().getCapabilitiesForType(MIME).getVideoCapabilities();
                if (vc != null && !vc.isSizeSupported(w, hh)) {
                    c.release();
                    continue;
                }
                MediaFormat f = MediaFormat.createVideoFormat(MIME, w, hh);
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate(w, hh));
                f.setInteger(MediaFormat.KEY_FRAME_RATE, 60);
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L);
                f.setInteger(MediaFormat.KEY_PRIORITY, 0);
                f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                input = c.createInputSurface();
                c.start();
                encW = w;
                encH = hh;
                csd = null;
                codec = c;
                startDrain(c);
                return;
            } catch (Exception e) {
                last = new IOException(e);
                try { c.release(); } catch (Exception ignored) { }
            }
        }
        throw last != null ? last : new IOException("no encoder size");
    }

    private static int bitrate(int w, int h) {
        long b = (long) (w * (long) h * 60 * 0.07);
        return (int) Math.max(2_000_000, Math.min(12_000_000, b));
    }

    private void startDrain(final MediaCodec c) {
        draining = true;
        drain = new Thread(() -> loop(c), "tws-encode");
        drain.start();
    }

    private void stopDrain() {
        draining = false;
        Thread t = drain;
        drain = null;
        if (t != null) {
            try { t.join(500); } catch (InterruptedException ignored) { }
        }
    }

    private void loop(MediaCodec c) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (draining) {
            int idx;
            try {
                idx = c.dequeueOutputBuffer(info, 100_000);
            } catch (Exception e) {
                break;
            }
            try {
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = c.getOutputFormat();
                    ByteBuffer c0 = f.getByteBuffer("csd-0");
                    ByteBuffer c1 = f.getByteBuffer("csd-1");
                    if (c0 != null) setConfig(concat(c0, c1));
                } else if (idx >= 0) {
                    ByteBuffer b = c.getOutputBuffer(idx);
                    if (b != null && info.size > 0) {
                        b.position(info.offset);
                        b.limit(info.offset + info.size);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            byte[] cfg = new byte[info.size];
                            b.get(cfg);
                            setConfig(cfg);
                        } else {
                            byte[] body = new byte[1 + info.size];
                            body[0] = (byte) ((info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 ? 1 : 0);
                            b.get(body, 1, info.size);
                            out.onFrame(body);
                        }
                    }
                    c.releaseOutputBuffer(idx, false);
                }
            } catch (Exception e) {
                if (!draining) break;
            }
        }
    }

    private void setConfig(byte[] c) {
        if (Arrays.equals(c, csd)) return;
        csd = c;
        out.onConfig(encW, encH, c);
    }

    private static byte[] concat(ByteBuffer a, ByteBuffer b) {
        int la = a.remaining(), lb = b == null ? 0 : b.remaining();
        byte[] r = new byte[la + lb];
        a.duplicate().get(r, 0, la);
        if (b != null) b.duplicate().get(r, la, lb);
        return r;
    }

    private void onRealChanged() {
        int ow = realW, oh = realH;
        readReal();
        if (ow == realW && oh == realH) return;
        out.onScreenSize();
        try {
            vd.setSurface(null);
            stopDrain();
            MediaCodec old = codec;
            codec = null;
            if (old != null) {
                try { old.stop(); } catch (Exception ignored) { }
                old.release();
            }
            if (input != null) input.release();
            createEncoder();
            vd.resize(encW, encH, dpi);
            vd.setSurface(input);
        } catch (Exception ignored) {
        }
    }

    /** Called when a tablet connects: send the decoder setup and a fresh key frame. */
    void resend() {
        byte[] c = csd;
        if (c != null) out.onConfig(encW, encH, c);
        requestKeyFrame();
    }

    void requestKeyFrame() {
        MediaCodec c = codec;
        if (c == null) return;
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        try { c.setParameters(b); } catch (Exception ignored) { }
    }

    void stop() {
        try { if (dm != null && dl != null) dm.unregisterDisplayListener(dl); } catch (Exception ignored) { }
        stopDrain();
        try { if (vd != null) vd.release(); } catch (Exception ignored) { }
        MediaCodec c = codec;
        codec = null;
        if (c != null) {
            try { c.stop(); } catch (Exception ignored) { }
            try { c.release(); } catch (Exception ignored) { }
        }
        if (input != null) input.release();
        ht.quitSafely();
    }
}
