package com.nonnorounet.twinscreen;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;

import java.util.Arrays;

/** Phone side: captures what apps are playing (media, games) as 48 kHz stereo PCM. */
final class AudioStreamer {

    interface Out {
        void onAudio(byte[] pcm);
    }

    static final int RATE = 48000;
    static final int CHANNELS = 2;

    private final MediaProjection mp;
    private final Out out;
    private AudioRecord rec;
    private volatile boolean running;
    private Thread t;

    AudioStreamer(MediaProjection mp, Out out) {
        this.mp = mp;
        this.out = out;
    }

    @SuppressLint("MissingPermission")
    boolean start() {
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(mp)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build();
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(min * 2, 19200))
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build();
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                rec = null;
                return false;
            }
            rec.startRecording();
        } catch (Exception e) {
            if (rec != null) {
                try { rec.release(); } catch (Exception ignored) { }
                rec = null;
            }
            return false;
        }
        running = true;
        t = new Thread(this::loop, "tws-audio");
        t.start();
        return true;
    }

    private void loop() {
        byte[] buf = new byte[3840]; // 20 ms
        while (running) {
            int n;
            try {
                n = rec.read(buf, 0, buf.length);
            } catch (Exception e) {
                break;
            }
            if (n > 0) out.onAudio(Arrays.copyOf(buf, n));
            else if (n < 0) break;
        }
    }

    void stop() {
        running = false;
        AudioRecord r = rec;
        if (r != null) {
            try { r.stop(); } catch (Exception ignored) { }
        }
        if (t != null) {
            try { t.join(300); } catch (InterruptedException ignored) { }
        }
        if (r != null) {
            try { r.release(); } catch (Exception ignored) { }
        }
        rec = null;
    }
}
