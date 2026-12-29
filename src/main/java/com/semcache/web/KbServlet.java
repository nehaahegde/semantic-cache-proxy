package com.semcache.web;

import com.semcache.kb.KnowledgeBase;
import com.semcache.kb.DocumentLoader;
import com.semcache.kb.KnowledgeStore;
import com.semcache.kb.RagService;
import jakarta.json.*;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /kb/ask     POST {"site":"id","question":"..."}  public chat endpoint (used by semcache-chatbot.js)
 * /kb/upload  POST ?site=&format=&name=&title=  body = file bytes / text / URL   (admin)
 * /kb/sites   GET   list sites                                                   (admin)
 * /kb/delete  POST ?site=                                                        (admin)
 */
@WebServlet(urlPatterns = "/kb/*")
public class KbServlet extends HttpServlet {
    private static final int MAX_UPLOAD = 10 * 1024 * 1024;
    private AppContext app;
    private final ConcurrentHashMap<String, long[]> windows = new ConcurrentHashMap<>();

    @Override public void init() { app = (AppContext) getServletContext().getAttribute(AppContext.KEY); }

    @Override protected void doOptions(HttpServletRequest req, HttpServletResponse resp) {
        cors(resp);
        resp.setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
        resp.setHeader("Access-Control-Allow-Headers", "Content-Type");
        resp.setHeader("Access-Control-Max-Age", "86400");
        resp.setStatus(204);
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if ("/sites".equals(req.getPathInfo())) {
            if (!authorized(req, resp)) return;
            JsonArrayBuilder arr = Json.createArrayBuilder();
            for (KnowledgeBase kb : app.kbStore.all())
                arr.add(Json.createObjectBuilder().add("site", kb.id()).add("title", kb.title())
                        .add("chunks", kb.size()).add("version", kb.version())
                        .add("preparing", kb.preparing()).add("qaDone", kb.prepDone()).add("qaTotal", kb.prepTotal())
                        .add("questions", kb.qaCount()));
            json(resp, 200, Json.createObjectBuilder().add("sites", arr).build());
        } else resp.sendError(404);
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String p = req.getPathInfo() == null ? "" : req.getPathInfo();
        switch (p) {
            case "/ask" -> ask(req, resp);
            case "/upload" -> { if (authorized(req, resp)) upload(req, resp); }
            case "/delete" -> { if (authorized(req, resp)) delete(req, resp); }
            default -> resp.sendError(404);
        }
    }

    private void ask(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        cors(resp);
        if (!allow(req.getRemoteAddr())) { error(resp, 429, "Too many questions. Please wait a moment."); return; }
        String site, question;
        try (JsonReader r = Json.createReader(new StringReader(
                new String(req.getInputStream().readNBytes(20_000), StandardCharsets.UTF_8)))) {
            JsonObject o = r.readObject();
            site = o.getString("site", "");
            question = o.getString("question", "");
        } catch (RuntimeException e) {
            error(resp, 400, "Send JSON like {\"site\":\"...\",\"question\":\"...\"}");
            return;
        }
        try {
            RagService.Answer a = app.rag.ask(site, question);
            json(resp, 200, Json.createObjectBuilder().add("answer", a.text()).add("source", a.source())
                    .add("tier", a.tier()).add("similarity", a.similarity())
                    .add("nearSimilarity", a.nearSim()).add("lowerThreshold", a.lower()).build());
        } catch (IllegalArgumentException e) {
            error(resp, 400, e.getMessage());
        } catch (IOException e) {
            error(resp, 502, "The assistant is temporarily unavailable. Please try again.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error(resp, 502, "The assistant was interrupted. Please try again.");
        }
    }

    private void upload(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String format = param(req, "format", "auto"), name = param(req, "name", "upload");
        byte[] data = req.getInputStream().readNBytes(MAX_UPLOAD + 1);
        if (data.length > MAX_UPLOAD) { error(resp, 413, "That file is too large (max 10 MB)"); return; }
        try {
            List<String> chunks = DocumentLoader.chunks(format, data, name, app.chunkChars);
            if (chunks.isEmpty()) { error(resp, 400, "No readable text found in that input"); return; }
            KnowledgeBase kb = app.kbStore.addChunks(req.getParameter("site"), req.getParameter("title"), name, chunks);
            String pw = req.getParameter("prewarm");
            final boolean generate = pw == null ? app.prewarm : !pw.equals("0");
            final KnowledgeBase target = kb;
            app.prepPool.execute(() -> app.rag.prepare(target, generate));   // background: example questions + cache seeding
            json(resp, 200, Json.createObjectBuilder().add("site", kb.id()).add("title", kb.title())
                    .add("addedChunks", chunks.size()).add("totalChunks", kb.size()).add("version", kb.version())
                    .add("preparing", generate).build());
        } catch (IllegalArgumentException e) {
            error(resp, 400, e.getMessage());
        } catch (Exception e) {
            error(resp, 500, "Could not read that input: " + e.getMessage());
        }
    }

    private void delete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            boolean gone = app.kbStore.delete(req.getParameter("site"));
            json(resp, gone ? 200 : 404, Json.createObjectBuilder().add("deleted", gone).build());
        } catch (IllegalArgumentException e) {
            error(resp, 400, e.getMessage());
        }
    }

    private boolean authorized(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (app.adminToken.isEmpty() || app.adminToken.equals(req.getHeader("X-Admin-Token"))) return true;
        error(resp, 401, "Admin token required");
        return false;
    }

    /** Simple per-IP limit so a public chat box cannot run up your LLM bill. */
    private boolean allow(String ip) {
        if (windows.size() > 10_000) windows.clear();
        long now = System.currentTimeMillis();
        long[] w = windows.compute(ip == null ? "?" : ip, (k, v) -> {
            if (v == null || now - v[0] > 60_000) return new long[]{now, 1};
            v[1]++;
            return v;
        });
        return w[1] <= app.rateLimit;
    }

    private void cors(HttpServletResponse resp) { resp.setHeader("Access-Control-Allow-Origin", app.allowedOrigin); }

    private static String param(HttpServletRequest req, String n, String def) {
        String v = req.getParameter(n);
        return v == null || v.isBlank() ? def : v;
    }

    private static void error(HttpServletResponse resp, int code, String msg) throws IOException {
        json(resp, code, Json.createObjectBuilder().add("error", msg).build());
    }

    private static void json(HttpServletResponse resp, int code, JsonObject o) throws IOException {
        resp.setStatus(code);
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        resp.getWriter().write(o.toString());
    }
}
