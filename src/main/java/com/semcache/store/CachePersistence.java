package com.semcache.store;

import jakarta.json.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

/**
 * Saves the semantic cache to disk so it survives restarts. One JSON line per event:
 * a header {"fp": ...}, an entry {"k","p","q","ct","b","t","ts","e"}, or a delete marker {"d": key}.
 * Later lines win. The file is compacted on every start-up. Stored vectors are only trusted while the
 * embedding model is unchanged (the fingerprint); otherwise they are recomputed.
 */
public final class CachePersistence {
    private static final Logger LOG = Logger.getLogger(CachePersistence.class.getName());

    public record Loaded(String partition, String query, String exactKey, String contentType, byte[] body,
                         String text, long createdAt, float[] embedding) {}

    private final Path file;
    private final String fingerprint;
    private BufferedWriter out;
    private volatile boolean suspended, failed;

    public CachePersistence(Path file, String fingerprint) {
        this.file = file;
        this.fingerprint = fingerprint;
    }

    public synchronized List<Loaded> load() {
        Map<String, Loaded> live = new LinkedHashMap<>();
        if (!Files.exists(file)) return new ArrayList<>();
        boolean sameModel = false;
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                try (JsonReader jr = Json.createReader(new StringReader(line))) {
                    JsonObject o = jr.readObject();
                    if (o.containsKey("fp")) { sameModel = fingerprint.equals(o.getString("fp", "")); continue; }
                    if (o.containsKey("d")) { live.remove(o.getString("d", "")); continue; }
                    String k = o.getString("k");
                    float[] emb = sameModel && o.containsKey("e") ? decode(o.getString("e", "")) : null;
                    live.put(k, new Loaded(o.getString("p"), o.getString("q"), k, o.getString("ct", "application/json"),
                            Base64.getDecoder().decode(o.getString("b", "")), o.getString("t", ""),
                            (long) o.getJsonNumber("ts").doubleValue(), emb));
                } catch (RuntimeException damaged) { /* skip a damaged line */ }
            }
        } catch (IOException e) {
            LOG.warning("Could not read the saved cache: " + e);
        }
        return new ArrayList<>(live.values());
    }

    /** Rewrites the file with only the given live entries (call at start-up). */
    public synchronized void compact(List<Loaded> live) {
        closeQuietly();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                w.write(header()); w.newLine();
                for (Loaded l : live) { w.write(line(l)); w.newLine(); }
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            failed = false;
        } catch (IOException e) {
            LOG.warning("Could not compact the saved cache: " + e);
        }
    }

    public void append(CacheEntry e) {
        write(line(new Loaded(e.partition, e.query, e.exactKey, e.contentType, e.body, e.responseText, e.createdAt, e.embedding)));
    }

    public void delete(CacheEntry e) {
        if (suspended) return;
        write(Json.createObjectBuilder().add("d", e.exactKey).build().toString());
    }

    public void suspend(boolean on) { suspended = on; }

    /** Empties the saved cache. */
    public synchronized void reset() {
        closeQuietly();
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, header() + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warning("Could not reset the saved cache: " + e);
        }
    }

    private synchronized void write(String s) {
        if (failed) return;
        try {
            if (out == null) {
                Files.createDirectories(file.toAbsolutePath().getParent());
                boolean fresh = !Files.exists(file) || Files.size(file) == 0;
                out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                if (fresh) { out.write(header()); out.newLine(); }
            }
            out.write(s);
            out.newLine();
            out.flush();
        } catch (IOException e) {
            failed = true;                                   // stop trying; the cache still works in memory
            LOG.warning("Saving the cache to disk failed, continuing in memory only: " + e);
            closeQuietly();
        }
    }

    private void closeQuietly() {
        if (out != null) { try { out.close(); } catch (IOException ignored) { } out = null; }
    }

    private String header() { return Json.createObjectBuilder().add("fp", fingerprint).build().toString(); }

    private static String line(Loaded l) {
        return Json.createObjectBuilder().add("k", l.exactKey()).add("p", l.partition()).add("q", l.query())
                .add("ct", l.contentType() == null ? "application/json" : l.contentType())
                .add("b", Base64.getEncoder().encodeToString(l.body() == null ? new byte[0] : l.body()))
                .add("t", l.text() == null ? "" : l.text()).add("ts", l.createdAt())
                .add("e", encode(l.embedding())).build().toString();
    }

    private static String encode(float[] v) {
        if (v == null) return "";
        ByteBuffer b = ByteBuffer.allocate(v.length * 4);
        for (float f : v) b.putFloat(f);
        return Base64.getEncoder().encodeToString(b.array());
    }

    private static float[] decode(String s) {
        if (s.isEmpty()) return null;
        ByteBuffer b = ByteBuffer.wrap(Base64.getDecoder().decode(s));
        float[] v = new float[b.remaining() / 4];
        for (int i = 0; i < v.length; i++) v[i] = b.getFloat();
        return v;
    }
}
