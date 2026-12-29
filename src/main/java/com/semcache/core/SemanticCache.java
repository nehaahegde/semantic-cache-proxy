package com.semcache.core;

import com.semcache.adapt.AdaptiveThreshold;
import com.semcache.embed.Embedder;
import com.semcache.store.CacheEntry;
import com.semcache.store.CachePersistence;
import com.semcache.store.VectorStore;
import com.semcache.util.Util;
import com.semcache.verify.PairVerifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tiered lookup:
 *   Tier 0  exact normalised-text match            (O(1), no model)
 *   Tier 1  embedding cosine >= adaptive upper      (serve)
 *   Tier 2  lower <= cosine < upper -> local cross-encoder verifies intent (serve if >= threshold)
 *   else    MISS -> forward to LLM, then cache
 * Correctness is learned locally (no external LLM judge): near-misses and sampled hits are compared
 * against the fresh upstream answer using local embeddings, feeding the sliding-window threshold.
 */
public final class SemanticCache {
    public enum Tier { EXACT, EMBEDDING, CROSS_ENCODER, MISS }

    public record Result(Tier tier, CacheEntry entry, double similarity, float[] embedding,
                         CacheEntry nearEntry, double nearSim) {
        public boolean hit() { return tier != Tier.MISS; }
    }

    private final Embedder embedder;
    private final PairVerifier verifier;
    private final VectorStore store;
    private final AdaptiveThreshold thr;
    private final Metrics metrics;
    private final double verifyThreshold, labelThreshold;
    private final Map<String, String> exact = new ConcurrentHashMap<>();
    private final CachePersistence persistence;   // null = in-memory only
    private final long ttlMs;

    public SemanticCache(Embedder embedder, PairVerifier verifier, AdaptiveThreshold thr, Metrics metrics,
                         int maxEntries, long ttlSeconds, double verifyThreshold, double labelThreshold,
                         CachePersistence persistence) {
        this.persistence = persistence;
        this.ttlMs = ttlSeconds * 1000L;
        this.embedder = embedder;
        this.verifier = verifier;
        this.thr = thr;
        this.metrics = metrics;
        this.verifyThreshold = verifyThreshold;
        this.labelThreshold = labelThreshold;
        this.store = new VectorStore(maxEntries, ttlSeconds, e -> {
            exact.remove(e.exactKey, e.id);
            if (this.persistence != null) this.persistence.delete(e);
        });
    }

    public VectorStore store() { return store; }
    public double lowerThreshold() { return thr.lower(); }

    public Result lookup(String partition, String query) {
        String key = partition + "\u0000" + Util.normalize(query);
        String id = exact.get(key);
        if (id != null) {
            CacheEntry e = store.get(id);
            if (e != null && !store.expired(e)) return hit(Tier.EXACT, e, 1.0, null);
            if (e != null) store.remove(id);
        }
        float[] q = embedder.embed(query);
        VectorStore.Match m = store.nearest(partition, q);
        if (m == null) return new Result(Tier.MISS, null, 0, q, null, 0);
        double sim = m.similarity();
        if (sim >= thr.upper()) return hit(Tier.EMBEDDING, m.entry(), sim, q);
        if (sim >= thr.lower()) {
            double v = verifier.score(query, m.entry().query);
            if (v >= verifyThreshold) return hit(Tier.CROSS_ENCODER, m.entry(), sim, q);
            return new Result(Tier.MISS, null, 0, q, m.entry(), sim);   // near-miss: will be labelled for free
        }
        return new Result(Tier.MISS, null, 0, q, null, sim);   // keep the score for diagnostics
    }

    private Result hit(Tier t, CacheEntry e, double sim, float[] q) {
        e.lastAccess = System.currentTimeMillis();
        e.hits.increment();
        return new Result(t, e, sim, q, null, 0);
    }

