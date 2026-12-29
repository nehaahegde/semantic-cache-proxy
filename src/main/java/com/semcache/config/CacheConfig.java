package com.semcache.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Config precedence: env var (UPSTREAM_URL) > -D system property > external file (-Dsemcache.config) > bundled defaults. */
public final class CacheConfig {
    private final Properties props = new Properties();

    public CacheConfig() {
        try (InputStream in = CacheConfig.class.getResourceAsStream("/semcache.properties")) {
            if (in != null) props.load(in);
            String ext = System.getProperty("semcache.config");
            if (ext != null && !ext.isBlank()) {
                try (InputStream f = Files.newInputStream(Path.of(ext))) { props.load(f); }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String str(String key, String def) {
        String env = System.getenv(key.toUpperCase().replace('.', '_'));
        if (env != null && !env.isBlank()) return env.trim();
        String sys = System.getProperty(key);
        if (sys != null && !sys.isBlank()) return sys.trim();
        String v = props.getProperty(key);
        return (v == null || v.isBlank()) ? def : v.trim();
    }
    public int integer(String key, int def) { return Integer.parseInt(str(key, String.valueOf(def))); }
    public long lng(String key, long def) { return Long.parseLong(str(key, String.valueOf(def))); }
    public double dbl(String key, double def) { return Double.parseDouble(str(key, String.valueOf(def))); }
}
