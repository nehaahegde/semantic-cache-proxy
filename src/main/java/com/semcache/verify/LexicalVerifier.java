package com.semcache.verify;

import com.semcache.util.Util;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fallback verifier: Dice overlap of content tokens with guards for differing numbers and negation. */
public final class LexicalVerifier implements PairVerifier {
    private static final Pattern NUM = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Set<String> NEG = Set.of("not", "no", "never", "without", "cannot", "cant", "dont", "doesnt", "wont");

    @Override public double score(String a, String b) {
        Set<String> ta = new HashSet<>(Util.contentTokens(a)), tb = new HashSet<>(Util.contentTokens(b));
        if (ta.isEmpty() || tb.isEmpty()) return 0;
        Set<String> inter = new HashSet<>(ta);
        inter.retainAll(tb);
        double s = 2.0 * inter.size() / (ta.size() + tb.size());
        if (!numbers(a).equals(numbers(b))) s *= 0.4;
        if (negations(a) % 2 != negations(b) % 2) s *= 0.4;
        return s;
    }

    private static Set<String> numbers(String s) {
        Set<String> out = new TreeSet<>();
        Matcher m = NUM.matcher(s);
        while (m.find()) out.add(m.group());
        return out;
    }

    private static int negations(String s) {
        int n = 0;
        for (String t : Util.normalize(s.replace("'", "")).split(" ")) if (NEG.contains(t)) n++;
        return n;
    }

    @Override public double defaultThreshold() { return 0.60; }
    @Override public String name() { return "lexical-fallback"; }
}
