package com.semcache.store;

import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;

public final class CacheEntry {
    public final String id = UUID.randomUUID().toString();
    public final String partition, query, exactKey, contentType, responseText;
    public final float[] embedding;
    public final byte[] body;
    public final long createdAt;
    public volatile long lastAccess;
    public final LongAdder hits = new LongAdder();

    public CacheEntry(String partition, String query, String exactKey, float[] embedding,
                      byte[] body, String contentType, String responseText) {
        this(partition, query, exactKey, embedding, body, contentType, responseText, System.currentTimeMillis());
    }

    public CacheEntry(String partition, String query, String exactKey, float[] embedding,
                      byte[] body, String contentType, String responseText, long createdAt) {
        this.createdAt = createdAt;
        this.lastAccess = createdAt;
        this.partition = partition;
        this.query = query;
        this.exactKey = exactKey;
        this.embedding = embedding;
        this.body = body;
        this.contentType = contentType;
        this.responseText = responseText;
    }
}
