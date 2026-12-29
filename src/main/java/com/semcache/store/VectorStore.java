package com.semcache.store;

import com.semcache.util.Util;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** In-memory vector store: brute-force dot product over partition entries (fine up to ~50k entries), LRU + TTL eviction. */
public final class VectorStore {
    public record Match(CacheEntry entry, double similarity) {}

    private final ConcurrentHashMap<String, CacheEntry> map = new ConcurrentHashMap<>();
    private final int max;
    private final long ttlMs;
    private final Consumer<CacheEntry> onRemove;

    public VectorStore(int max, long ttlSeconds, Consumer<CacheEntry> onRemove) {
        this.max = max;
        this.ttlMs = ttlSeconds * 1000L;
        this.onRemove = onRemove;
    }

    public void put(CacheEntry e) {
        map.put(e.id, e);
        if (map.size() > max) evict();
    }

    public CacheEntry get(String id) { return map.get(id); }

    public void remove(String id) {
        CacheEntry e = map.remove(id);
        if (e != null) onRemove.accept(e);
    }

    public boolean expired(CacheEntry e) { return System.currentTimeMillis() - e.createdAt > ttlMs; }

    public Match nearest(String partition, float[] q) {
        CacheEntry best = null;
        double bestSim = -2;
        for (CacheEntry e : map.values()) {
            if (!e.partition.equals(partition) || expired(e)) continue;
            double s = Util.dot(q, e.embedding);
            if (s > bestSim) { bestSim = s; best = e; }
        }
        return best == null ? null : new Match(best, bestSim);
    }

    public synchronized void sweepExpired() {
        for (CacheEntry e : map.values()) if (expired(e)) remove(e.id);
    }

    private synchronized void evict() {
        sweepExpired();
        int over = map.size() - max;
        if (over <= 0) return;
        List<CacheEntry> all = new ArrayList<>(map.values());
        all.sort(Comparator.comparingLong(x -> x.lastAccess));
        int drop = Math.min(all.size(), over + max / 10);
        for (int i = 0; i < drop; i++) remove(all.get(i).id);
    }

    public void clear() { for (String id : new ArrayList<>(map.keySet())) remove(id); }
    public int size() { return map.size(); }
}
