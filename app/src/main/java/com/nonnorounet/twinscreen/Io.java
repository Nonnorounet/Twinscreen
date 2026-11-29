package com.nonnorounet.twinscreen;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

final class Io {
    private Io() {}

    static final byte[] EMPTY = new byte[0];

    static byte[] readBytes(DataInputStream in, int max) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max) throw new IOException("bad length");
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }

    static void writeBytes(DataOutputStream out, byte[] b) throws IOException {
        out.writeInt(b.length);
        out.write(b);
    }

    /** Reader over a received frame, skipping the type byte. */
    static DataInputStream in(byte[] frame) {
        return new DataInputStream(new ByteArrayInputStream(frame, 1, frame.length - 1));
    }

    static long getLong(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (b[off + i] & 0xFF);
        return v;
    }

    static void putLong(byte[] b, int off, long v) {
        for (int i = 7; i >= 0; i--) {
            b[off + i] = (byte) v;
            v >>>= 8;
        }
    }

    static void close(Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Exception ignored) {
        }
    }

    /** Small builder for frame bodies. */
    static final class Buf {
        private final ByteArrayOutputStream bo = new ByteArrayOutputStream(64);
        private final DataOutputStream d = new DataOutputStream(bo);

        Buf b(int v) { try { d.writeByte(v); } catch (IOException ignored) { } return this; }
        Buf i(int v) { try { d.writeInt(v); } catch (IOException ignored) { } return this; }
        Buf l(long v) { try { d.writeLong(v); } catch (IOException ignored) { } return this; }
        Buf f(float v) { try { d.writeFloat(v); } catch (IOException ignored) { } return this; }
        Buf s(String v) { try { d.writeUTF(v == null ? "" : v); } catch (IOException ignored) { } return this; }
        Buf raw(byte[] v) { try { d.write(v); } catch (IOException ignored) { } return this; }
        byte[] bytes() { return bo.toByteArray(); }
    }
}
