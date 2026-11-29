package com.nonnorounet.twinscreen;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Length-prefixed AES-256-GCM frames with a per-direction key and counter nonce. */
final class SecureChannel {
    private static final int MAX = 32 << 20;

    private final DataInputStream in;
    private final DataOutputStream out;
    private final SecretKeySpec sendKey, recvKey;
    private final Cipher enc, dec;
    private final Object writeLock = new Object();
    private long sendCtr, recvCtr;

    SecureChannel(DataInputStream in, DataOutputStream out, byte[] sendKey, byte[] recvKey) throws GeneralSecurityException {
        this.in = in;
        this.out = out;
        this.sendKey = new SecretKeySpec(sendKey, "AES");
        this.recvKey = new SecretKeySpec(recvKey, "AES");
        enc = Cipher.getInstance("AES/GCM/NoPadding");
        dec = Cipher.getInstance("AES/GCM/NoPadding");
    }

    void send(byte type, byte[] body) throws IOException {
        synchronized (writeLock) {
            try {
                enc.init(Cipher.ENCRYPT_MODE, sendKey, new GCMParameterSpec(128, iv(sendCtr++)));
                byte[] plain = new byte[body.length + 1];
                plain[0] = type;
                System.arraycopy(body, 0, plain, 1, body.length);
                byte[] ct = enc.doFinal(plain);
                out.writeInt(ct.length);
                out.write(ct);
                out.flush();
            } catch (GeneralSecurityException e) {
                throw new IOException(e);
            }
        }
    }

    /** Returns the decrypted frame: [type][body]. */
    byte[] read() throws IOException {
        int n = in.readInt();
        if (n < 17 || n > MAX) throw new IOException("bad frame");
        byte[] ct = new byte[n];
        in.readFully(ct);
        try {
            dec.init(Cipher.DECRYPT_MODE, recvKey, new GCMParameterSpec(128, iv(recvCtr++)));
            return dec.doFinal(ct);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static byte[] iv(long c) {
        byte[] iv = new byte[12];
        Io.putLong(iv, 4, c);
        return iv;
    }
}
