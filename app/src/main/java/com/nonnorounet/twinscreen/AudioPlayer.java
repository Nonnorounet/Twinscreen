package com.nonnorounet.twinscreen;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/** Tablet side: plays the phone's sound with a small, bounded buffer (late audio is dropped, never queued). */
final class AudioPlayer {
    private final AudioTrack track;

    AudioPlayer(int rate, int channels) {
        int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min, rate * channels * 2 / 8); // ~125 ms
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(mask)
                        .build())
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
        track.play();
    }

    void write(byte[] b, int off, int len) {
        try {
            track.write(b, off, len, AudioTrack.WRITE_NON_BLOCKING);
        } catch (Exception ignored) {
        }
    }

    void release() {
        try { track.stop(); } catch (Exception ignored) { }
        try { track.release(); } catch (Exception ignored) { }
    }
}
