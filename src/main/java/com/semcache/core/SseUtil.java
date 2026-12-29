package com.semcache.core;

import jakarta.json.*;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** OpenAI-style server-sent-event helpers: parse live chunks, and replay cached text as a stream. */
public final class SseUtil {
    private SseUtil() {}

    /** delta.content of one streamed chunk ("" if none). */
    public static String deltaContent(String json) {
        try (JsonReader r = Json.createReader(new StringReader(json))) {
            JsonArray ch = r.readObject().getJsonArray("choices");
            if (ch == null || ch.isEmpty()) return "";
            JsonObject delta = ch.getJsonObject(0).getJsonObject("delta");
            return delta == null ? "" : delta.getString("content", "");
        } catch (RuntimeException e) {
            return "";
        }
    }

    public static String model(String json) {
        try (JsonReader r = Json.createReader(new StringReader(json))) {
            return r.readObject().getString("model", "");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** A normal (non-streaming) chat.completion body, so one cache entry can serve both modes. */
    public static String toCompletionJson(String model, String text) {
        JsonObject msg = Json.createObjectBuilder().add("role", "assistant").add("content", text).build();
        return Json.createObjectBuilder()
                .add("id", newId())
                .add("object", "chat.completion")
                .add("created", System.currentTimeMillis() / 1000)
                .add("model", safeModel(model))
                .add("choices", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("index", 0).add("message", msg).add("finish_reason", "stop")))
                .build().toString();
    }

    /** Replays cached text as chat.completion.chunk events ending with [DONE]. */
    public static void replay(OutputStream out, String model, String text, int delayMs) throws IOException {
        String id = newId(), m = safeModel(model);
        long created = System.currentTimeMillis() / 1000;
        event(out, chunk(id, created, m, Json.createObjectBuilder().add("role", "assistant").add("content", "").build(), null));
        StringBuilder piece = new StringBuilder();
        int words = 0;
        for (String tok : text.split("(?<=\\s)")) {
            piece.append(tok);
            if (++words >= 3) {
                event(out, chunk(id, created, m, Json.createObjectBuilder().add("content", piece.toString()).build(), null));
                piece.setLength(0);
                words = 0;
                if (delayMs > 0) {
                    try { Thread.sleep(delayMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
            }
        }
        if (piece.length() > 0) event(out, chunk(id, created, m, Json.createObjectBuilder().add("content", piece.toString()).build(), null));
        event(out, chunk(id, created, m, Json.createObjectBuilder().build(), "stop"));
        out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String chunk(String id, long created, String model, JsonObject delta, String finish) {
        JsonObjectBuilder choice = Json.createObjectBuilder().add("index", 0).add("delta", delta);
        if (finish == null) choice.addNull("finish_reason"); else choice.add("finish_reason", finish);
        return Json.createObjectBuilder().add("id", id).add("object", "chat.completion.chunk")
                .add("created", created).add("model", model)
                .add("choices", Json.createArrayBuilder().add(choice)).build().toString();
    }

    private static void event(OutputStream out, String json) throws IOException {
        out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String newId() { return "chatcmpl-semcache-" + UUID.randomUUID().toString().substring(0, 12); }
    private static String safeModel(String m) { return (m == null || m.isBlank()) ? "semcache" : m; }
}
