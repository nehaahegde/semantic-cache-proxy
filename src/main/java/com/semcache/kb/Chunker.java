package com.semcache.kb;

import jakarta.json.*;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

/** Turns raw text / markdown / CSV / JSON into retrieval-sized chunks. */
public final class Chunker {
    private static final int MIN_MERGE = 120;

    private Chunker() {}

    /** Paragraph-based: each paragraph is a chunk; tiny paragraphs (e.g. headings) merge with the next one. */
    public static List<String> text(String raw, int max) {
        String s = raw.replace("\r\n", "\n").replace('\r', '\n').strip();
        List<String> out = new ArrayList<>();
        if (s.isEmpty()) return out;
        StringBuilder buf = new StringBuilder();
        for (String para : s.split("\n\\s*\n")) {
            String p = para.strip();
            if (p.isEmpty()) continue;
            for (String piece : splitLong(p, max)) {
                if (buf.length() > 0 && (buf.length() >= MIN_MERGE || buf.length() + 2 + piece.length() > max)) {
                    out.add(buf.toString());
                    buf.setLength(0);
                }
                if (buf.length() > 0) buf.append("\n\n");
                buf.append(piece);
            }
        }
        if (buf.length() > 0) out.add(buf.toString());
        return out;
    }

    /** Markdown: split at headings and prefix every chunk with its section heading. */
    public static List<String> markdown(String raw, int max) {
        List<String> out = new ArrayList<>();
        String heading = "";
        StringBuilder body = new StringBuilder();
        for (String line : raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            if (line.startsWith("#")) {
                flushSection(heading, body, max, out);
                heading = line.replaceFirst("^#+\\s*", "").strip();
            } else body.append(line).append('\n');
        }
        flushSection(heading, body, max, out);
        return out;
    }

    private static void flushSection(String heading, StringBuilder body, int max, List<String> out) {
        for (String c : text(body.toString(), Math.max(200, max - heading.length() - 1)))
            out.add(heading.isEmpty() ? c : heading + "\n" + c);
        body.setLength(0);
    }

    /** CSV: every row becomes one chunk of "column: value; column: value". */
    public static List<String> csv(String raw, int max) {
        List<List<String>> rows = parseCsv(raw);
        if (rows.size() < 2) return text(raw, max);
        List<String> header = rows.get(0), out = new ArrayList<>();
        for (int r = 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < header.size() && i < row.size(); i++) {
                String v = row.get(i).strip();
                if (!v.isEmpty()) sb.append(header.get(i).strip()).append(": ").append(v).append("; ");
            }
            if (sb.length() > 0) out.add(sb.toString().strip());
        }
        return out;
    }

    /** JSON: each flat object becomes one chunk; arrays and nested objects are walked. */
    public static List<String> json(String raw) {
        List<String> out = new ArrayList<>();
        try (JsonReader r = Json.createReader(new StringReader(raw))) {
            flatten(r.read(), out);
        } catch (JsonException e) {
            throw new IllegalArgumentException("That file is not valid JSON");
        }
        return out;
    }

    private static void flatten(JsonValue v, List<String> out) {
        if (v instanceof JsonArray a) {
            for (JsonValue x : a) flatten(x, out);
        } else if (v instanceof JsonObject o) {
            StringBuilder prim = new StringBuilder();
            List<JsonValue> nested = new ArrayList<>();
            for (java.util.Map.Entry<String, JsonValue> e : o.entrySet()) {
                if (e.getValue() instanceof JsonArray || e.getValue() instanceof JsonObject) nested.add(e.getValue());
                else if (e.getValue().getValueType() != JsonValue.ValueType.NULL)
                    prim.append(e.getKey()).append(": ").append(primitive(e.getValue())).append("; ");
            }
            if (prim.length() > 0) out.add(prim.toString().strip());
            for (JsonValue x : nested) flatten(x, out);
        } else if (v.getValueType() != JsonValue.ValueType.NULL) {
            out.add(primitive(v));
        }
    }

    private static String primitive(JsonValue v) {
        return v instanceof JsonString s ? s.getString() : v.toString();
    }

    private static List<String> splitLong(String p, int max) {
        List<String> out = new ArrayList<>();
        if (p.length() <= max) { out.add(p); return out; }
        StringBuilder buf = new StringBuilder();
        for (String sentence : p.split("(?<=[.!?])\\s+")) {
            String s = sentence;
            while (s.length() > max) {              // hard split for very long sentences
                if (buf.length() > 0) { out.add(buf.toString()); buf.setLength(0); }
                out.add(s.substring(0, max));
                s = s.substring(max);
            }
            if (buf.length() > 0 && buf.length() + 1 + s.length() > max) { out.add(buf.toString()); buf.setLength(0); }
            if (buf.length() > 0) buf.append(' ');
            buf.append(s);
        }
        if (buf.length() > 0) out.add(buf.toString());
        return out;
    }

    static List<List<String>> parseCsv(String raw) {
        String first = raw.contains("\n") ? raw.substring(0, raw.indexOf('\n')) : raw;
        char delim = count(first, ';') > count(first, ',') ? ';' : ',';
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < raw.length() && raw.charAt(i + 1) == '"') { cell.append('"'); i++; }
                    else quoted = false;
                } else cell.append(c);
            } else if (c == '"') quoted = true;
            else if (c == delim) { row.add(cell.toString()); cell.setLength(0); }
            else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < raw.length() && raw.charAt(i + 1) == '\n') i++;
                row.add(cell.toString()); cell.setLength(0);
                if (!(row.size() == 1 && row.get(0).isBlank())) rows.add(row);
                row = new ArrayList<>();
            } else cell.append(c);
        }
        if (cell.length() > 0 || !row.isEmpty()) { row.add(cell.toString()); rows.add(row); }
        return rows;
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }
}
