package com.semcache.kb;

import com.semcache.embed.Embedder;
import jakarta.json.*;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** All websites' knowledge bases, saved as one JSON-lines file per site so data survives restarts. */
public final class KnowledgeStore {
    private static final Logger LOG = Logger.getLogger(KnowledgeStore.class.getName());
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,39}");

    private final Map<String, KnowledgeBase> sites = new ConcurrentHashMap<>();
    private final Embedder embedder;
    private final Path dir;

    public KnowledgeStore(Embedder embedder, Path dir) {
        this.embedder = embedder;
        this.dir = dir;
        try {
            Files.createDirectories(dir);
            loadAll();
        } catch (IOException e) {
            LOG.warning("Knowledge data folder not usable (" + dir + "): " + e);
        }
    }

    public static String cleanId(String id) {
        String s = id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
        if (!ID.matcher(s).matches())
            throw new IllegalArgumentException("Site id must be 1 to 40 characters: letters, digits, - or _");
        return s;
    }

    public KnowledgeBase get(String id) { return sites.get(id); }
    public Collection<KnowledgeBase> all() { return sites.values(); }

    public synchronized KnowledgeBase addChunks(String siteId, String title, String source, List<String> texts) {
        String id = cleanId(siteId);
        KnowledgeBase kb = sites.computeIfAbsent(id,
                k -> new KnowledgeBase(k, title == null || title.isBlank() ? k : title.strip()));
        kb.setTitle(title);
        List<KnowledgeBase.Chunk> cs = new ArrayList<>();
        for (String t : texts) cs.add(new KnowledgeBase.Chunk(source, t, embedder.embed(t)));
        kb.add(cs);
        save(kb);
        return kb;
    }

    public synchronized boolean delete(String siteId) {
        String id = cleanId(siteId);
        KnowledgeBase kb = sites.remove(id);
        if (kb == null) return false;
        kb.clear();
        try { Files.deleteIfExists(file(id)); } catch (IOException e) { LOG.warning("Could not delete data file: " + e); }
        return true;
    }

    private Path file(String id) { return dir.resolve(id + ".jsonl"); }

    public synchronized void save(KnowledgeBase kb) {
        List<String> lines = new ArrayList<>();
        lines.add(Json.createObjectBuilder().add("title", kb.title()).build().toString());
        for (KnowledgeBase.Chunk c : kb.chunks()) {
            JsonObjectBuilder o = Json.createObjectBuilder().add("source", c.source()).add("text", c.text());
            if (!c.qa().isEmpty()) {
                JsonArrayBuilder arr = Json.createArrayBuilder();
                for (KnowledgeBase.Qa x : c.qa()) arr.add(Json.createObjectBuilder().add("q", x.q()).add("a", x.a()));
                o.add("qa", arr);
            }
            lines.add(o.build().toString());
        }
        try { Files.write(file(kb.id()), lines, StandardCharsets.UTF_8); }
        catch (IOException e) { LOG.warning("Could not save site data: " + e); }
    }

    private void loadAll() throws IOException {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.jsonl")) {
            for (Path p : ds) {
                try {
                    String name = p.getFileName().toString();
                    String id = name.substring(0, name.length() - ".jsonl".length());
                    List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                    if (lines.isEmpty()) continue;
                    String title = id;
                    try (JsonReader r = Json.createReader(new StringReader(lines.get(0)))) {
                        title = r.readObject().getString("title", id);
                    }
                    KnowledgeBase kb = new KnowledgeBase(id, title);
                    List<KnowledgeBase.Chunk> cs = new ArrayList<>();
                    for (int i = 1; i < lines.size(); i++) {
                        try (JsonReader r = Json.createReader(new StringReader(lines.get(i)))) {
                            JsonObject o = r.readObject();
                            String text = o.getString("text", "");
                            if (text.isBlank()) continue;
                            KnowledgeBase.Chunk ch = new KnowledgeBase.Chunk(o.getString("source", ""), text, embedder.embed(text));
                            List<KnowledgeBase.Qa> qa = new ArrayList<>();
                            JsonArray arr = o.getJsonArray("qa");
                            if (arr != null) for (JsonValue v : arr) {
                                if (v instanceof JsonObject qo) {
                                    String q = qo.getString("q", ""), a = qo.getString("a", "");
                                    if (!q.isBlank() && !a.isBlank()) qa.add(new KnowledgeBase.Qa(q, a));
                                }
                            }
                            ch.setQa(qa);
                            cs.add(ch);
                        }
                    }
                    kb.add(cs);
                    sites.put(id, kb);
                    LOG.info("Loaded site '" + id + "' with " + cs.size() + " chunks");
                } catch (RuntimeException e) {
                    LOG.warning("Skipping unreadable site file " + p + ": " + e);
                }
            }
        }
    }
}
