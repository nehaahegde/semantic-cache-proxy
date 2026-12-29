package com.semcache.embed;

import com.semcache.util.Util;
import java.util.List;

/** Zero-dependency fallback: signed feature hashing of words, word bigrams and char trigrams. Lexical, not truly semantic. */
public final class HashingEmbedder implements Embedder {
    private static final int DIM = 512;

    @Override public float[] embed(String text) {
        float[] v = new float[DIM];
        List<String> toks = Util.contentTokens(text);
        for (int i = 0; i < toks.size(); i++) {
            String t = toks.get(i);
            add(v, t, 1.0f);
            if (i + 1 < toks.size()) add(v, t + "_" + toks.get(i + 1), 0.5f);
            String padded = "#" + t + "#";
            for (int j = 0; j + 3 <= padded.length(); j++) add(v, padded.substring(j, j + 3), 0.25f);
        }
        return Util.l2(v);
    }

    private static void add(float[] v, String feature, float w) {
        int h = feature.hashCode();
        h ^= h >>> 16; h *= 0x85ebca6b; h ^= h >>> 13; h *= 0xc2b2ae35; h ^= h >>> 16;
        int idx = (h >>> 1) % DIM;
        v[idx] += ((h & 1) == 0 ? 1f : -1f) * w;
    }

    @Override public String name() { return "hashing-fallback"; }
}
