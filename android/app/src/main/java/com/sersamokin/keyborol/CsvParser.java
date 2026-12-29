package com.sersamokin.keyborol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CsvParser {
    public static final int MAX_PASSWORD = 4096;

    private CsvParser() {
    }

    public static List<Entry> parse(InputStream in) throws IOException {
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
        return fromRows(parseRows(text, detectDelimiter(text)));
    }

    public static List<Entry> fromRows(List<List<String>> rows) {
        List<Entry> result = new ArrayList<>();
        if (rows == null || rows.isEmpty()) {
            return result;
        }

        int titleIdx = 0;
        int userIdx = 1;
        int passIdx = 2;
        boolean hasHeader = false;
        List<String> first = rows.get(0);
        for (int i = 0; i < first.size(); i++) {
            String h = first.get(i) == null ? "" : first.get(i).trim().toLowerCase(Locale.ROOT);
            if (h.contains("password") || h.contains("пароль") || h.equals("pass") || h.equals("pwd")) {
                passIdx = i;
                hasHeader = true;
            } else if (h.contains("login") || h.contains("username") || h.contains("логин")
                    || h.equals("user") || h.equals("e-mail") || h.equals("email")) {
                userIdx = i;
                hasHeader = true;
            } else if (h.contains("name") || h.contains("title") || h.contains("название")
                    || h.contains("сервис") || h.contains("сайт") || h.equals("site")) {
                titleIdx = i;
                hasHeader = true;
            }
        }

        int start = hasHeader ? 1 : 0;
        for (int r = start; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (row == null || row.size() <= Math.max(titleIdx, Math.max(userIdx, passIdx))) {
                continue;
            }
            String title = row.get(titleIdx) == null ? "" : row.get(titleIdx).trim();
            String username = row.get(userIdx) == null ? "" : row.get(userIdx).trim();
            String password = row.get(passIdx);
            if (password == null || password.isEmpty() || password.length() > MAX_PASSWORD) {
                continue;
            }
            if (password.indexOf('\n') >= 0 || password.indexOf('\r') >= 0
                    || password.indexOf('\t') >= 0) {
                continue;
            }
            if (title.isEmpty() && username.isEmpty()) {
                continue;
            }
            result.add(new Entry(title, username, password));
        }
        return result;
    }

    private static char detectDelimiter(String text) {
        int limit = text.indexOf('\n');
        if (limit < 0) {
            limit = text.length();
        }
        int commas = 0;
        int semis = 0;
        int tabs = 0;
        boolean quotes = false;
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quotes = !quotes;
            } else if (!quotes) {
                if (c == ',') commas++;
                else if (c == ';') semis++;
                else if (c == '\t') tabs++;
            }
        }
        if (semis > commas && semis >= tabs) return ';';
        if (tabs > commas && tabs > semis) return '\t';
        return ',';
    }

    private static List<List<String>> parseRows(String text, char delimiter) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quotes = true;
            } else if (c == delimiter) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }
}
