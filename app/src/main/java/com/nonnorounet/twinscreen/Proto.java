package com.nonnorounet.twinscreen;

/** Wire constants. Every frame after the handshake is AES-GCM encrypted: [type][body]. */
final class Proto {
    private Proto() {}

    static final int PORT = 47820;
    static final int MAGIC = 0x54575331; // "TWS1"
    static final String NSD_TYPE = "_twinscreen._tcp";

    // phone -> tablet
    static final byte HELLO = 1;        // int realW, int realH, float ppi, UTF name
    static final byte VIDEO_CONFIG = 2; // int w, int h, csd bytes
    static final byte VIDEO_FRAME = 3;  // byte key, data
    static final byte AUDIO_CONFIG = 4; // int rate, byte channels
    static final byte AUDIO_DATA = 5;   // pcm16
    static final byte CAPS = 15;        // byte control, byte audio

    // tablet -> phone
    static final byte TOUCH = 6;        // byte action, byte changedId, byte n, n x (byte id, float x, float y)
    static final byte KEY = 7;          // byte code (1 back, 2 home, 3 recents, 4 notifications)
    static final byte REQ_KEYFRAME = 8;
    static final byte AUDIO_ENABLE = 16; // byte on

    // both ways
    static final byte FILE_START = 9;   // long id, long size, UTF name, UTF mime
    static final byte FILE_CHUNK = 10;  // long id, data
    static final byte FILE_END = 11;    // long id
    static final byte FILE_CANCEL = 12; // long id
    static final byte BYE = 13;
    static final byte PING = 14;

    static final int KEY_BACK = 1, KEY_HOME = 2, KEY_RECENTS = 3, KEY_NOTIFICATIONS = 4;
}
