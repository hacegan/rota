package dev.rota.perf;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Properties;

/** Targets and load shape from perf-targets.properties (shared with scripts/perf-test.ps1). */
final class PerfTargets {

    private static final Properties TARGETS = load();

    private PerfTargets() {
    }

    /** -Drota.baseUrl=..., default the local API. */
    static String baseUrl() {
        return System.getProperty("rota.baseUrl", "http://127.0.0.1:8080");
    }

    static int p95(String path) {
        return Integer.parseInt(value(path + ".p95.ms"));
    }

    static double rate(String path) {
        return Double.parseDouble(value(path + ".users-per-sec"));
    }

    static Duration duration(String path) {
        return Duration.ofSeconds(Long.parseLong(value(path + ".duration.seconds")));
    }

    static double minSuccessPercent() {
        return Double.parseDouble(value("success.min.percent"));
    }

    private static String value(String key) {
        String value = TARGETS.getProperty(key);
        if (value == null) {
            throw new IllegalStateException("perf-targets.properties lacks " + key);
        }
        return value.strip();
    }

    private static Properties load() {
        Properties properties = new Properties();
        try (InputStream in = PerfTargets.class.getClassLoader().getResourceAsStream("perf-targets.properties")) {
            if (in == null) {
                throw new IllegalStateException("perf-targets.properties not on the classpath");
            }
            properties.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties;
    }
}
