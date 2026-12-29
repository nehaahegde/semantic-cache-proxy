package com.semcache.web;

import com.semcache.adapt.AdaptiveThreshold;
import com.semcache.core.Metrics;
import jakarta.json.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

/** GET /semcache/health | GET /semcache/stats | GET /semcache/public-stats (for the widget) | POST /semcache/feedback | POST /semcache/clear */
@WebServlet(urlPatterns = "/semcache/*")
public class AdminServlet extends HttpServlet {
    private AppContext app;

    @Override public void init() { app = (AppContext) getServletContext().getAttribute(AppContext.KEY); }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String p = req.getPathInfo() == null ? "" : req.getPathInfo();
        if (p.equals("/health")) { json(resp, Json.createObjectBuilder().add("status", "UP").build()); return; }
        if (p.equals("/public-stats")) { publicJson(resp, publicStats()); return; }
        if (p.equals("/stats")) { if (!authorized(req, resp)) return; json(resp, stats()); return; }
        resp.sendError(404);
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String p = req.getPathInfo() == null ? "" : req.getPathInfo();
        if (p.equals("/clear")) {
            if (!authorized(req, resp)) return;
            app.cache.clearAll();
            json(resp, Json.createObjectBuilder().add("cleared", true).build());
        } else if (p.equals("/feedback")) {
            // body: {"entryId":"<X-SemCache-Entry header>","similarity":0.91,"correct":false}
            try (JsonReader r = Json.createReader(new StringReader(
                    new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8)))) {
                JsonObject o = r.readObject();
                app.cache.feedback(o.getString("entryId"), o.getJsonNumber("similarity").doubleValue(), o.getBoolean("correct"));
                json(resp, Json.createObjectBuilder().add("accepted", true).build());
            } catch (RuntimeException e) {
                resp.sendError(400, "Expected {entryId, similarity, correct}");
            }
        } else resp.sendError(404);
    }

    private boolean authorized(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (app.adminToken.isEmpty() || app.adminToken.equals(req.getHeader("X-Admin-Token"))) return true;
        resp.sendError(401);
        return false;
    }

    private JsonObject stats() {
        Metrics m = app.metrics;
        long hits = m.hitsExact.sum() + m.hitsEmbedding.sum() + m.hitsCross.sum();
        long cacheable = hits + m.misses.sum();
        AdaptiveThreshold.Snapshot s = app.threshold.snapshot();
        return Json.createObjectBuilder()
                .add("embedder", app.embedder.name())
                .add("verifier", app.verifier.name())
                .add("entries", app.cache.store().size())
                .add("requests", m.requests.sum())
                .add("bypassed", m.passthrough.sum())
                .add("hits", hits)
                .add("hitsExact", m.hitsExact.sum())
                .add("hitsEmbedding", m.hitsEmbedding.sum())
                .add("hitsCrossEncoder", m.hitsCross.sum())
                .add("misses", m.misses.sum())
                .add("hitRate", cacheable == 0 ? 0 : (double) hits / cacheable)
                .add("avgHitLatencyMs", hits == 0 ? 0 : m.hitNanos.sum() / 1e6 / hits)
                .add("avgMissLatencyMs", m.misses.sum() == 0 ? 0 : m.missNanos.sum() / 1e6 / m.misses.sum())
                .add("estTokensSaved", m.charsSaved.sum() / 4)
                .add("upstreamErrors", m.upstreamErrors.sum())
                .add("shadowChecks", m.shadowChecks.sum())
                .add("shadowMismatches", m.shadowMismatches.sum())
                .add("nearMissLabels", m.nearMissLabels.sum())
                .add("noContextAnswers", m.noContext.sum())
                .add("adaptive", Json.createObjectBuilder()
                        .add("windowSize", s.windowSize())
                        .add("windowAccuracy", s.accuracy())
                        .add("upperThreshold", s.upper())
                        .add("lowerThreshold", s.lower()))
                .build();
    }

    /** Aggregate-only numbers (no queries/answers) safe to expose to the browser widget. */
    private JsonObject publicStats() {
        Metrics m = app.metrics;
        long hits = m.hitsExact.sum() + m.hitsEmbedding.sum() + m.hitsCross.sum();
        long misses = m.misses.sum();
        long cacheable = hits + misses;
        long shadowCalls = m.shadowChecks.sum();
        // What the LLM bill would have been without the cache vs. what it actually was (incl. our own verification calls)
        double baselineTok = (m.savedChars.sum() + m.missChars.sum()) / 4.0;
        double actualTok = (m.missChars.sum() + m.shadowChars.sum()) / 4.0;
        double tokSaved = Math.max(0, baselineTok - actualTok);
        double costWithout = baselineTok / 1000.0 * app.pricePer1k;
        double costWith = actualTok / 1000.0 * app.pricePer1k;
        long callsAvoided = Math.max(0, hits - shadowCalls);
        double avgHit = hits == 0 ? 0 : m.hitNanos.sum() / 1e6 / hits;
        double avgMiss = misses == 0 ? 0 : m.missNanos.sum() / 1e6 / misses;
        return Json.createObjectBuilder()
                .add("cacheableRequests", cacheable)
                .add("hits", hits)
                .add("hitRatePct", pct(hits, cacheable))
                .add("llmCallsAvoided", callsAvoided)
                .add("llmCallsMade", misses + shadowCalls)
                .add("llmCallsReductionPct", pct(callsAvoided, cacheable))
                .add("tokensSaved", Math.round(tokSaved))
                .add("costWithoutCache", costWithout)
                .add("costWithCache", costWith)
                .add("costSaved", Math.max(0, costWithout - costWith))
                .add("costReductionPct", baselineTok == 0 ? 0 : Math.max(0, (1 - actualTok / baselineTok) * 100))
                .add("setupTokens", Math.round(m.setupChars.sum() / 4.0))
                .add("setupCost", m.setupChars.sum() / 4.0 / 1000.0 * app.pricePer1k)
                .add("currency", app.currency)
                .add("avgCachedMs", avgHit)
                .add("avgLlmMs", avgMiss)
                .add("latencyReductionPct", (hits == 0 || misses == 0 || avgMiss == 0) ? 0 : Math.max(0, (1 - avgHit / avgMiss) * 100))
                .add("tiers", Json.createObjectBuilder()
                        .add("exact", m.hitsExact.sum())
                        .add("embedding", m.hitsEmbedding.sum())
                        .add("crossEncoder", m.hitsCross.sum()))
                .build();
    }

    private static double pct(long part, long whole) { return whole == 0 ? 0 : 100.0 * part / whole; }

    private static void publicJson(HttpServletResponse resp, JsonObject o) throws IOException {
        resp.setHeader("Access-Control-Allow-Origin", "*");   // widget is embedded on other origins
        resp.setHeader("Cache-Control", "no-store");
        json(resp, o);
    }

    private static void json(HttpServletResponse resp, JsonObject o) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        resp.getWriter().write(o.toString());
    }
}
