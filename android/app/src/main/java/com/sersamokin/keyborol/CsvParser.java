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
    public static final int MIN_PASSWORD = 12;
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
        int cols = 0;
        for (int r = 0; r < Math.min(rows.size(), 50); r++) {
            if (rows.get(r) != null) {
                cols = Math.max(cols, rows.get(r).size());
            }
        }
        if (cols <= 0) {
            return result;
        }

        int titleIdx = 0;
        int userIdx = 1;
        int passIdx = cols - 1;
        boolean hasHeader = false;
        boolean passByHeader = false;
        List<String> first = rows.get(0);
        for (int i = 0; i < first.size(); i++) {
            String h = first.get(i) == null ? "" : first.get(i).trim().toLowerCase(Locale.ROOT);
            if (h.contains("password") || h.contains("пароль") || h.contains("парол")
                    || h.equals("pass") || h.equals("pwd") || h.contains("pwd")) {
                passIdx = i;
                hasHeader = true;
                passByHeader = true;
            } else if (h.contains("login") || h.contains("username") || h.contains("логин")
                    || h.equals("user") || h.equals("e-mail") || h.equals("email")
                    || h.contains("почт") || h.contains("логин")) {
                userIdx = i;
                hasHeader = true;
            } else if (h.contains("name") || h.contains("title") || h.contains("название")
                    || h.contains("сервис") || h.contains("сайт") || h.equals("site")
                    || h.contains("ресурс") || h.contains("систем") || h.contains("портал")) {
                titleIdx = i;
                hasHeader = true;
            }
        }

        if (!passByHeader) {
            // заголовок не дал колонку пароля — ищем по содержимому
            int best = -1;
            int bestScore = 0;
            for (int c = 0; c < cols; c++) {
                int score = 0;
                for (int r = 0; r < Math.min(rows.size(), 200); r++) {
                    List<String> row = rows.get(r);
                    if (row != null && c < row.size() && looksLikePassword(row.get(c))) {
                        score++;
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            if (best < 0) {
                return result;
            }
            passIdx = best;
            if (!hasHeader) {
                if (cols == 1) {
                    titleIdx = -1;
                    userIdx = -1;
                } else {
                    titleIdx = -1;
                    userIdx = -1;
                    for (int c = 0; c < cols; c++) {
                        if (c == passIdx) {
                            continue;
                        }
                        if (isNumberColumn(rows, c, 0)) {
                            continue; // колонка-номер (1, 2, 3...) — не название
                        }
                        if (titleIdx < 0) {
                            titleIdx = c;
                        } else if (userIdx < 0) {
                            userIdx = c;
                        }
                    }
                }
            }
        }
        if (passIdx >= cols) {
            passIdx = cols - 1;
        }
        if (titleIdx >= cols) {
            titleIdx = -1;
        }
        if (userIdx >= cols) {
            userIdx = -1;
        }

        int start = hasHeader ? 1 : 0;
        for (int r = start; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (row == null || passIdx >= row.size()) {
                continue;
            }
            String password = row.get(passIdx);
            if (password == null) {
                continue;
            }
            password = password.trim();
            if (password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
                continue;
            }
            if (password.indexOf('\n') >= 0 || password.indexOf('\r') >= 0
                    || password.indexOf('\t') >= 0) {
                continue;
            }
            String title = titleIdx >= 0 && titleIdx < row.size() && row.get(titleIdx) != null
                    ? row.get(titleIdx).trim() : "";
            String username = userIdx >= 0 && userIdx < row.size() && row.get(userIdx) != null
                    ? row.get(userIdx).trim() : "";
            if (isDigits(title)) {
                title = "";
            }
            if (title.isEmpty() && username.isEmpty()) {
                title = password; // без названия — показываем сам пароль, а не «Пароль N»
            }
            result.add(new Entry(title, username, password));
        }
        return result;
    }

    private static boolean isDigits(String s) {
        if (s == null || s.isEmpty() || s.length() > 8) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean isNumberColumn(List<List<String>> rows, int col, int start) {
        int checked = 0;
        for (int r = start; r < rows.size() && checked < 20; r++) {
            List<String> row = rows.get(r);
            if (row == null || col >= row.size()) {
                continue;
            }
            String v = row.get(col);
            if (v == null) {
                continue;
            }
            v = v.trim();
            if (v.isEmpty()) {
                continue;
            }
            checked++;
            if (!isDigits(v)) {
                return false;
            }
        }
        return checked > 0;
    }

    private static boolean looksLikePassword(String s) {
        if (s == null) {
            return false;
        }
        s = s.trim();
        if (s.length() < MIN_PASSWORD || s.length() > MAX_PASSWORD) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c > 0x7E) {
                return false;
            }
        }
        if (s.indexOf('@') >= 0 && s.indexOf('.') >= 0) {
            return false; // похоже на e-mail
        }
        return true;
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
