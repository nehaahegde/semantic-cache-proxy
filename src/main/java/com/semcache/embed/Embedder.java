package com.semcache.embed;

public interface Embedder {
    /** Returns an L2-normalised embedding (so dot product == cosine similarity). */
    float[] embed(String text);
    String name();
}
