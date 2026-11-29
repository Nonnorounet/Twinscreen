package com.nonnorounet.twinscreen;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * SPAKE2 over the RFC 3526 2048-bit safe-prime group (quadratic-residue subgroup).
 * Both sides prove they know the PIN without ever sending it, and a network
 * eavesdropper cannot test PIN guesses offline: each wrong guess costs one live attempt.
 */
final class Pake {

    static final class Keys {
        byte[] c2s, s2c, confirmServer, confirmClient;
    }

    private static final String PRIME_HEX =
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD"
          + "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED"
          + "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F"
          + "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B"
          + "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510"
          + "15728E5A8AACAA68FFFFFFFFFFFFFFFF";

    private static final BigInteger P = new BigInteger(PRIME_HEX, 16);
    private static final BigInteger Q = P.shiftRight(1); // (p-1)/2, prime
    private static final BigInteger G = BigInteger.valueOf(4); // generator of the order-q subgroup
    private static final BigInteger M = toGroup("Twinscreen/SPAKE2/M");
    private static final BigInteger N = toGroup("Twinscreen/SPAKE2/N");
    static final int LEN = 256;

    private final boolean client;
    private final byte[] wBytes;
    private final BigInteger w, secret;
    private final byte[] msg;

    Pake(String pin, boolean client) {
        this.client = client;
        wBytes = sha256(("Twinscreen/PIN/" + pin).getBytes(StandardCharsets.UTF_8));
        w = new BigInteger(1, wBytes).mod(Q);
        secret = new BigInteger(256, new SecureRandom()).add(BigInteger.ONE);
        BigInteger mask = (client ? M : N).modPow(w, P);
        msg = fixed(G.modPow(secret, P).multiply(mask).mod(P));
    }

    byte[] message() {
        return msg;
    }

    Keys finish(byte[] peer) throws GeneralSecurityException {
        if (peer == null || peer.length != LEN) throw new GeneralSecurityException("length");
        BigInteger v = new BigInteger(1, peer);
        if (v.compareTo(BigInteger.ONE) <= 0 || v.compareTo(P.subtract(BigInteger.ONE)) >= 0
                || !v.modPow(Q, P).equals(BigInteger.ONE)) {
            throw new GeneralSecurityException("not in group");
        }
        BigInteger unmask = (client ? N : M).modPow(w, P).modInverse(P);
        BigInteger k = v.multiply(unmask).mod(P).modPow(secret, P);
        if (k.equals(BigInteger.ONE)) throw new GeneralSecurityException("degenerate");

        byte[] a = client ? msg : peer;
        byte[] b = client ? peer : msg;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update("TWS1".getBytes(StandardCharsets.US_ASCII));
        md.update(a);
        md.update(b);
        md.update(fixed(k));
        md.update(wBytes);
        byte[] s = md.digest();

        Keys keys = new Keys();
        keys.c2s = hmac(s, "c2s");
        keys.s2c = hmac(s, "s2c");
        keys.confirmServer = hmac(s, "confirm-server");
        keys.confirmClient = hmac(s, "confirm-client");
        return keys;
    }

    private static byte[] hmac(byte[] key, String label) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(label.getBytes(StandardCharsets.US_ASCII));
    }

    private static BigInteger toGroup(String seed) {
        byte[] buf = new byte[288];
        for (int i = 0; i < 9; i++) {
            byte[] h = sha256((seed + "/" + i).getBytes(StandardCharsets.UTF_8));
            System.arraycopy(h, 0, buf, i * 32, 32);
        }
        BigInteger x = new BigInteger(1, buf).mod(P);
        return x.multiply(x).mod(P);
    }

    private static byte[] fixed(BigInteger v) {
        byte[] b = v.toByteArray();
        if (b.length == LEN) return b;
        byte[] r = new byte[LEN];
        if (b.length > LEN) System.arraycopy(b, b.length - LEN, r, 0, LEN);
        else System.arraycopy(b, 0, r, LEN - b.length, b.length);
        return r;
    }

    private static byte[] sha256(byte[] in) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(in);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
