package com.sersamokin.keyborol;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Minimal XLSX reader: first worksheet, shared/inline strings, numbers and formulas' cached values. */
public final class XlsxParser {
    private XlsxParser() {
    }

    public static List<Entry> parse(InputStream in) throws Exception {
        byte[] sharedBytes = null;
        byte[] sheetBytes = null;
        ZipInputStream zip = new ZipInputStream(in);
        try {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.equals("xl/sharedStrings.xml")) {
                    sharedBytes = readAll(zip);
                } else if (name.equals("xl/worksheets/sheet1.xml")) {
                    sheetBytes = readAll(zip);
                } else if (sheetBytes == null && name.startsWith("xl/worksheets/sheet")
                        && name.endsWith(".xml")) {
                    sheetBytes = readAll(zip);
                }
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
        if (sheetBytes == null) {
            throw new IllegalArgumentException("worksheet not found");
        }
        List<String> shared = sharedBytes == null
                ? new ArrayList<String>()
                : parseShared(new ByteArrayInputStream(sharedBytes));
        List<List<String>> rows = parseSheet(new ByteArrayInputStream(sheetBytes), shared);
        return CsvParser.fromRows(rows);
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static List<String> parseShared(InputStream in) throws Exception {
        List<String> result = new ArrayList<>();
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(in, null);
        StringBuilder current = null;
        boolean inText = false;
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            String name = parser.getName();
            if (event == XmlPullParser.START_TAG) {
                if ("si".equals(name)) {
                    current = new StringBuilder();
                } else if ("t".equals(name)) {
                    inText = true;
                }
            } else if (event == XmlPullParser.TEXT) {
                if (current != null && inText) {
                    current.append(parser.getText());
                }
            } else if (event == XmlPullParser.END_TAG) {
                if ("t".equals(name)) {
                    inText = false;
                } else if ("si".equals(name)) {
                    result.add(current == null ? "" : current.toString());
                    current = null;
                }
            }
            event = parser.next();
        }
        return result;
    }

    private static List<List<String>> parseSheet(InputStream in, List<String> shared) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(in, null);

        int currentRow = -1;
        int currentCol = 0;
        String cellType = null;
        StringBuilder text = null;
        boolean inValue = false;
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            String name = parser.getName();
            if (event == XmlPullParser.START_TAG) {
                if ("row".equals(name)) {
                    String ref = parser.getAttributeValue(null, "r");
                    int rowIndex = ref == null ? rows.size() : Integer.parseInt(ref) - 1;
                    while (rows.size() <= rowIndex) {
                        rows.add(new ArrayList<String>());
                    }
                    currentRow = rowIndex;
                    currentCol = 0;
                } else if ("c".equals(name)) {
                    if (currentRow < 0) {
                        currentRow = rows.size();
                        rows.add(new ArrayList<String>());
                    }
                    String ref = parser.getAttributeValue(null, "r");
                    String t = parser.getAttributeValue(null, "t");
                    cellType = t;
                    if (ref != null) {
                        int col = columnIndex(ref);
                        if (col >= 0) {
                            currentCol = col;
                        }
                    }
                    text = new StringBuilder();
                } else if ("v".equals(name) || "t".equals(name)) {
                    inValue = true;
                }
            } else if (event == XmlPullParser.TEXT) {
                if (inValue && text != null) {
                    text.append(parser.getText());
                }
            } else if (event == XmlPullParser.END_TAG) {
                if ("v".equals(name) || "t".equals(name)) {
                    inValue = false;
                } else if ("c".equals(name)) {
                    String value = text == null ? "" : text.toString();
                    if ("s".equals(cellType)) {
                        try {
                            int index = Integer.parseInt(value.trim());
                            value = (index >= 0 && index < shared.size()) ? shared.get(index) : "";
                        } catch (NumberFormatException e) {
                            value = "";
                        }
                    }
                    while (rows.get(currentRow).size() <= currentCol) {
                        rows.get(currentRow).add("");
                    }
                    rows.get(currentRow).set(currentCol, value);
                    currentCol++;
                    text = null;
                    cellType = null;
                }
            }
            event = parser.next();
        }
        return rows;
    }

    private static int columnIndex(String ref) {
        int col = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c == '$') {
                continue;
            }
            if (c >= 'A' && c <= 'Z') {
                col = col * 26 + (c - 'A' + 1);
            } else if (c >= 'a' && c <= 'z') {
                col = col * 26 + (c - 'a' + 1);
            } else {
                break;
            }
        }
        return col - 1;
    }
}
