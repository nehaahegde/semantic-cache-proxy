package com.semcache.core;

import jakarta.json.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Pulls the user's question out of common chatbot request bodies (OpenAI/Anthropic-style "messages", or a plain prompt field). */
public final class QueryExtractor {
    public record Extracted(String query, String system, String model, String history, boolean cacheable, boolean stream) {}

    private static final String[] PROMPT_KEYS = {"prompt", "query", "message", "input", "question"};

    /** @return null if the body is not a recognisable chat request. */
    public static Extracted extract(byte[] body, String mode) {
        JsonObject o;
        try (JsonReader r = Json.createReader(new ByteArrayInputStream(body))) {
            JsonStructure s = r.read();
            if (!(s instanceof JsonObject)) return null;
            o = (JsonObject) s;
        } catch (JsonException | IllegalStateException e) {
            return null;
        }
        boolean stream = o.getBoolean("stream", false);
        boolean ok = !o.containsKey("tools") && !o.containsKey("functions") && !o.containsKey("tool_choice")
                && o.getInt("n", 1) <= 1;
        boolean[] unsupported = {false};
        StringBuilder system = new StringBuilder(text(o.get("system"), unsupported));
        String model = o.getString("model", "");
        String query = null;
        StringBuilder history = new StringBuilder();

        if (o.get("messages") instanceof JsonArray arr) {
            List<String> roles = new ArrayList<>(), contents = new ArrayList<>();
            int userTurns = 0;
            boolean assistantSeen = false;
            for (JsonValue v : arr) {
                if (!(v instanceof JsonObject m)) continue;
                String role = m.getString("role", "");
                String c = text(m.get("content"), unsupported);
                if (role.equals("system") || role.equals("developer")) {
                    system.append(c).append('\n');
                } else {
                    roles.add(role);
                    contents.add(c);
                    if (role.equals("user")) userTurns++; else assistantSeen = true;
                }
            }
            if (roles.isEmpty()) return null;
            int last = roles.size() - 1;
            if (!roles.get(last).equals("user")) ok = false;
            query = contents.get(last);
            for (int i = 0; i < last; i++) history.append(roles.get(i)).append(':').append(contents.get(i)).append('\n');
            if (mode.equals("single")) ok &= (userTurns == 1 && !assistantSeen);
        } else {
            for (String k : PROMPT_KEYS) {
                if (o.get(k) instanceof JsonString js) { query = js.getString(); break; }
            }
        }
        if (query == null || query.isBlank()) return null;
        if (unsupported[0]) ok = false;   // images / non-text parts are not cacheable
        return new Extracted(query.trim(), system.toString().trim(), model, history.toString(), ok, stream);
    }

    /** True if the body is a JSON object with "stream": true (used to keep bypassed streams streaming). */
    public static boolean isStreamRequest(byte[] body) {
        try (JsonReader r = Json.createReader(new ByteArrayInputStream(body))) {
            return r.readObject().getBoolean("stream", false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Copy of a request body with streaming switched off (used for background verification calls). */
    public static byte[] withoutStream(byte[] body) {
        try (JsonReader r = Json.createReader(new ByteArrayInputStream(body))) {
            JsonObject o = r.readObject();
            JsonObjectBuilder b = Json.createObjectBuilder();
            for (java.util.Map.Entry<String, JsonValue> e : o.entrySet()) {
                if (!e.getKey().equals("stream") && !e.getKey().equals("stream_options")) b.add(e.getKey(), e.getValue());
            }
            return b.build().toString().getBytes(StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            return body;
        }
    }

    /** Best-effort extraction of the assistant's answer text from an LLM response body. */
    public static String responseText(byte[] body) {
        try (JsonReader r = Json.createReader(new ByteArrayInputStream(body))) {
            if (r.read() instanceof JsonObject o) {
                if (o.get("choices") instanceof JsonArray a && !a.isEmpty() && a.get(0) instanceof JsonObject c) {
                    if (c.get("message") instanceof JsonObject m) {
                        String t = text(m.get("content"), new boolean[1]);
                        if (!t.isBlank()) return t;
                    }
                    if (c.get("text") instanceof JsonString cs) return cs.getString();
                }
                if (o.get("content") instanceof JsonArray) return text(o.get("content"), new boolean[1]);   // Anthropic-style
                for (String k : new String[]{"response", "answer", "text", "output", "reply", "message"}) {
                    if (o.get(k) instanceof JsonString ks) return ks.getString();
                }
            }
        } catch (RuntimeException ignored) { /* fall through to raw text */ }
        return new String(body, StandardCharsets.UTF_8);
    }

    private static String text(JsonValue v, boolean[] unsupported) {
        if (v == null || v.getValueType() == JsonValue.ValueType.NULL) return "";
        if (v instanceof JsonString s) return s.getString();
        if (v instanceof JsonArray a) {
            StringBuilder sb = new StringBuilder();
            for (JsonValue p : a) {
                if (p instanceof JsonObject po) {
                    if (!po.getString("type", "text").equals("text")) unsupported[0] = true;
                    sb.append(po.getString("text", "")).append(' ');
                } else if (p instanceof JsonString ps) sb.append(ps.getString()).append(' ');
            }
            return sb.toString().trim();
        }
        unsupported[0] = true;
        return v.toString();
    }

    private QueryExtractor() {}
}
