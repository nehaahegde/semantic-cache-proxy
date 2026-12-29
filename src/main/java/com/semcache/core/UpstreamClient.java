package com.semcache.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** Thin wrapper over the JDK HttpClient that forwards a request to the real LLM provider. */
public final class UpstreamClient {
    public record Response(int status, byte[] body, String contentType) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String base, apiKey;
    private final Duration timeout;

    public UpstreamClient(String baseUrl, String apiKey, int timeoutSeconds) {
        this.base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
    }

    public record StreamResponse(int status, String contentType, InputStream body) {}

    /** Like send(), but returns the body as a live stream (for server-sent events). Caller must close it. */
    public StreamResponse openStream(String method, String pathAndQuery, byte[] body, Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpResponse<InputStream> r = http.send(build(method, pathAndQuery, body, headers), HttpResponse.BodyHandlers.ofInputStream());
        return new StreamResponse(r.statusCode(), r.headers().firstValue("content-type").orElse("application/json"), r.body());
    }

    public Response send(String method, String pathAndQuery, byte[] body, Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpResponse<byte[]> r = http.send(build(method, pathAndQuery, body, headers), HttpResponse.BodyHandlers.ofByteArray());
        return new Response(r.statusCode(), r.body(), r.headers().firstValue("content-type").orElse("application/json"));
    }

    private HttpRequest build(String method, String pathAndQuery, byte[] body, Map<String, String> headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + pathAndQuery)).timeout(timeout);
        boolean hasAuth = false;
        for (Map.Entry<String, String> h : headers.entrySet()) {
            if (h.getKey().equalsIgnoreCase("authorization")) hasAuth = true;
            try { b.header(h.getKey(), h.getValue()); } catch (IllegalArgumentException restricted) { /* skip */ }
        }
        if (!hasAuth && apiKey != null && !apiKey.isBlank()) b.header("Authorization", "Bearer " + apiKey);
        b.method(method, body == null || body.length == 0
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body));
        return b.build();
    }
}
