package com.semcache.kb;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/** Reads an uploaded file, pasted text or web page into chunks. Formats: auto, text, markdown, csv, json, html, pdf, url, paste. */
public final class DocumentLoader {
    private static final int MAX_PAGE_BYTES = 2_000_000;

    private DocumentLoader() {}

    public static List<String> chunks(String format, byte[] data, String name, int max) throws Exception {
        String f = format == null ? "auto" : format.toLowerCase(Locale.ROOT);
        if (f.equals("auto")) f = fromName(name);
        return switch (f) {
            case "text", "txt", "paste" -> Chunker.text(utf8(data), max);
            case "markdown", "md" -> Chunker.markdown(utf8(data), max);
            case "csv" -> Chunker.csv(utf8(data), max);
            case "json" -> Chunker.json(utf8(data));
            case "html" -> Chunker.text(stripHtml(utf8(data)), max);
            case "url" -> Chunker.text(stripHtml(utf8(fetch(utf8(data).strip()))), max);
            case "pdf" -> Chunker.text(pdfText(data), max);
            default -> throw new IllegalArgumentException("Unknown format: " + format);
        };
    }

    private static String fromName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".md") || n.endsWith(".markdown")) return "markdown";
        if (n.endsWith(".csv")) return "csv";
        if (n.endsWith(".json")) return "json";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "html";
        if (n.endsWith(".pdf")) return "pdf";
        return "text";
    }

    private static String utf8(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    static String stripHtml(String html) {
        String s = html.replaceAll("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>", " ");
        s = s.replaceAll("(?i)<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>|</tr>|</section>", "\n");
        s = s.replaceAll("(?s)<[^>]+>", " ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'");
        s = s.replaceAll("[ \\t\\x0B\\f\\r]+", " ").replaceAll(" ?\\n ?", "\n").replaceAll("\\n{3,}", "\n\n");
        return s.strip();
    }

    /** Fetches a public web page. Refuses private / loopback addresses so the server cannot be used to probe its own network. */
    private static byte[] fetch(String url) throws Exception {
        URI uri = URI.create(url);
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10)).build();
        for (int hop = 0; hop < 4; hop++) {
            checkPublic(uri);
            HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "SemCacheBot/1.0").GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            int sc = r.statusCode();
            if (sc >= 300 && sc < 400) {
                String loc = r.headers().firstValue("location")
                        .orElseThrow(() -> new IllegalArgumentException("Bad redirect from that page"));
                r.body().close();
                uri = uri.resolve(loc);
                continue;
            }
            if (sc != 200) { r.body().close(); throw new IllegalArgumentException("That page returned HTTP " + sc); }
            try (InputStream in = r.body()) { return in.readNBytes(MAX_PAGE_BYTES); }
        }
        throw new IllegalArgumentException("Too many redirects");
    }

    private static void checkPublic(URI uri) throws Exception {
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null)
            throw new IllegalArgumentException("Enter a full web address starting with http:// or https://");
        for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
            if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress() || a.isMulticastAddress())
                throw new IllegalArgumentException("That address is not allowed (private or local network)");
        }
    }

    /** PDF text via Apache PDFBox if its jar is present (optional, loaded by reflection so the project builds without it). */
    private static String pdfText(byte[] data) throws Exception {
        try {
            Class<?> loader = Class.forName("org.apache.pdfbox.Loader");
            Object doc = loader.getMethod("loadPDF", byte[].class).invoke(null, (Object) data);
            try {
                Class<?> stripper = Class.forName("org.apache.pdfbox.text.PDFTextStripper");
                Class<?> docClass = Class.forName("org.apache.pdfbox.pdmodel.PDDocument");
                Object st = stripper.getConstructor().newInstance();
                return (String) stripper.getMethod("getText", docClass).invoke(st, doc);
            } finally {
                ((AutoCloseable) doc).close();
            }
        } catch (ClassNotFoundException e) {
            throw new IllegalArgumentException("PDF support is not installed. Enable the optional PDFBox dependency in pom.xml and rebuild (see README).");
        }
    }
}
