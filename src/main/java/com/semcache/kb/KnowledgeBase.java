package com.semcache.kb;

import com.semcache.util.Util;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** One website's knowledge: text chunks with embeddings. Its version changes whenever the content changes. */
public final class KnowledgeBase {
    /** A pre-generated question and its short answer for one chunk. */
    public record Qa(String q, String a) {}

    public static final class Chunk {
        private final String source, text;
        private final float[] embedding;
        private volatile List<Qa> qa = List.of();

        public Chunk(String source, String text, float[] embedding) {
            this.source = source;
            this.text = text;
            this.embedding = embedding;
        }
        public String source() { return source; }
        public String text() { return text; }
        public float[] embedding() { return embedding; }
        public List<Qa> qa() { return qa; }
        public void setQa(List<Qa> qa) { this.qa = List.copyOf(qa); }
    }
    public record Scored(Chunk chunk, double score) {}

    private final String id;
    private volatile String title;
    private final List<Chunk> chunks = new CopyOnWriteArrayList<>();
    private volatile String version = "empty";
    private volatile boolean preparing;
    private volatile int prepDone, prepTotal;

    public KnowledgeBase(String id, String title) { this.id = id; this.title = title; }

    public String id() { return id; }
    public String title() { return title; }
    public String version() { return version; }
    public int size() { return chunks.size(); }
    public boolean preparing() { return preparing; }
    public int prepDone() { return prepDone; }
    public int prepTotal() { return prepTotal; }
    public void setPrep(boolean preparing, int done, int total) { this.preparing = preparing; this.prepDone = done; this.prepTotal = total; }
    public int qaCount() { int n = 0; for (Chunk c : chunks) n += c.qa().size(); return n; }
    public List<Chunk> chunks() { return chunks; }

    public synchronized void setTitle(String t) {
        if (t == null || t.isBlank() || t.strip().equals(title)) return;
        this.title = t.strip();
        version = fingerprint();
    }

    public synchronized void add(List<Chunk> more) {
        chunks.addAll(more);
        version = fingerprint();
    }

    public synchronized void clear() {
        chunks.clear();
        version = "empty";
    }

    public List<Scored> search(float[] q, int k) {
        List<Scored> all = new ArrayList<>(chunks.size());
        for (Chunk c : chunks) all.add(new Scored(c, Util.dot(q, c.embedding())));
        all.sort((a, b) -> Double.compare(b.score(), a.score()));
        return all.size() > k ? new ArrayList<>(all.subList(0, k)) : all;
    }

    private String fingerprint() {
        StringBuilder sb = new StringBuilder(title).append('\u0001');
        for (Chunk c : chunks) sb.append(c.text()).append('\u0000');
        return Util.sha256(sb.toString()).substring(0, 16);
    }
}
