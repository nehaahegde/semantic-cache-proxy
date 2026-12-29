package com.semcache.verify;

/** Tier-2 local judge: decides whether two user queries have the same intent. Replaces an external LLM-as-a-judge. */
public interface PairVerifier {
    /** Probability-like score in [0,1] that both queries are equivalent. */
    double score(String a, String b);
    double defaultThreshold();
    String name();
}
