package com.semcache.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

public final class Util {
    private Util() {}

    private static final Set<String> STOP = Set.of("a", "an", "the", "is", "are", "was", "were", "i", "me", "my", "to", "of",
            "in", "on", "for", "how", "do", "does", "can", "could", "would", "you", "your", "it", "and", "or", "with",
            "what", "please", "we", "be", "this", "that", "at", "by", "from", "am", "if", "so", "there", "hi", "hello");
    /** Tiny synonym folding. Only used by the built-in fallback models, not by ONNX models. */
    private static final Map<String, String> SYN = Map.ofEntries(
            Map.entry("forgot", "reset"), Map.entry("forget", "reset"), Map.entry("forgotten", "reset"),
            Map.entry("lost", "reset"), Map.entry("recover", "reset"), Map.entry("change", "reset"),
            Map.entry("cost", "price"), Map.entry("pricing", "price"), Map.entry("fee", "price"),
            Map.entry("unsubscribe", "cancel"), Map.entry("terminate", "cancel"),
            Map.entry("reimburse", "refund"),
            Map.entry("login", "signin"), Map.entry("log", "signin"), Map.entry("sign", "signin"));

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}\\s]", " ").replaceAll("\\s+", " ").trim();
    }

    public static List<String> contentTokens(String s) {
        List<String> out = new ArrayList<>();
        for (String t : normalize(s).split(" ")) {
            if (t.isEmpty() || STOP.contains(t)) continue;
            if (t.length() > 5 && t.endsWith("ing")) t = t.substring(0, t.length() - 3);
            else if (t.length() > 4 && t.endsWith("ed")) t = t.substring(0, t.length() - 2);
            else if (t.length() > 3 && t.endsWith("s")) t = t.substring(0, t.length() - 1);
            out.add(SYN.getOrDefault(t, t));
        }
        return out;
    }

    public static double dot(float[] a, float[] b) {
        double s = 0;
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) s += a[i] * b[i];
        return s;
    }

    public static float[] l2(float[] v) {
        double n = 0;
        for (float x : v) n += x * x;
        n = Math.sqrt(n);
        if (n > 0) for (int i = 0; i < v.length; i++) v[i] /= n;
        return v;
    }
}
