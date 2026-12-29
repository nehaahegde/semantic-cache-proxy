package com.semcache.web;

import com.semcache.adapt.AdaptiveThreshold;
import com.semcache.config.CacheConfig;
import com.semcache.core.Metrics;
import com.semcache.core.SemanticCache;
import com.semcache.core.UpstreamClient;
import com.semcache.embed.Embedder;
import com.semcache.kb.KnowledgeStore;
import com.semcache.kb.RagService;
import com.semcache.store.CachePersistence;
import com.semcache.embed.HashingEmbedder;
import com.semcache.embed.OnnxEmbedder;
import com.semcache.verify.LexicalVerifier;
import com.semcache.verify.OnnxCrossEncoder;
import com.semcache.verify.PairVerifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.logging.Logger;

/** Application-wide singletons, created once by {@link AppLifecycle}. */
public final class AppContext {
    public static final String KEY = "semcache.app";
    private static final Logger LOG = Logger.getLogger(AppContext.class.getName());

    public final CacheConfig config;
    public final Metrics metrics = new Metrics();
    public final Embedder embedder;
    public final PairVerifier verifier;
    public final AdaptiveThreshold threshold;
    public final SemanticCache cache;
    public final UpstreamClient upstream;
    public final ThreadPoolExecutor shadowPool;
    public final ScheduledExecutorService sweeper;
    public final double shadowRate;
    public final String mode, tenantHeader, adminToken, currency;
    public final double pricePer1k;
    public final int replayDelayMs;
    public final KnowledgeStore kbStore;
    public final ExecutorService prepPool;
    public final boolean prewarm;
    public final RagService rag;
    public final int chunkChars, rateLimit;
    public final String allowedOrigin;

    public AppContext(CacheConfig c) {
        this.config = c;
        this.mode = c.str("cache.conversation.mode", "single");
        this.tenantHeader = c.str("cache.tenant.header", "X-Tenant-Id");
        this.adminToken = c.str("admin.token", "");
        this.shadowRate = c.dbl("shadow.sample.rate", 0.05);
        this.pricePer1k = c.dbl("cost.per.1k.tokens", 0.002);
        this.currency = c.str("cost.currency", "$");
        this.replayDelayMs = c.integer("stream.replay.delay.ms", 0);

        int maxTok = c.integer("embedding.max.tokens", 128);
        this.embedder = buildEmbedder(c, maxTok);
        this.verifier = buildVerifier(c, maxTok);
        double vt = c.dbl("verifier.threshold", -1);
        if (vt < 0) vt = verifier.defaultThreshold();

        this.threshold = new AdaptiveThreshold(
                c.integer("threshold.window", 500), c.integer("threshold.min.samples", 30),
                c.dbl("threshold.target.precision", 0.95), c.dbl("threshold.default.upper", 0.92),
                c.dbl("threshold.floor", 0.60), c.dbl("threshold.ceiling", 0.99), c.dbl("threshold.band", 0.12));
        CachePersistence persistence = null;
        if (!c.str("cache.persist", "true").equalsIgnoreCase("false")) {
            String dir = c.str("rag.data.dir", System.getProperty("user.home") + java.io.File.separator + "semcache-kb");
            persistence = new CachePersistence(Path.of(c.str("cache.persist.file", dir + java.io.File.separator + "semcache.cache")),
                    embedderFingerprint(c, embedder));
        }
        this.cache = new SemanticCache(embedder, verifier, threshold, metrics,
                c.integer("cache.max.entries", 10000), c.lng("cache.ttl.seconds", 86400),
                vt, c.dbl("label.response.threshold", 0.80), persistence);
        this.upstream = new UpstreamClient(c.str("upstream.url", "https://api.openai.com"),
                c.str("upstream.api.key", ""), c.integer("upstream.timeout.seconds", 120));

        this.shadowPool = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(50),
                r -> { Thread t = new Thread(r, "semcache-shadow"); t.setDaemon(true); return t; },
                new ThreadPoolExecutor.DiscardPolicy());
        this.sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "semcache-sweeper");
            t.setDaemon(true);
            return t;
        });
        this.chunkChars = c.integer("rag.chunk.chars", 500);
        this.rateLimit = c.integer("rag.rate.limit.per.min", 30);
        this.allowedOrigin = c.str("rag.allowed.origin", "*");
        String dataDir = c.str("rag.data.dir", System.getProperty("user.home") + java.io.File.separator + "semcache-kb");
        this.kbStore = new KnowledgeStore(embedder, Path.of(dataDir));
        this.rag = new RagService(kbStore, cache, upstream, embedder, metrics, shadowPool, shadowRate,
                c.str("rag.model", "openai/gpt-oss-20b"), c.integer("rag.top.k", 4), c.dbl("rag.min.relevance", 0.30),
                c.str("rag.fallback.message", "I don't have that information. Please contact the website's support team."),
                c.lng("rag.prewarm.delay.ms", 2000));
        this.prewarm = !c.str("rag.prewarm", "true").equalsIgnoreCase("false");
        this.prepPool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "semcache-prepare");
            t.setDaemon(true);
            return t;
        });
        prepPool.execute(cache::restore);        // saved cache first, then example questions
        prepPool.execute(rag::seedAll);
        sweeper.scheduleWithFixedDelay(cache.store()::sweepExpired, 5, 5, TimeUnit.MINUTES);
        LOG.info("SemCache ready: embedder=" + embedder.name() + ", verifier=" + verifier.name()
                + ", upstream=" + c.str("upstream.url", "") + ", mode=" + mode);
    }

    /** Changes whenever the embedding model file changes, so saved vectors from another model are never trusted. */
    private static String embedderFingerprint(CacheConfig c, Embedder e) {
        String m = c.str("embedding.model.path", "");
        try {
            Path p = Path.of(m);
            if (!m.isEmpty() && Files.exists(p)) return e.name() + "|" + m + "|" + Files.size(p) + "|" + Files.getLastModifiedTime(p).toMillis();
        } catch (Exception ignored) { /* fall through */ }
        return e.name() + "|" + m;
    }

    private static Embedder buildEmbedder(CacheConfig c, int maxTok) {
        String m = c.str("embedding.model.path", ""), v = c.str("embedding.vocab.path", "");
        if (!m.isEmpty() && !v.isEmpty() && Files.exists(Path.of(m)) && Files.exists(Path.of(v))) {
            try { return new OnnxEmbedder(Path.of(m), Path.of(v), maxTok); }
            catch (Throwable t) { LOG.warning("ONNX embedder failed, using fallback: " + t); }
        } else LOG.warning("No embedding model configured: using hashing fallback (lexical, lower accuracy).");
        return new HashingEmbedder();
    }

    private static PairVerifier buildVerifier(CacheConfig c, int maxTok) {
        String m = c.str("verifier.model.path", "");
        String v = c.str("verifier.vocab.path", c.str("embedding.vocab.path", ""));
        if (!m.isEmpty() && !v.isEmpty() && Files.exists(Path.of(m)) && Files.exists(Path.of(v))) {
            try { return new OnnxCrossEncoder(Path.of(m), Path.of(v), maxTok); }
            catch (Throwable t) { LOG.warning("ONNX cross-encoder failed, using fallback: " + t); }
        } else LOG.warning("No cross-encoder configured: using lexical fallback verifier.");
        return new LexicalVerifier();
    }

    public void close() {
        shadowPool.shutdownNow();
        prepPool.shutdownNow();
        sweeper.shutdownNow();
    }
}