    public CacheEntry put(String partition, String query, float[] emb, byte[] body, String contentType, String respText) {
        if (emb == null) emb = embedder.embed(query);
        String key = partition + "\u0000" + Util.normalize(query);
        CacheEntry e = new CacheEntry(partition, query, key, emb, body, contentType, respText);
        CacheEntry old = store.get(exact.getOrDefault(key, ""));
        if (old != null) store.remove(old.id);
        exact.put(key, e.id);
        store.put(e);
        if (persistence != null) persistence.append(e);
        return e;
    }

    /** Adds an entry only if the question is not already cached (used when re-loading example questions). */
    public CacheEntry putIfAbsent(String partition, String query, float[] emb, byte[] body, String contentType, String respText) {
        String id = exact.get(partition + "\u0000" + Util.normalize(query));
        if (id != null) {
            CacheEntry cur = store.get(id);
            if (cur != null && !store.expired(cur)) return cur;
        }
        return put(partition, query, emb, body, contentType, respText);
    }

    /** Re-loads the saved cache from disk (run once at start-up, in the background). */
    public void restore() {
        try {
            doRestore();
        } catch (RuntimeException e) {
            java.util.logging.Logger.getLogger(SemanticCache.class.getName()).warning("Could not restore the saved cache: " + e);
        }
    }

    private void doRestore() {
        if (persistence == null) return;
        List<CachePersistence.Loaded> keep = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (CachePersistence.Loaded l : persistence.load()) {
            if (now - l.createdAt() > ttlMs) continue;                       // expired while the server was off
            float[] emb = l.embedding() != null ? l.embedding() : embedder.embed(l.query());
            keep.add(new CachePersistence.Loaded(l.partition(), l.query(), l.exactKey(), l.contentType(), l.body(),
                    l.text(), l.createdAt(), emb));
        }
        persistence.compact(keep);
        for (CachePersistence.Loaded l : keep) {
            CacheEntry e = new CacheEntry(l.partition(), l.query(), l.exactKey(), l.embedding(), l.body(), l.contentType(), l.text(), l.createdAt());
            exact.put(l.exactKey(), e.id);
            store.put(e);
        }
        java.util.logging.Logger.getLogger(SemanticCache.class.getName()).info("Restored " + keep.size() + " cached answers from disk");
    }

    /** Empties the cache in memory and on disk. */
    public void clearAll() {
        if (persistence != null) persistence.suspend(true);
        store.clear();
        exact.clear();
        if (persistence != null) { persistence.reset(); persistence.suspend(false); }
    }

    /** Called after a MISS was answered by the LLM: label the near-miss candidate using the fresh answer. */
    public void learnFromMiss(Result miss, String freshText) {
        if (miss.nearEntry() == null) return;
        Boolean same = sameAnswer(miss.nearEntry().responseText, freshText);
        if (same != null) {
            thr.record(miss.nearSim(), same);
            metrics.nearMissLabels.increment();
        }
    }

    /** Called with the background re-query of a sampled hit. Evicts and replaces the entry if it was wrong. */
    public void shadowCompare(Result hit, String partition, String query, byte[] freshBody, String ct, String freshText) {
        Boolean same = sameAnswer(hit.entry().responseText, freshText);
        if (same == null) return;
        metrics.shadowChecks.increment();
        thr.record(hit.similarity(), same);
        if (!same) {
            metrics.shadowMismatches.increment();
            store.remove(hit.entry().id);
            put(partition, query, hit.embedding(), freshBody, ct, freshText);
        }
    }

    /** Optional explicit user feedback (thumbs up/down) on a served hit. */
    public void feedback(String entryId, double similarity, boolean correct) {
        thr.record(Math.max(0, Math.min(1, similarity)), correct);
        if (!correct) store.remove(entryId);
    }

    private Boolean sameAnswer(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) return null;
        return Util.dot(embedder.embed(a), embedder.embed(b)) >= labelThreshold;
    }
}
