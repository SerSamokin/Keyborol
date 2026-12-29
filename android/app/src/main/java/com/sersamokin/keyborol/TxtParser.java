package com.sersamokin.keyborol;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Текстовый файл с длинными паролями: одна строка — один пароль (или «название: пароль»). */
public final class TxtParser {
    private TxtParser() {
    }

    public static List<Entry> parse(InputStream in, String fileName) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
        }
        byte[] bytes = out.toByteArray();
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.indexOf('\uFFFD') >= 0) {
            text = new String(bytes, Charset.forName("windows-1251"));
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        String baseName = fileName == null ? "" : fileName;
        int dot = baseName.lastIndexOf('.');
        if (dot > 0) {
            baseName = baseName.substring(0, dot);
        }

        List<Entry> result = new ArrayList<>();
        String[] lines = text.split("\r\n|\n|\r");
        int num = 0;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            String title = "";
            String pwd = line;
            int cut = -1;
            int limit = Math.min(line.length(), 32);
            for (int i = 0; i < limit; i++) {
                char c = line.charAt(i);
                if (c == ':' || c == '=' || c == '\t') {
                    cut = i;
                    break;
                }
            }
            if (cut > 0) {
                String head = line.substring(0, cut).trim();
                String tail = line.substring(cut + 1).trim();
                if (looksLikeName(head) && tail.length() >= CsvParser.MIN_PASSWORD && isAscii(tail)) {
                    title = head;
                    pwd = tail;
                }
            }
            if (pwd.length() < CsvParser.MIN_PASSWORD || pwd.length() > CsvParser.MAX_PASSWORD) {
                continue;
            }
            if (!isAscii(pwd)) {
                continue;
            }
            num++;
            if (title.isEmpty()) {
                title = baseName.isEmpty() ? ("Длинный " + num) : baseName;
            }
            result.add(new Entry(title, "", pwd));
        }
        return result;
    }

    private static boolean looksLikeName(String s) {
        if (s.isEmpty() || s.length() > 24) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == ' ' || c == '_' || c == '-' || c == '.'
                    || (c >= 'А' && c <= 'я') || c == 'Ё' || c == 'ё';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                return false;
            }
        }
        return true;
    }
}
