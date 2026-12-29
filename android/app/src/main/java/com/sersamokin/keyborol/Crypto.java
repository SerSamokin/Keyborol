package com.sersamokin.keyborol;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Криптография протокола Keyborol 2: HMAC-SHA256 и AES-256-GCM. */
public final class Crypto {
    private static final SecureRandom RNG = new SecureRandom();

    private Crypto() {
    }

    public static byte[] random(int n) {
        byte[] b = new byte[n];
        RNG.nextBytes(b);
        return b;
    }

    /** HMAC-SHA256(key, text) — на выходе 32 байта. */
    public static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hmacHex(byte[] key, String text) {
        return hex(hmac(key, text));
    }

    /** AES-256-GCM: возвращает ciphertext || tag (16 байт). */
    public static byte[] gcmEncrypt(byte[] key, byte[] nonce, byte[] plain, byte[] aad) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            if (aad != null && aad.length > 0) {
                c.updateAAD(aad);
            }
            return c.doFinal(plain);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** AES-256-GCM: вход ciphertext || tag, ошибка тега = исключение. */
    public static byte[] gcmDecrypt(byte[] key, byte[] nonce, byte[] ct, byte[] aad) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce));
        if (aad != null && aad.length > 0) {
            c.updateAAD(aad);
        }
        return c.doFinal(ct);
    }

    public static String hex(byte[] b) {
        if (b == null) {
            return "";
        }
        char[] digits = "0123456789abcdef".toCharArray();
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            int v = x & 0xFF;
            sb.append(digits[v >> 4]).append(digits[v & 0x0F]);
        }
        return sb.toString();
    }

    public static byte[] unhex(String s) {
        if (s == null) {
            return null;
        }
        int n = s.length();
        if ((n & 1) != 0) {
            return null;
        }
        byte[] out = new byte[n / 2];
        for (int i = 0; i < n; i += 2) {
            int hi = Character.digit(s.charAt(i), 16);
            int lo = Character.digit(s.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static boolean equalHex(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        byte[] x = a.getBytes(StandardCharsets.UTF_8);
        byte[] y = b.getBytes(StandardCharsets.UTF_8);
        if (x.length != y.length) {
            return false;
        }
        int d = 0;
        for (int i = 0; i < x.length; i++) {
            d |= x[i] ^ y[i];
        }
        return d == 0;
    }

    /** Сессионный ключ: HMAC(K, "session|Nt|Ne"). */
    public static byte[] sessionKey(byte[] k, String ntHex, String neHex) {
        return hmac(k, "session|" + ntHex + "|" + neHex);
    }

    public static String serverProof(byte[] k, String ntHex, String neHex) {
        return hmacHex(k, "server|" + ntHex + "|" + neHex);
    }

    public static String clientProof(byte[] k, String ntHex, String neHex) {
        return hmacHex(k, "client|" + ntHex + "|" + neHex);
    }

    public static String ackProof(byte[] sk, long seq) {
        return hmacHex(sk, "ack|" + seq);
    }
}
