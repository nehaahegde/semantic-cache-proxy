package com.semcache.web;

import com.semcache.core.QueryExtractor;
import com.semcache.core.SemanticCache;
import com.semcache.core.SseUtil;
import com.semcache.core.UpstreamClient;
import com.semcache.store.CacheEntry;
import com.semcache.util.Util;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Reverse proxy: /proxy/<anything> is forwarded to upstream.url/<anything>, with semantic caching on chat POSTs. */
@WebServlet(urlPatterns = "/proxy/*")
public class ProxyServlet extends HttpServlet {
    private static final Set<String> SKIP = Set.of("host", "content-length", "connection", "accept-encoding",
            "transfer-encoding", "upgrade", "expect", "keep-alive", "origin", "referer");
    private AppContext app;

    @Override public void init() { app = (AppContext) getServletContext().getAttribute(AppContext.KEY); }

    @Override protected void service(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        long t0 = System.nanoTime();
        app.metrics.requests.increment();
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        String pathAndQuery = path + (req.getQueryString() == null ? "" : "?" + req.getQueryString());
        byte[] body = req.getInputStream().readAllBytes();
        Map<String, String> headers = collectHeaders(req);
        String method = req.getMethod();

        QueryExtractor.Extracted ex = "POST".equalsIgnoreCase(method) ? QueryExtractor.extract(body, app.mode) : null;
        // Streaming is only cached for OpenAI-style chat completions (we can re-create that event format).
        boolean cacheable = ex != null && ex.cacheable() && (!ex.stream() || path.endsWith("/chat/completions"));
        if (!cacheable) {
            app.metrics.passthrough.increment();
            passthrough(method, pathAndQuery, body, headers, resp);
            return;
        }

        String tenant = req.getHeader(app.tenantHeader) == null ? "" : req.getHeader(app.tenantHeader);
        String partition = Util.sha256(path + "|" + ex.model() + "|" + ex.system() + "|" + tenant + "|"
                + (app.mode.equals("context") ? ex.history() : ""));

        SemanticCache.Result r = app.cache.lookup(partition, ex.query());
        if (r.hit()) {
            serveHit(r, ex, resp, t0, body.length);
            maybeShadow(r, partition, ex, method, pathAndQuery, body, headers);
            return;
        }
        if (ex.stream()) missStreaming(r, partition, ex, method, pathAndQuery, body, headers, resp, t0);
        else missBuffered(r, partition, ex, method, pathAndQuery, body, headers, resp, t0);
    }

    // ---------- HIT ----------
    private void serveHit(SemanticCache.Result r, QueryExtractor.Extracted ex, HttpServletResponse resp, long t0, int reqLen) throws IOException {
        CacheEntry e = r.entry();
        switch (r.tier()) {
            case EXACT -> app.metrics.hitsExact.increment();
            case EMBEDDING -> app.metrics.hitsEmbedding.increment();
            default -> app.metrics.hitsCross.increment();
        }
        int respLen = e.responseText == null ? 0 : e.responseText.length();
        app.metrics.charsSaved.add(respLen);
        app.metrics.savedChars.add((long) reqLen + respLen);
        resp.setStatus(200);
        resp.setHeader("X-SemCache", "HIT");
        resp.setHeader("X-SemCache-Tier", r.tier().name());
        resp.setHeader("X-SemCache-Similarity", String.format("%.4f", r.similarity()));
        resp.setHeader("X-SemCache-Entry", e.id);
        if (ex.stream()) {
            sseHeaders(resp);
            SseUtil.replay(resp.getOutputStream(), ex.model(), e.responseText == null ? "" : e.responseText, app.replayDelayMs);
        } else {
            resp.setContentType(e.contentType);
            resp.getOutputStream().write(e.body);
        }
        app.metrics.hitNanos.add(System.nanoTime() - t0);
    }

    // ---------- MISS, normal ----------
    private void missBuffered(SemanticCache.Result r, String partition, QueryExtractor.Extracted ex, String method,
                              String pq, byte[] body, Map<String, String> headers, HttpServletResponse resp, long t0) throws IOException {
        try {
            UpstreamClient.Response up = app.upstream.send(method, pq, body, headers);
            if (up.status() == 200) {
                app.metrics.misses.increment();
                String text = QueryExtractor.responseText(up.body());
                app.metrics.missChars.add((long) body.length + text.length());
                app.cache.learnFromMiss(r, text);
                app.cache.put(partition, ex.query(), r.embedding(), up.body(), up.contentType(), text);
                app.metrics.missNanos.add(System.nanoTime() - t0);
            } else app.metrics.upstreamErrors.increment();
            resp.setStatus(up.status());
            resp.setContentType(up.contentType());
            resp.setHeader("X-SemCache", "MISS");
            resp.getOutputStream().write(up.body());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            resp.sendError(502, "Upstream interrupted");
        } catch (IOException ioe) {
            app.metrics.upstreamErrors.increment();
            resp.sendError(502, "Upstream error: " + ioe.getMessage());
        }
    }

