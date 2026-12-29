package com.sersamokin.keyborol;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;

/** PIN-derived AES-GCM encrypted JSON vault. Only ciphertext touches disk. */
public final class Vault {
    private static final String FILE = "vault.enc";
    private static final int SALT = 16;
    private static final int IV = 12;
    private static final int ITERATIONS = 50000;
    private static final int KEY_BITS = 256;

    /** Содержимое хранилища: записи паролей + общий ключ BLE (hex, может быть null). */
    public static final class Data {
        public final List<Entry> entries = new ArrayList<>();
        public String keyHex;
        public long insertedCount;
    }

    private Vault() {
    }

    public static boolean exists(Context context) {
        return new File(context.getFilesDir(), FILE).exists();
    }

    public static Data load(Context context, String pin) throws Exception {
        byte[] all = readAll(new File(context.getFilesDir(), FILE));
        if (all.length <= SALT + IV + 16) {
            throw new IllegalArgumentException("vault too short");
        }
        byte[] salt = new byte[SALT];
        byte[] iv = new byte[IV];
        byte[] ct = new byte[all.length - SALT - IV];
        System.arraycopy(all, 0, salt, 0, SALT);
        System.arraycopy(all, SALT, iv, 0, IV);
        System.arraycopy(all, SALT + IV, ct, 0, ct.length);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(pin, salt), new GCMParameterSpec(128, iv));
        byte[] plain = cipher.doFinal(ct);
        String text = new String(plain, StandardCharsets.UTF_8).trim();

        Data data = new Data();
        JSONArray array = null;
        if (text.startsWith("[")) {
            // старый формат: просто массив записей
            array = new JSONArray(text);
        } else {
            JSONObject root = new JSONObject(text);
            array = root.optJSONArray("entries");
            data.keyHex = root.optString("key", null);
            if (data.keyHex != null && data.keyHex.isEmpty()) {
                data.keyHex = null;
            }
            data.insertedCount = root.optLong("inserted", 0);
        }
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                Entry e = new Entry();
                e.title = o.optString("title", "");
                e.username = o.optString("username", "");
                e.password = o.optString("password", "");
                e.used = o.optBoolean("used", false);
                e.lastUsed = o.optBoolean("last", false);
                e.useCount = o.optInt("useCount", 0);
                if (!e.password.isEmpty()) {
                    data.entries.add(e);
                }
            }
        }
        return data;
    }

    public static void save(Context context, String pin, Data data) throws Exception {
        JSONArray array = new JSONArray();
        for (Entry e : data.entries) {
            JSONObject o = new JSONObject();
            o.put("title", e.title == null ? "" : e.title);
            o.put("username", e.username == null ? "" : e.username);
            o.put("password", e.password == null ? "" : e.password);
            o.put("used", e.used);
            o.put("last", e.lastUsed);
            o.put("useCount", e.useCount);
            array.put(o);
        }
        JSONObject root = new JSONObject();
        root.put("entries", array);
        root.put("inserted", data.insertedCount);
        if (data.keyHex != null) {
            root.put("key", data.keyHex);
        }
        byte[] plain = root.toString().getBytes(StandardCharsets.UTF_8);

        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[SALT];
        byte[] iv = new byte[IV];
        random.nextBytes(salt);
        random.nextBytes(iv);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(pin, salt), new GCMParameterSpec(128, iv));
        byte[] ct = cipher.doFinal(plain);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(salt);
        out.write(iv);
        out.write(ct);
        FileOutputStream fos = new FileOutputStream(new File(context.getFilesDir(), FILE));
        try {
            fos.write(out.toByteArray());
            fos.flush();
        } finally {
            fos.close();
        }
    }

    private static javax.crypto.SecretKey key(String pin, byte[] salt) throws Exception {
        KeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS);
        byte[] raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                .generateSecret(spec)
                .getEncoded();
        return new javax.crypto.spec.SecretKeySpec(raw, "AES");
    }

    private static byte[] readAll(File file) throws Exception {
        InputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
