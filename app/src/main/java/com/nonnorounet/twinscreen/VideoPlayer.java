package com.nonnorounet.twinscreen;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** Tablet side: H.264 decoder rendering straight to the mirror surface. */
final class VideoPlayer implements LinkService.VideoSink {
    private static final String MIME = MediaFormat.MIMETYPE_VIDEO_AVC;

    private final Surface surface;
    private final Runnable keyRequest;
    private MediaCodec codec;
    private Thread outThread;
    private boolean waitingKey = true;
    private boolean alive = true;

    VideoPlayer(Surface surface, Runnable keyRequest) {
        this.surface = surface;
        this.keyRequest = keyRequest;
    }

    @Override
    public synchronized void onVideoConfig(int w, int h, byte[] csd) {
        releaseCodec();
        if (!alive) return;
        try {
            MediaFormat f = MediaFormat.createVideoFormat(MIME, w, h);
            byte[][] ps = splitSpsPps(csd);
            f.setByteBuffer("csd-0", ByteBuffer.wrap(ps[0]));
            if (ps[1] != null) f.setByteBuffer("csd-1", ByteBuffer.wrap(ps[1]));
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
            MediaCodec c = MediaCodec.createDecoderByType(MIME);
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    MediaCodecInfo.CodecCapabilities caps = c.getCodecInfo().getCapabilitiesForType(MIME);
                    if (caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
                        f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                    }
                } catch (Exception ignored) { }
            }
            c.configure(f, surface, null, 0);
            c.setVideoScalingMode(MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT);
            c.start();
            codec = c;
            waitingKey = true;
            final MediaCodec cc = c;
            outThread = new Thread(() -> drain(cc), "tws-decode");
            outThread.start();
        } catch (Exception e) {
            codec = null;
        }
    }

    @Override
    public synchronized void onVideoFrame(byte[] buf, int off, int len, boolean key) {
        MediaCodec c = codec;
        if (c == null) return;
        if (waitingKey) {
            if (!key) return;
            waitingKey = false;
        }
        try {
            int i = c.dequeueInputBuffer(30_000);
            if (i < 0) {
                waitingKey = true;
                keyRequest.run();
                return;
            }
            ByteBuffer in = c.getInputBuffer(i);
            if (in == null || in.capacity() < len) {
                c.queueInputBuffer(i, 0, 0, 0, 0);
                waitingKey = true;
                keyRequest.run();
                return;
            }
            in.clear();
            in.put(buf, off, len);
            c.queueInputBuffer(i, 0, len, System.nanoTime() / 1000, key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
        } catch (Exception e) {
            waitingKey = true;
        }
    }

    private void drain(MediaCodec c) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            synchronized (this) {
                if (codec != c) return;
            }
            try {
                int idx = c.dequeueOutputBuffer(info, 20_000);
                if (idx >= 0) c.releaseOutputBuffer(idx, true);
            } catch (Exception e) {
                return;
            }
        }
    }

    private void releaseCodec() {
        MediaCodec c = codec;
        codec = null;
        if (c != null) {
            try { c.stop(); } catch (Exception ignored) { }
            try { c.release(); } catch (Exception ignored) { }
        }
        outThread = null;
    }

    synchronized void release() {
        alive = false;
        releaseCodec();
    }

    /** Splits the encoder's combined config into SPS (csd-0) and PPS (csd-1). */
    static byte[][] splitSpsPps(byte[] d) {
        int[] starts = new int[16];
        int[] codeLen = new int[16];
        int n = 0;
        for (int i = 0; i + 3 <= d.length && n < 16; i++) {
            if (d[i] == 0 && d[i + 1] == 0) {
                if (d[i + 2] == 1) {
                    starts[n] = i; codeLen[n] = 3; n++; i += 2;
                } else if (i + 4 <= d.length && d[i + 2] == 0 && d[i + 3] == 1) {
                    starts[n] = i; codeLen[n] = 4; n++; i += 3;
                }
            }
        }
        byte[] sps = null, pps = null;
        for (int k = 0; k < n; k++) {
            int s = starts[k];
            int e = k + 1 < n ? starts[k + 1] : d.length;
            int hdr = s + codeLen[k];
            if (hdr >= e) continue;
            int type = d[hdr] & 0x1F;
            if (type == 7 && sps == null) sps = Arrays.copyOfRange(d, s, e);
            else if (type == 8 && pps == null) pps = Arrays.copyOfRange(d, s, e);
        }
        if (sps == null) return new byte[][]{d, null};
        return new byte[][]{sps, pps};
    }
}