    // ---------- MISS, streaming: relay events live, cache the assembled answer when it completes ----------
    private void missStreaming(SemanticCache.Result r, String partition, QueryExtractor.Extracted ex, String method,
                               String pq, byte[] body, Map<String, String> headers, HttpServletResponse resp, long t0) throws IOException {
        UpstreamClient.StreamResponse up;
        try {
            up = app.upstream.openStream(method, pq, body, headers);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            resp.sendError(502, "Upstream interrupted");
            return;
        } catch (IOException ioe) {
            app.metrics.upstreamErrors.increment();
            resp.sendError(502, "Upstream error: " + ioe.getMessage());
            return;
        }
        try (InputStream in = up.body()) {
            resp.setStatus(up.status());
            resp.setHeader("X-SemCache", "MISS");
            if (up.status() != 200) {                       // relay errors untouched, never cache them
                app.metrics.upstreamErrors.increment();
                resp.setContentType(up.contentType());
                resp.getOutputStream().write(in.readAllBytes());
                return;
            }
            sseHeaders(resp);
            OutputStream out = resp.getOutputStream();
            StringBuilder text = new StringBuilder();
            String model = ex.model();
            boolean done = false;
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                if (line.isEmpty()) out.flush();            // flush at event boundaries
                if (line.startsWith("data:")) {
                    String d = line.substring(5).strip();
                    if (d.equals("[DONE]")) done = true;
                    else {
                        text.append(SseUtil.deltaContent(d));
                        String m = SseUtil.model(d);
                        if (!m.isEmpty()) model = m;
                    }
                }
            }
            out.flush();
            if (done && text.length() > 0) {                // only cache complete answers
                app.metrics.misses.increment();
                String answer = text.toString();
                app.metrics.missChars.add((long) body.length + answer.length());
                app.cache.learnFromMiss(r, answer);
                app.cache.put(partition, ex.query(), r.embedding(),
                        SseUtil.toCompletionJson(model, answer).getBytes(StandardCharsets.UTF_8), "application/json", answer);
                app.metrics.missNanos.add(System.nanoTime() - t0);
            }
        } catch (IOException clientGone) {
            // client disconnected mid-stream: nothing cached
        }
    }

    // ---------- pass-through & helpers ----------
    private void passthrough(String method, String pq, byte[] body, Map<String, String> headers, HttpServletResponse resp) throws IOException {
        boolean wantsStream = QueryExtractor.isStreamRequest(body);
        try {
            if (wantsStream) {                               // keep un-cacheable streams streaming
                UpstreamClient.StreamResponse up = app.upstream.openStream(method, pq, body, headers);
                try (InputStream in = up.body()) {
                    resp.setStatus(up.status());
                    resp.setHeader("X-SemCache", "BYPASS");
                    if (up.contentType().startsWith("text/event-stream")) sseHeaders(resp); else resp.setContentType(up.contentType());
                    OutputStream out = resp.getOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) != -1) { out.write(buf, 0, n); out.flush(); }
                }
            } else {
                UpstreamClient.Response up = app.upstream.send(method, pq, body, headers);
                resp.setStatus(up.status());
                resp.setContentType(up.contentType());
                resp.setHeader("X-SemCache", "BYPASS");
                resp.getOutputStream().write(up.body());
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            resp.sendError(502, "Upstream interrupted");
        } catch (IOException ioe) {
            app.metrics.upstreamErrors.increment();
            if (!resp.isCommitted()) resp.sendError(502, "Upstream error: " + ioe.getMessage());
        }
    }

    private static void sseHeaders(HttpServletResponse resp) {
        resp.setContentType("text/event-stream");
        resp.setCharacterEncoding("UTF-8");
        resp.setHeader("Cache-Control", "no-cache");
        resp.setHeader("X-Accel-Buffering", "no");          // stop nginx from buffering the stream
    }

    private void maybeShadow(SemanticCache.Result r, String partition, QueryExtractor.Extracted ex, String method,
                             String pq, byte[] body, Map<String, String> headers) {
        if (r.tier() == SemanticCache.Tier.EXACT || ThreadLocalRandom.current().nextDouble() >= app.shadowRate) return;
        byte[] plain = ex.stream() ? QueryExtractor.withoutStream(body) : body;   // verification call is never streamed
        app.shadowPool.execute(() -> {
            try {
                UpstreamClient.Response up = app.upstream.send(method, pq, plain, headers);
                if (up.status() == 200) {
                    String fresh = QueryExtractor.responseText(up.body());
                    app.metrics.shadowChars.add((long) plain.length + fresh.length());
                    app.cache.shadowCompare(r, partition, ex.query(), up.body(), up.contentType(), fresh);
                }
            } catch (Exception ignored) { /* best-effort background verification */ }
        });
    }

    private Map<String, String> collectHeaders(HttpServletRequest req) {
        Map<String, String> h = new LinkedHashMap<>();
        for (String n : Collections.list(req.getHeaderNames())) {
            if (SKIP.contains(n.toLowerCase()) || n.equalsIgnoreCase(app.tenantHeader)) continue;
            h.put(n, req.getHeader(n));
        }
        return h;
    }
}
