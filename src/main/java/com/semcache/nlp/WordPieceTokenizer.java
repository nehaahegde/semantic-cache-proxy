package com.semcache.nlp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;

/** Pure-Java BERT (uncased) WordPiece tokenizer. Works with any BERT-uncased vocab.txt. */
public final class WordPieceTokenizer {
    public record Encoded(long[] ids, long[] mask, long[] types) {}

    private final Map<String, Integer> vocab = new HashMap<>();
    private final int cls, sep, unk, maxLen;

    public WordPieceTokenizer(Path vocabFile, int maxLen) throws IOException {
        List<String> lines = Files.readAllLines(vocabFile, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) vocab.put(lines.get(i).strip(), i);
        this.cls = vocab.getOrDefault("[CLS]", 101);
        this.sep = vocab.getOrDefault("[SEP]", 102);
        this.unk = vocab.getOrDefault("[UNK]", 100);
        this.maxLen = maxLen;
    }

    public Encoded encode(String text) {
        List<Integer> t = tokenize(text);
        int keep = Math.min(t.size(), maxLen - 2);
        long[] ids = new long[keep + 2];
        ids[0] = cls;
        for (int i = 0; i < keep; i++) ids[i + 1] = t.get(i);
        ids[keep + 1] = sep;
        return new Encoded(ids, fill(ids.length, 1), new long[ids.length]);
    }

    public Encoded encode(String a, String b) {
        List<Integer> ta = tokenize(a), tb = tokenize(b);
        int budget = (maxLen - 3) / 2;
        int na = Math.min(ta.size(), budget), nb = Math.min(tb.size(), budget);
        long[] ids = new long[na + nb + 3];
        long[] types = new long[ids.length];
        int p = 0;
        ids[p++] = cls;
        for (int i = 0; i < na; i++) ids[p++] = ta.get(i);
        ids[p++] = sep;
        for (int i = 0; i < nb; i++) { types[p] = 1; ids[p++] = tb.get(i); }
        types[p] = 1;
        ids[p] = sep;
        return new Encoded(ids, fill(ids.length, 1), types);
    }

    private static long[] fill(int n, long v) { long[] a = new long[n]; Arrays.fill(a, v); return a; }

    private List<Integer> tokenize(String text) {
        String s = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{Mn}+", "");
        List<String> words = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isISOControl(cp)) {
                flush(sb, words);
            } else if (isPunct(cp)) {
                flush(sb, words);
                words.add(new String(Character.toChars(cp)));
            } else sb.appendCodePoint(cp);
        }
        flush(sb, words);
        List<Integer> out = new ArrayList<>();
        for (String w : words) wordPiece(w, out);
        return out;
    }

    private static void flush(StringBuilder sb, List<String> words) {
        if (sb.length() > 0) { words.add(sb.toString()); sb.setLength(0); }
    }

    private static boolean isPunct(int cp) {
        if ((cp >= 33 && cp <= 47) || (cp >= 58 && cp <= 64) || (cp >= 91 && cp <= 96) || (cp >= 123 && cp <= 126)) return true;
        int t = Character.getType(cp);
        return t == Character.CONNECTOR_PUNCTUATION || t == Character.DASH_PUNCTUATION || t == Character.START_PUNCTUATION
                || t == Character.END_PUNCTUATION || t == Character.INITIAL_QUOTE_PUNCTUATION
                || t == Character.FINAL_QUOTE_PUNCTUATION || t == Character.OTHER_PUNCTUATION;
    }

    private void wordPiece(String word, List<Integer> out) {
        if (word.length() > 100) { out.add(unk); return; }
        List<Integer> sub = new ArrayList<>();
        int start = 0;
        while (start < word.length()) {
            int end = word.length();
            Integer cur = null;
            while (start < end) {
                String piece = word.substring(start, end);
                if (start > 0) piece = "##" + piece;
                Integer id = vocab.get(piece);
                if (id != null) { cur = id; break; }
                end--;
            }
            if (cur == null) { out.add(unk); return; }
            sub.add(cur);
            start = end;
        }
        out.addAll(sub);
    }
}
